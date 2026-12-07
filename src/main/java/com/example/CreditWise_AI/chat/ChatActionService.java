package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.campaign.agent.CampaignAgent;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.customer.service.CustomerService;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import com.example.CreditWise_AI.transaction.service.TransactionService.Details;
import jakarta.validation.Validator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class ChatActionService {
    private static final Set<String> REVIEW_TOOLS = Set.of("review_campaign_run", "review_customer_add",
            "review_transaction_add", "review_transaction_update");
    private static final Duration REVIEW_VALIDITY = Duration.ofMinutes(10);

    private final CampaignAgent agent;
    private final CampaignRunService campaigns;
    private final CampaignDeliveryService delivery;
    private final CustomerService customers;
    private final CustomerRepository customerRecords;
    private final TransactionService transactions;
    private final Validator validator;

    ChatActionService(CampaignAgent agent, CampaignRunService campaigns, CampaignDeliveryService delivery,
                      CustomerService customers, CustomerRepository customerRecords,
                      TransactionService transactions, Validator validator) {
        this.agent = agent;
        this.campaigns = campaigns;
        this.delivery = delivery;
        this.customers = customers;
        this.customerRecords = customerRecords;
        this.transactions = transactions;
        this.validator = validator;
    }

    boolean handles(ChatLookup lookup) {
        return REVIEW_TOOLS.contains(lookup.name());
    }

    Pending review(ChatLookup lookup, LocalDate today) {
        JsonNode args = lookup.args();
        return switch (lookup.name()) {
            case "review_campaign_run" -> campaign(args, today);
            case "review_customer_add" -> customer(args);
            case "review_transaction_add" -> transaction(args);
            case "review_transaction_update" -> transactionChange(args);
            default -> throw new IllegalArgumentException("Unknown action review tool.");
        };
    }

    private Pending campaign(JsonNode args, LocalDate today) {
        String period = args.path("month").asText("").strip().toLowerCase(Locale.ROOT);
        var month = ChatDataService.month(period, today);
        var impact = campaigns.impact(month);
        String title = impact.rerun() ? "Rerun campaign" : "Run campaign";
        String mode = delivery.deliveryMode().equals("GMAIL") ? "Live Gmail" : "Test mode";
        return new Pending(title, "Estimated additions based on current records. CreditWise checks eligibility again when it runs.",
                List.of(new Field("Campaign month", month.toString()),
                        new Field("Spending month", month.minusMonths(1).toString()),
                        new Field("Email delivery", mode),
                        new Field("New birthday emails", Integer.toString(impact.birthdayEmails())),
                        new Field("New reward emails", Integer.toString(impact.rewardEmails())),
                        new Field("New demo vouchers", Integer.toString(impact.vouchers()))), () -> {
            var outcome = agent.run(month);
            String operation = outcome.rerun() ? "Campaign rechecked" : "Campaign completed";
            return "%s for %s. Queued %d birthday and %d reward emails. Issued %d demo %s.".formatted(operation,
                    month, outcome.birthdayEmailsAdded(), outcome.rewardEmailsAdded(), outcome.vouchersAdded(),
                    outcome.vouchersAdded() == 1 ? "voucher" : "vouchers");
        });
    }

    private Pending customer(JsonNode args) {
        LocalDate birthDate;
        try {
            birthDate = LocalDate.parse(args.path("dateOfBirth").asText(""));
        } catch (DateTimeParseException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the date of birth in YYYY-MM-DD format.");
        }
        var details = new CustomerDetails(text(args, "name"), text(args, "email"), birthDate,
                args.path("birthdayEmails").isBoolean() && args.path("birthdayEmails").asBoolean(),
                args.path("rewardsEmails").isBoolean() && args.path("rewardsEmails").asBoolean());
        var customer = new NewCustomer(text(args, "customerReference"), details);
        var issues = validator.validate(customer);
        if (!issues.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, issues.stream().map(issue -> issue.getMessage())
                    .distinct().sorted().collect(Collectors.joining(" ")));
        }
        if (customerRecords.existsByCustomerReference(customer.normalizedReference())) {
            throw new CustomerService.DuplicateCustomerException();
        }
        return new Pending("Add customer", "Review the contact details and email preferences.",
                List.of(new Field("Customer reference", customer.normalizedReference()), new Field("Name", details.name()),
                        new Field("Email", details.email()), new Field("Date of birth", birthDate.toString()),
                        new Field("Birthday emails", details.birthdayEmails() ? "Enabled" : "Disabled"),
                        new Field("Reward emails", details.rewardsEmails() ? "Enabled" : "Disabled")), () -> {
            var saved = customers.create(customer);
            return "Added customer %s (%s).".formatted(saved.name(), saved.customerReference());
        });
    }

    private Pending transaction(JsonNode args) {
        Details entry = transactions.reviewCreation(transactionInput(args));
        return new Pending("Add transaction", "Review the transaction before saving it.",
                List.of(new Field("Transaction reference", entry.reference()), new Field("Customer reference", entry.customerReference()),
                        new Field("Date", entry.date().toString()), new Field("Amount", "₹" + entry.amount().toPlainString())), () -> {
            transactions.create(entry.input());
            return "Added transaction %s for %s.".formatted(entry.reference(), entry.customerReference());
        });
    }

    private Pending transactionChange(JsonNode args) {
        var change = transactions.reviewUpdate(transactionInput(args));
        Details before = change.before();
        Details after = change.after();
        return new Pending("Update transaction", "Review the current and proposed values.",
                List.of(new Field("Transaction reference", after.reference()),
                        comparison("Customer reference", before.customerReference(), after.customerReference()),
                        comparison("Date", before.date().toString(), after.date().toString()),
                        comparison("Amount", "₹" + before.amount().toPlainString(), "₹" + after.amount().toPlainString())), () -> {
            transactions.update(change);
            return "Updated transaction %s.".formatted(after.reference());
        });
    }

    private Field comparison(String label, String before, String after) {
        return new Field(label, before.equals(after) ? after : before + " → " + after);
    }

    private NewTransaction transactionInput(JsonNode args) {
        return new NewTransaction(text(args, "customerReference"), text(args, "transactionReference"),
                text(args, "transactionDate"), text(args, "amount"));
    }

    private String text(JsonNode args, String field) {
        var node = args.path(field);
        if (node.isMissingNode() || node.isNull()) return null;
        if (!node.isString()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter " + field + " as text.");
        }
        return node.asText();
    }

    record Field(String label, String value) {}
    record Review(UUID id, String title, String description, List<Field> fields) {}

    static final class Pending {
        private final Review review;
        private final Instant expires = Instant.now().plus(REVIEW_VALIDITY);
        private final Supplier<String> execute;
        private boolean consumed;
        private String result;

        Pending(String title, String description, List<Field> fields, Supplier<String> execute) {
            this.review = new Review(UUID.randomUUID(), title, description, fields);
            this.execute = execute;
        }

        Review review() {
            return review;
        }

        synchronized String confirm() {
            if (result != null) return result;
            if (consumed || !Instant.now().isBefore(expires)) {
                throw new ResponseStatusException(HttpStatus.GONE, "This review is closed. Ask Chat to prepare it again.");
            }
            consumed = true;
            result = execute.get();
            return result;
        }

        synchronized void cancel() {
            consumed = true;
        }
    }
}
