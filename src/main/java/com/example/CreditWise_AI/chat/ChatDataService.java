package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService.CustomerPreview;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
public class ChatDataService {
    private static final int BIRTHDAY_PAGE_SIZE = 50;
    private static final DateTimeFormatter BIRTHDAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);

    private final CustomerRepository customers;
    private final CampaignPreviewService campaigns;
    private final CampaignRunService runs;

    ChatDataService(CustomerRepository customers, CampaignPreviewService campaigns, CampaignRunService runs) {
        this.customers = customers;
        this.campaigns = campaigns;
        this.runs = runs;
    }

    Result lookup(ChatLookup lookup, LocalDate today) {
        return switch (lookup.name()) {
            case "list_customer_birthdays" -> birthdays(lookup.args(), today);
            case "get_campaign_summary" -> summary(month(period(lookup.args()), today));
            case "get_customer_spending" -> spending(lookup.args(), today);
            default -> throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini requested an unavailable lookup.");
        };
    }

    private Result birthdays(JsonNode args, LocalDate today) {
        String period = period(args);
        Month birthdayMonth;
        String label;
        if (period.matches("january|february|march|april|may|june|july|august|september|october|november|december")) {
            birthdayMonth = Month.valueOf(period.toUpperCase(Locale.ROOT));
            label = birthdayMonth.getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        } else {
            var selected = month(period, today);
            birthdayMonth = selected.getMonth();
            label = selected.format(MONTH_LABEL);
        }
        JsonNode pageArg = args.path("page");
        int page = pageArg.isMissingNode() ? 1 : pageArg.asInt(0);
        if (page < 1 || page > 10000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ask for a valid birthday results page.");
        }
        boolean eligibleOnly = args.path("eligibleOnly").asBoolean(false);
        var pageRequest = PageRequest.of(page - 1, BIRTHDAY_PAGE_SIZE, Sort.by("name", "customerReference"));
        var matches = customers.findBirthdays(birthdayMonth.getValue(), eligibleOnly, pageRequest);
        if (matches.isEmpty()) {
            String message = matches.getTotalElements() > 0 ? "There are no customers on that page. Ask for an earlier page."
                    : "No customers matched the birthday lookup for " + label + ".";
            return new Result(message, null);
        }
        var rows = matches.getContent().stream().map(customer -> List.of(customer.getName(), customer.getCustomerReference(),
                customer.getDateOfBirth().format(BIRTHDAY), customer.isBirthdayEmails() ? "Enabled" : "Disabled")).toList();
        long total = matches.getTotalElements();
        String reply = "%d matching customer%s for %s.".formatted(total, total == 1 ? "" : "s", label);
        if (matches.getTotalPages() > 1) {
            reply += " Showing page %d of %d.".formatted(page, matches.getTotalPages());
        }
        String title = eligibleOnly ? "Birthday email recipients" : "Customer birthdays";
        return new Result(reply, new Table(title + " · " + label,
                List.of("Customer", "Reference", "Birthday", "Birthday emails"), rows));
    }

    private Result summary(YearMonth month) {
        var counts = campaigns.preview(month);
        var saved = runs.findRun(month);
        String label = month.format(MONTH_LABEL);
        String reply = "Campaign preview for %s uses %s spending.".formatted(label, month.minusMonths(1).format(MONTH_LABEL));
        if (saved.isPresent()) {
            var run = saved.get();
            reply += " Saved results show %d birthday emails queued, %d reward emails queued, and %d vouchers issued."
                    .formatted(run.birthdayEmails(), run.rewardEmails(), run.vouchers());
        }
        return new Result(reply, new Table(label + " campaign preview", List.of("Metric", "Count"), List.of(
                List.of("Customers", Long.toString(counts.total())),
                List.of("Birthdays", Long.toString(counts.birthdayMatches())),
                List.of("Birthday email recipients", Long.toString(counts.birthdayEmails())),
                List.of("Low tier", Long.toString(counts.low())),
                List.of("Mid tier", Long.toString(counts.mid())),
                List.of("High tier", Long.toString(counts.high())),
                List.of("Voucher candidates", Long.toString(counts.rewardCandidates())))));
    }

    private Result spending(JsonNode args, LocalDate today) {
        String query = args.path("customer").asText("").strip().toLowerCase(Locale.ROOT);
        if (query.isBlank() || query.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Include a customer name or reference in the question.");
        }
        YearMonth selected = month(period(args), today);
        var preview = campaigns.preview(selected);
        var matches = preview.customers().stream()
                .filter(row -> row.customerReference().equalsIgnoreCase(query)).toList();
        if (matches.isEmpty()) {
            matches = preview.customers().stream()
                    .filter(row -> row.name().toLowerCase(Locale.ROOT).contains(query)).toList();
        }
        if (matches.isEmpty()) {
            return new Result("I couldn't find a matching customer. Try their full name or customer reference.", null);
        }
        var money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"));
        List<List<String>> rows = matches.stream().limit(BIRTHDAY_PAGE_SIZE)
                .map(row -> spendingRow(row, money)).toList();
        String reply = "The %s campaign uses %s net spending."
                .formatted(selected.format(MONTH_LABEL), selected.minusMonths(1).format(MONTH_LABEL));
        if (matches.size() > BIRTHDAY_PAGE_SIZE) {
            reply += " Showing the first 50 matches. Use a full name or customer reference to narrow the results.";
        }
        return new Result(reply, new Table("Customer spending", List.of("Customer", "Reference", "Net spending",
                "Tier", "Voucher candidate"), rows));
    }

    private List<String> spendingRow(CustomerPreview row, NumberFormat money) {
        return List.of(row.name(), row.customerReference(), money.format(row.spending()),
                row.tier().name(), row.rewardCandidate() ? "Yes" : "No");
    }

    private String period(JsonNode args) {
        return args.path("month").asText("this").strip().toLowerCase(Locale.ROOT);
    }

    static YearMonth month(String period, LocalDate today) {
        YearMonth current = YearMonth.from(today);
        return switch (period) {
            case "this", "this month" -> current;
            case "next", "next month" -> current.plusMonths(1);
            case "previous", "last month", "previous month" -> current.minusMonths(1);
            default -> CampaignCalendar.parseMonth(period);
        };
    }

    public record Result(String reply, Table table) {}
    public record Table(String caption, List<String> headers, List<List<String>> rows) {}
}
