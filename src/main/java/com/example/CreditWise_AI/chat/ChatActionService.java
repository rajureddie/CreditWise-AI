package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.agent.BirthdayEmailAgent;
import com.example.CreditWise_AI.campaign.agent.CampaignAgent;
import com.example.CreditWise_AI.campaign.agent.CampaignCoordinator;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.VoucherAgent;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.WorkflowApproval;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.WorkflowPreview;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.CustomerView;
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
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class ChatActionService {
    private static final Set<String> REVIEW_TOOLS = Set.of("review_campaign_run", "review_demo_campaign", "review_customer_add",
            "review_customer_update", "review_transaction_add", "review_transaction_update", "review_voucher_redeem");
    private static final Duration REVIEW_VALIDITY = Duration.ofMinutes(10);

    private final CampaignAgent agent;
    private final CampaignCoordinator coordinator;
    private final BirthdayEmailAgent emailAgent;
    private final VoucherAgent voucherAgent;
    private final CampaignRunService campaigns;
    private final CampaignDeliveryService delivery;
    private final CustomerService customers;
    private final CustomerRepository customerRecords;
    private final TransactionService transactions;
    private final Validator validator;

    ChatActionService(CampaignAgent agent, CampaignCoordinator coordinator, BirthdayEmailAgent emailAgent, VoucherAgent voucherAgent,
                      CampaignRunService campaigns, CampaignDeliveryService delivery,
                      CustomerService customers, CustomerRepository customerRecords,
                      TransactionService transactions, Validator validator) {
        this.agent = agent;
        this.coordinator = coordinator;
        this.emailAgent = emailAgent;
        this.voucherAgent = voucherAgent;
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

    Pending review(ChatLookup lookup, LocalDate today, boolean agenticMode) {
        JsonNode args = lookup.args();
        return switch (lookup.name()) {
            case "review_campaign_run" -> agenticMode || !"both".equals(requestedAgent(args))
                    ? coordinatedCampaign(args, today) : campaign(args, today);
            case "review_demo_campaign" -> demoCampaign(args, today);
            case "review_customer_add" -> customer(args);
            case "review_customer_update" -> customerChange(args);
            case "review_transaction_add" -> transaction(args);
            case "review_transaction_update" -> transactionChange(args);
            case "review_voucher_redeem" -> voucherRedemption(args);
            default -> throw new IllegalArgumentException("Unknown action review tool.");
        };
    }

    private Pending demoCampaign(JsonNode args, LocalDate today) {
        var month = ChatDataService.month(args.path("month").asText("").strip().toLowerCase(Locale.ROOT), today);
        campaigns.validateRunMonth(month);
        String requested = requestedAgent(args);
        List<WorkflowOption> options = campaigns.workflowPreviews(month).stream()
                .filter(preview -> requested.equals("both") || preview.workflow().name().equalsIgnoreCase(requested))
                .map(this::workflowOption).toList();
        return new Pending("Run demo campaign", "Choose which agents to run. Simulated emails and demo vouchers are saved for this campaign month.",
                List.of(new Field("Campaign month", month.toString()), new Field("Spending month", month.minusMonths(1).toString()),
                        new Field("Email delivery", "Simulated")), options, selection -> runDemo(month, selection));
    }

    private String requestedAgent(JsonNode args) {
        String requested = args.path("agent").asText("both");
        if (!Set.of("both", "email", "voucher").contains(requested)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the birthday email agent, the voucher agent, or both.");
        }
        return requested;
    }

    private Pending coordinatedCampaign(JsonNode args, LocalDate today) {
        var month = ChatDataService.month(args.path("month").asText("").strip().toLowerCase(Locale.ROOT), today);
        String requested = requestedAgent(args);
        var plan = coordinator.plan(month).stream()
                .filter(step -> requested.equals("both") || step.preview().workflow().name().equalsIgnoreCase(requested))
                .toList();
        var options = plan.stream().map(WorkflowApproval::preview).map(this::workflowOption).toList();
        String mode = delivery.deliveryMode().equals("GMAIL") ? "Live Gmail" : "Test mode";
        return new Pending("Approve coordinated campaign",
                "Approve the selected agents together. The app checks the recipients again before issuing vouchers or queuing email.",
                List.of(new Field("Campaign month", month.toString()), new Field("Spending month", month.minusMonths(1).toString()),
                        new Field("Email delivery", mode)), options,
                selected -> runCoordinated(month, plan.stream()
                        .filter(step -> selected.contains(step.preview().workflow().name())).toList()));
    }

    private String runCoordinated(YearMonth month, List<WorkflowApproval> steps) {
        var results = coordinator.execute(steps);
        String details = results.stream().map(step -> {
            String agent = agentName(step.workflow());
            if (step.outcome() == null) return agent + " · " + step.status();
            var result = step.outcome();
            return step.workflow() == CampaignWorkflow.EMAIL
                    ? "%s queued %s.".formatted(agent, quantity(result.birthdayEmailsAdded(), "birthday email"))
                    : "%s issued %s and queued %s.".formatted(agent, quantity(result.vouchersAdded(), "voucher"),
                            quantity(result.rewardEmailsAdded(), "voucher email"));
        }).collect(Collectors.joining("\n"));
        String emailStatus;
        try {
            emailStatus = ChatDataService.deliverySummary(delivery.deliveryCounts(month));
        } catch (DataAccessException unavailable) {
            emailStatus = "Email status is temporarily unavailable. Check Email history for the latest status.";
        }
        return "Campaign report for " + month + "\n" + details + "\n" + emailStatus;
    }

    private WorkflowOption workflowOption(WorkflowPreview preview) {
        CampaignWorkflow workflow = preview.workflow();
        var affected = preview.recipients().stream().filter(recipient -> recipient.issuesVoucher() || recipient.sendsEmail()).toList();
        List<Field> recipients = affected.stream().limit(12).map(recipient -> new Field(recipient.name() + " (" + recipient.customerReference() + ")",
                workflow == CampaignWorkflow.EMAIL ? "Birthday email eligible" : recipient.voucherStatus() + " · " +
                        (recipient.sendsEmail() ? "Voucher email eligible" : recipient.emailStatus()))).toList();
        String summary = workflow == CampaignWorkflow.EMAIL ? quantity(preview.emails(), "birthday email")
                : quantity(preview.vouchers(), "demo voucher") + " and " + quantity(preview.emails(), "voucher email");
        return new WorkflowOption(workflow.name(), agentName(workflow), summary, recipients, affected.size());
    }

    private String runDemo(YearMonth month, List<String> selected) {
        return selected.stream().map(id -> runDemoAgent(month, CampaignWorkflow.valueOf(id)))
                .collect(Collectors.joining("\n", "Demo campaign for " + month + "\n", ""));
    }

    private String runDemoAgent(YearMonth month, CampaignWorkflow workflow) {
        String title = agentName(workflow);
        try {
            var result = workflow == CampaignWorkflow.EMAIL ? emailAgent.runDemo(month) : voucherAgent.runDemo(month);
            return workflow == CampaignWorkflow.EMAIL ? "%s simulated %s.".formatted(title, quantity(result.birthdayEmailsAdded(), "birthday email"))
                    : "%s issued %s and simulated %s.".formatted(title, quantity(result.vouchersAdded(), "demo voucher"),
                            quantity(result.rewardEmailsAdded(), "voucher email"));
        } catch (ResponseStatusException failure) {
            return "%s needs attention. %s You can review Agent activity and retry this agent in Chat."
                    .formatted(title, failure.getReason());
        } catch (RuntimeException failure) {
            return "%s needs attention. Review Agent activity and retry this agent in Chat.".formatted(title);
        }
    }

    private String quantity(long count, String unit) {
        return "%d %s%s".formatted(count, unit, count == 1 ? "" : "s");
    }

    private String agentName(CampaignWorkflow workflow) {
        return workflow == CampaignWorkflow.EMAIL ? "Birthday Email Agent" : "Voucher Agent";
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

    private Pending customerChange(JsonNode args) {
        String reference = text(args, "customerReference");
        if (reference == null || reference.isBlank() || reference.length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the exact customer reference to edit.");
        }
        var before = customerRecords.findByCustomerReference(reference.strip().toUpperCase(Locale.ROOT)).map(CustomerView::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found."));
        LocalDate birthDate = before.dateOfBirth();
        if (args.hasNonNull("dateOfBirth")) {
            try {
                birthDate = LocalDate.parse(text(args, "dateOfBirth"));
            } catch (DateTimeParseException failure) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the date of birth in YYYY-MM-DD format.");
            }
        }
        var after = new CustomerDetails(Objects.requireNonNullElse(text(args, "name"), before.name()),
                Objects.requireNonNullElse(text(args, "email"), before.email()), birthDate,
                preference(args, "birthdayEmails", before.birthdayEmails()), preference(args, "rewardsEmails", before.rewardsEmails()));
        var issues = validator.validate(after);
        if (!issues.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, issues.stream().map(issue -> issue.getMessage())
                    .distinct().sorted().collect(Collectors.joining(" ")));
        }
        var current = new CustomerDetails(before.name(), before.email(), before.dateOfBirth(), before.birthdayEmails(), before.rewardsEmails());
        if (current.equals(after)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Which customer details should I change?");
        return new Pending("Update customer", "Review the current and proposed customer details.",
                List.of(new Field("Customer reference", before.customerReference()), comparison("Name", before.name(), after.name()),
                        comparison("Email", before.email(), after.email()),
                        comparison("Date of birth", before.dateOfBirth().toString(), after.dateOfBirth().toString()),
                        comparison("Birthday emails", setting(before.birthdayEmails()), setting(after.birthdayEmails())),
                        comparison("Reward emails", setting(before.rewardsEmails()), setting(after.rewardsEmails()))), () -> {
            var saved = customers.confirmUpdate(before, after);
            return "Updated customer %s (%s).".formatted(saved.name(), saved.customerReference());
        });
    }

    private boolean preference(JsonNode args, String field, boolean current) {
        if (!args.hasNonNull(field)) return current;
        var value = args.path(field);
        if (!value.isBoolean()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose enabled or disabled for the email preference.");
        return value.asBoolean();
    }

    private String setting(boolean enabled) {
        return enabled ? "Enabled" : "Disabled";
    }

    private Pending voucherRedemption(JsonNode args) {
        String code = text(args, "code");
        if (code == null || code.isBlank() || code.length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the exact voucher code.");
        }
        var voucher = delivery.reviewRedemption(code);
        return new Pending("Redeem voucher", "Confirm redemption for this issued voucher.",
                List.of(new Field("Voucher code", voucher.code()), new Field("Customer reference", voucher.customerReference()),
                        new Field("Customer", voucher.name()), new Field("Amount", "₹" + voucher.amount().toPlainString()),
                        new Field("Expires", voucher.expiresOn().toString())), () -> {
            delivery.redeem(voucher.id());
            return "Redeemed voucher " + voucher.code() + ".";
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
    record WorkflowOption(String id, String title, String summary, List<Field> recipients, int affected) {}
    record Review(UUID id, String title, String description, List<Field> fields, List<WorkflowOption> options) {}
    record ActionResult(String reply, ChatImportService.ImportReport importReport) {}

    static final class Pending {
        private final Review review;
        private final Instant expires;
        private Function<List<String>, ActionResult> execute;
        private boolean consumed;
        private ActionResult result;
        private List<String> selection;

        Pending(String title, String description, List<Field> fields, Supplier<String> execute) {
            this(title, description, fields, List.of(), selected -> execute.get());
        }

        Pending(String title, String description, List<Field> fields, List<WorkflowOption> options, Function<List<String>, String> execute) {
            this(title, description, fields, options, selected -> new ActionResult(execute.apply(selected), null), Instant.now());
        }

        Pending(String title, String description, List<Field> fields, List<WorkflowOption> options,
                Function<List<String>, ActionResult> execute, Instant createdAt) {
            this.review = new Review(UUID.randomUUID(), title, description, fields, options);
            this.execute = execute;
            this.expires = createdAt.plus(REVIEW_VALIDITY);
        }

        Review review() {
            return review;
        }

        synchronized ActionResult confirm(List<String> requested) {
            List<String> selected = review.options().stream().map(WorkflowOption::id)
                    .filter(id -> requested != null && requested.contains(id)).toList();
            if ((requested != null && (requested.size() != selected.size() || requested.stream().anyMatch(Objects::isNull)))
                    || (!review.options().isEmpty() && selected.isEmpty())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select the agents you want to run from this review.");
            }
            if (result != null) {
                if (selection.equals(selected)) return result;
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This review has already been confirmed. Prepare another run in Chat.");
            }
            if (consumed || !Instant.now().isBefore(expires)) {
                execute = null;
                throw new ResponseStatusException(HttpStatus.GONE, "This review is closed. Ask Chat to prepare it again.");
            }
            consumed = true;
            selection = selected;
            var operation = execute;
            execute = null;
            result = operation.apply(selected);
            return result;
        }

        synchronized void cancel() {
            consumed = true;
            execute = null;
        }
    }
}
