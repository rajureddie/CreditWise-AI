package com.example.CreditWise_AI.chat;

import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.LIST_VOUCHER_CANDIDATES;
import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.SEARCH_CUSTOMER_SPENDING;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService.CustomerPreview;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository.SpendingTotal;
import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
public class ChatDataService {
    private static final int RESULTS_PAGE_SIZE = 50;
    private static final DateTimeFormatter BIRTHDAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);

    private final CustomerRepository customers;
    private final TransactionRepository transactions;
    private final CampaignPreviewService campaigns;
    private final CampaignRunService runs;
    private final CampaignDeliveryService delivery;

    ChatDataService(CustomerRepository customers, TransactionRepository transactions, CampaignPreviewService campaigns, CampaignRunService runs,
                    CampaignDeliveryService delivery) {
        this.customers = customers;
        this.transactions = transactions;
        this.campaigns = campaigns;
        this.runs = runs;
        this.delivery = delivery;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result lookup(ChatLookup lookup, LocalDate today) {
        return switch (lookup.name()) {
            case "list_customer_birthdays" -> birthdays(lookup.args(), today);
            case LIST_VOUCHER_CANDIDATES -> voucherCandidates(lookup.args(), today);
            case SEARCH_CUSTOMER_SPENDING -> spendingSearch(SpendingQuery.fromTool(lookup.args(), today, page(lookup.args())));
            case "get_campaign_summary" -> summary(month(period(lookup.args()), today));
            case "get_campaign_delivery_status" -> deliveryStatus(month(period(lookup.args()), today), today);
            case "get_customer_spending" -> spending(lookup.args(), today);
            default -> throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini requested an unavailable lookup.");
        };
    }

    private Result birthdays(JsonNode args, LocalDate today) {
        return birthdays(period(args), args.path("eligibleOnly").asBoolean(false), page(args), today);
    }

    private Result birthdays(String period, boolean eligibleOnly, int page, LocalDate today) {
        Month birthdayMonth;
        String label;
        if (period.matches(ChatLookupRouter.NAMED_MONTHS)) {
            birthdayMonth = Month.valueOf(period.toUpperCase(Locale.ROOT));
            label = birthdayMonth.getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        } else {
            var selected = month(period, today);
            birthdayMonth = selected.getMonth();
            label = selected.format(MONTH_LABEL);
        }
        var pageRequest = PageRequest.of(page - 1, RESULTS_PAGE_SIZE, Sort.by("name", "customerReference"));
        var matches = customers.findBirthdays(birthdayMonth.getValue(), eligibleOnly, pageRequest);
        long total = matches.getTotalElements();
        String reply = total == 1 ? "1 customer has a birthday in " + label
                : "%d customers have birthdays in %s".formatted(total, label);
        if (eligibleOnly) {
            reply = total == 1 ? reply + " and has birthday emails enabled"
                    : reply + " and have birthday emails enabled";
        }
        reply += ".";
        var metadata = new LookupDetails("Customer records", label, null, eligibleOnly
                ? List.of("Birthday emails enabled") : List.of("All birthday email preferences"), total, page, matches.getTotalPages(), List.of());
        if (matches.isEmpty()) {
            if (total > 0) reply += " Ask for a page from 1 to " + matches.getTotalPages() + ".";
            return new Result(reply, null, metadata);
        }
        var rows = matches.getContent().stream().map(customer -> List.of(customer.getName(), customer.getCustomerReference(),
                customer.getDateOfBirth().format(BIRTHDAY), customer.isBirthdayEmails() ? "Enabled" : "Disabled")).toList();
        if (matches.getTotalPages() > 1) {
            reply += " Showing page %d of %d.".formatted(page, matches.getTotalPages());
        }
        String title = eligibleOnly ? "Birthday email recipients" : "Customer birthdays";
        return new Result(reply, new Table(title + " · " + label,
                List.of("Customer", "Reference", "Birthday", "Birthday emails"), rows), metadata);
    }

    private Result voucherCandidates(JsonNode args, LocalDate today) {
        int page = page(args);
        String period = period(args);
        YearMonth selected = period.matches(ChatLookupRouter.NAMED_MONTHS)
                ? YearMonth.of(today.getYear(), Month.valueOf(period.toUpperCase(Locale.ROOT)))
                : month(period, today);
        var preview = campaigns.preview(selected);
        var candidates = preview.customers().stream().filter(CustomerPreview::rewardCandidate)
                .map(row -> new SpendingRow(row.name(), row.customerReference(), row.spending())).toList();
        int total = candidates.size();
        String label = selected.format(MONTH_LABEL);
        var money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"));
        String reply = "%d customer%s for a demo voucher in %s, based on %s net spending of at least %s."
                .formatted(total, total == 1 ? " qualifies" : "s qualify", label,
                        selected.minusMonths(1).format(MONTH_LABEL),
                        money.format(CampaignPreviewService.VOUCHER_MINIMUM_NET_SPENDING));
        return spendingTable(candidates, page, reply, "Voucher candidates · " + label, money,
                new LookupDetails("Campaign eligibility", label, selected.minusMonths(1).format(MONTH_LABEL),
                        List.of("Net spending ≥ " + money.format(CampaignPreviewService.VOUCHER_MINIMUM_NET_SPENDING)),
                        total, page, pageCount(total), List.of()));
    }

    private Result spendingSearch(SpendingQuery query) {
        var totals = transactions.spendingBetween(query.month().atDay(1), query.month().plusMonths(1).atDay(1))
                .stream().collect(Collectors.toMap(SpendingTotal::getCustomerId, SpendingTotal::getTotal));
        var matches = customers.findAll().stream()
                .map(customer -> new SpendingRow(customer.getName(), customer.getCustomerReference(),
                        totals.getOrDefault(customer.getId(), BigDecimal.ZERO)))
                .filter(row -> query.matches(row.spending()))
                .sorted(Comparator.comparing(SpendingRow::spending).reversed().thenComparing(SpendingRow::reference))
                .toList();
        int total = matches.size();
        String month = query.month().format(MONTH_LABEL);
        var money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"));
        String condition = query.condition(money);
        String reply = "%d customer%s matched for %s%s.".formatted(total, total == 1 ? "" : "s", month,
                condition.isEmpty() ? "" : " with net spending " + condition);
        if (query.top() > 0 && query.top() < total) {
            matches = matches.subList(0, query.top());
            reply += " Showing the top %d by net spending.".formatted(query.top());
        }
        var filters = new ArrayList<String>();
        filters.add("Purchases minus refunds");
        if (!condition.isEmpty()) filters.add("Net spending " + condition);
        if (query.top() > 0) filters.add("Top " + query.top());
        return spendingTable(matches, query.page(), reply, "Customer net spending · " + month, money,
                new LookupDetails("Transactions", month, null, filters, total, query.page(), pageCount(matches.size()), List.of()));
    }

    private Result spendingTable(List<SpendingRow> candidates, int page, String reply, String caption, NumberFormat money,
                                 LookupDetails metadata) {
        int total = candidates.size();
        if (total == 0) return new Result(reply, null, metadata);

        int totalPages = pageCount(total);
        if (page > totalPages) {
            return new Result(reply + " Ask for a page from 1 to " + totalPages + ".", null, metadata);
        }
        int start = (page - 1) * RESULTS_PAGE_SIZE;
        var rows = candidates.subList(start, start + Math.min(RESULTS_PAGE_SIZE, total - start)).stream()
                .map(row -> List.of(row.name(), row.reference(), money.format(row.spending()))).toList();
        if (totalPages > 1) reply += " Showing page %d of %d.".formatted(page, totalPages);
        return new Result(reply, new Table(caption,
                List.of("Customer", "Reference", "Net spending"), rows), metadata);
    }

    private int pageCount(int total) {
        return (total + RESULTS_PAGE_SIZE - 1) / RESULTS_PAGE_SIZE;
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
                List.of("Voucher candidates", Long.toString(counts.rewardCandidates())))),
                new LookupDetails("Campaign preview and run history", label, month.minusMonths(1).format(MONTH_LABEL),
                        List.of(), counts.total(), 1, 1, List.of()));
    }

    private Result deliveryStatus(YearMonth month, LocalDate today) {
        var run = runs.findRun(month);
        String label = month.format(MONTH_LABEL);
        long issued = run.map(CampaignRunService.Run::vouchers).orElse(0L);
        String reply = run.isEmpty() ? "No campaign run is saved for " + label + "."
                : "Campaign results for %s. %d vouchers recorded.".formatted(label, issued);
        var states = delivery.deliveryCountsByKind(month);
        var birthday = states.getOrDefault("BIRTHDAY", Map.of());
        var rewards = states.getOrDefault("REWARD", Map.of());
        boolean canRun = !month.isAfter(YearMonth.from(today));
        var previews = canRun ? runs.workflowPreviews(month) : List.<CampaignRunService.WorkflowPreview>of();
        var followups = previews.stream().filter(step -> step.emails() > 0 || step.vouchers() > 0)
                .map(step -> new Followup(step.workflow().name().toLowerCase(Locale.ROOT), month.toString())).toList();
        var table = new Table("Saved campaign results · " + label,
                List.of("Workflow", "Queued", "Sending", "Accepted", "Rejected", "Unconfirmed", "Simulated", "Recorded", "Vouchers issued"),
                List.of(deliveryRow("Birthday Email Agent", birthday, "—"), deliveryRow("Voucher Agent", rewards, Long.toString(issued))));
        var totals = new HashMap<String, Long>();
        states.values().forEach(counts -> counts.forEach((state, count) -> totals.merge(state, count, Long::sum)));
        return new Result(reply + "\n" + deliverySummary(totals), table,
                new LookupDetails("Saved campaign runs and email history", label, month.minusMonths(1).format(MONTH_LABEL),
                        List.of(), 2, 1, 1, followups));
    }

    private List<String> deliveryRow(String workflow, Map<String, Long> counts, String vouchers) {
        return List.of(workflow, count(counts, "QUEUED"), count(counts, "SENDING"), count(counts, "SMTP_ACCEPTED"),
                count(counts, "REJECTED"), count(counts, "UNCONFIRMED"), count(counts, "SIMULATED"), count(counts, "RECORDED"), vouchers);
    }

    private String count(Map<String, Long> counts, String state) {
        return Long.toString(counts.getOrDefault(state, 0L));
    }

    static String deliverySummary(Map<String, Long> counts) {
        long queued = counts.getOrDefault("QUEUED", 0L);
        long sending = counts.getOrDefault("SENDING", 0L);
        long accepted = counts.getOrDefault("SMTP_ACCEPTED", 0L);
        long rejected = counts.getOrDefault("REJECTED", 0L);
        long unconfirmed = counts.getOrDefault("UNCONFIRMED", 0L);
        String summary = ("Email status for the month · %d queued, %d sending, %d accepted by email provider, "
                + "%d rejected, %d unconfirmed.").formatted(queued, sending, accepted, rejected, unconfirmed);
        long simulated = counts.getOrDefault("SIMULATED", 0L);
        long recorded = counts.getOrDefault("RECORDED", 0L);
        if (simulated > 0 || recorded > 0) summary += " %d simulated, %d recorded without a delivery status.".formatted(simulated, recorded);
        if (rejected > 0 || unconfirmed > 0) summary += " Review these messages in Email history.";
        return summary;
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
            return new Result("I couldn't find a matching customer. Try their full name or customer reference.", null,
                    new LookupDetails("Customer records and campaign eligibility", selected.format(MONTH_LABEL),
                            selected.minusMonths(1).format(MONTH_LABEL), List.of(), 0, 1, 0, List.of()));
        }
        var money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"));
        List<List<String>> rows = matches.stream().limit(RESULTS_PAGE_SIZE)
                .map(row -> spendingRow(row, money)).toList();
        String reply = "The %s campaign uses %s net spending."
                .formatted(selected.format(MONTH_LABEL), selected.minusMonths(1).format(MONTH_LABEL));
        if (matches.size() > 1) {
            reply += " I found multiple customers. Which customer reference did you mean?";
        }
        if (matches.size() > RESULTS_PAGE_SIZE) {
            reply += " Showing the first 50 matches. Use a full name or customer reference to narrow the results.";
        }
        return new Result(reply, new Table("Customer spending", List.of("Customer", "Reference", "Net spending",
                "Tier", "Voucher candidate"), rows),
                new LookupDetails("Customer records and campaign eligibility", selected.format(MONTH_LABEL),
                        selected.minusMonths(1).format(MONTH_LABEL), List.of("Voucher threshold " +
                        money.format(CampaignPreviewService.VOUCHER_MINIMUM_NET_SPENDING)), matches.size(), 1, 1, List.of()));
    }

    private List<String> spendingRow(CustomerPreview row, NumberFormat money) {
        return List.of(row.name(), row.customerReference(), money.format(row.spending()),
                row.tier().name(), row.rewardCandidate() ? "Yes" : "No");
    }

    private String period(JsonNode args) {
        return args.path("month").asText("this").strip().toLowerCase(Locale.ROOT);
    }

    private int page(JsonNode args) {
        JsonNode pageArg = args.path("page");
        int page = pageArg.isMissingNode() ? 1 : pageArg.asInt(0);
        if (page < 1 || page > 10000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a results page from 1 to 10,000.");
        }
        return page;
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

    private record SpendingRow(String name, String reference, BigDecimal spending) {}
    public record Result(String reply, Table table, LookupDetails lookup) {}
    public record LookupDetails(String source, String month, String spendingMonth, List<String> filters,
                                long total, int page, int pages, List<Followup> followups) {}
    public record Followup(String agent, String month) {}
    public record Table(String caption, List<String> headers, List<List<String>> rows) {}
}
