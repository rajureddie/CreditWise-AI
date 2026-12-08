package com.example.CreditWise_AI.campaign.service;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplate;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplates;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService.CustomerPreview;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService.Preview;
import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CampaignRunService {
    private static final BigDecimal VOUCHER_AMOUNT = new BigDecimal("500.00");
    private final TransactionTemplate transaction;
    private final JdbcClient sql;
    private final CampaignPreviewService previewService;
    private final CustomerRepository customers;
    private final CampaignCalendar calendar;
    private final GeminiCampaignClient gemini;

    public CampaignRunService(PlatformTransactionManager manager, JdbcClient sql, CampaignPreviewService previewService,
                              CustomerRepository customers, CampaignCalendar calendar, GeminiCampaignClient gemini) {
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.sql = sql;
        this.previewService = previewService;
        this.customers = customers;
        this.calendar = calendar;
        this.gemini = gemini;
    }

    public Outcome run(YearMonth month) {
        return run(month, CampaignWorkflow.COMBINED);
    }

    public Outcome run(YearMonth month, CampaignWorkflow workflow) {
        return run(month, workflow, true);
    }

    public Outcome runWithDefaultTemplates(YearMonth month, CampaignWorkflow workflow) {
        return run(month, workflow, false);
    }

    private Outcome run(YearMonth month, CampaignWorkflow workflow, boolean useGemini) {
        validateRunMonth(month);
        EmailTemplates emailTemplates = useGemini ? templates(workflow) : defaultEmailTemplates();
        if (findRun(month).isPresent()) {
            return refresh(month, workflow, emailTemplates);
        }
        try {
            return transaction.execute(status -> {
                createRun(month);
                return process(month, workflow, false, emailTemplates);
            });
        } catch (AlreadyCompleted exception) {
            return refresh(month, workflow, emailTemplates);
        }
    }

    private Outcome refresh(YearMonth month, CampaignWorkflow workflow, EmailTemplates emailTemplates) {
        return transaction.execute(status -> {
            sql.sql("select campaign_month from campaign_runs where campaign_month = ? for update")
                    .param(month.toString()).query(String.class).single();
            boolean rerun = workflow == CampaignWorkflow.COMBINED || lastWorkflowRun(month, workflow).isPresent();
            return process(month, workflow, rerun, emailTemplates);
        });
    }

    public void validateRunMonth(YearMonth month) {
        if (!canRun(month)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the current month or an earlier month.");
        }
    }

    public boolean canRun(YearMonth month) {
        return !month.isAfter(YearMonth.from(calendar.today()));
    }

    public Optional<Run> findRun(YearMonth month) {
        return sql.sql("select * from campaign_runs where campaign_month = ?")
                .param(month.toString()).query(this::mapRun).optional();
    }

    public Impact impact(YearMonth month) {
        validateRunMonth(month);
        return transaction.execute(status -> {
            var audience = audience(month);
            int birthdayEmails = 0;
            int rewardEmails = 0;
            int vouchers = 0;
            for (var row : audience.preview().customers()) {
                long id = audience.customers().get(row.customerReference()).getId();
                if (row.birthdayEmailEligible() && !audience.birthdayMail().contains(id)) {
                    birthdayEmails++;
                }
                if (row.rewardCandidate()) {
                    var voucher = audience.vouchers().get(id);
                    if (voucher == null) vouchers++;
                    if (canQueueReward(row, audience.voucherUsable(), voucher) && !audience.rewardMail().contains(id)) {
                        rewardEmails++;
                    }
                }
            }
            return new Impact(findRun(month).isPresent(), birthdayEmails, rewardEmails, vouchers);
        });
    }

    private void createRun(YearMonth month) {
        try {
            sql.sql("""
                    insert into campaign_runs (campaign_month, spending_month, completed_at, customer_count,
                                               birthday_count, voucher_count, reward_email_count)
                    values (?, ?, 0, 0, 0, 0, 0)
                    """).params(month.toString(), month.minusMonths(1).toString()).update();
        } catch (DuplicateKeyException exception) {
            throw new AlreadyCompleted();
        }
    }

    private Outcome process(YearMonth month, CampaignWorkflow workflow, boolean rerun, EmailTemplates emailTemplates) {
        if (workflow == CampaignWorkflow.EMAIL) return processBirthdayEmails(month, rerun, emailTemplates.birthday());
        String campaignMonth = month.toString();
        var audience = audience(month);
        var preview = audience.preview();
        var vouchers = audience.vouchers();
        var birthdayMail = audience.birthdayMail();
        var rewardMail = audience.rewardMail();
        Set<Long> spendingSaved = new HashSet<>(sql.sql("select customer_id from campaign_spending where campaign_month = ?")
                .param(campaignMonth).query(Long.class).list());
        var expiresOn = month.plusMonths(1).atDay(1);
        int birthdayEmailsAdded = 0;
        int rewardEmailsAdded = 0;
        int vouchersAdded = 0;
        for (var row : preview.customers()) {
            Customer customer = audience.customers().get(row.customerReference());
            long id = customer.getId();
            saveSpending(campaignMonth, row, id, spendingSaved.contains(id));
            if (workflow == CampaignWorkflow.COMBINED && queueBirthday(month, customer, birthdayMail, emailTemplates.birthday())) {
                birthdayEmailsAdded++;
            }
            if (row.rewardCandidate()) {
                SavedVoucher voucher = vouchers.get(id);
                if (voucher == null) {
                    String code = "CW-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
                    sql.sql("insert into campaign_vouchers (campaign_month, customer_id, code, amount, expires_on) values (?, ?, ?, ?, ?)")
                            .params(campaignMonth, id, code, VOUCHER_AMOUNT, expiresOn).update();
                    voucher = new SavedVoucher(id, code, false);
                    vouchers.put(id, voucher);
                    vouchersAdded++;
                }
                if (canQueueReward(row, audience.voucherUsable(), voucher) && rewardMail.add(id)) {
                    EmailTemplate template = emailTemplates.reward();
                    var values = Map.of("name", customer.getName(), "voucherCode", voucher.code(),
                            "expiryDate", expiresOn.toString());
                    queue(campaignMonth, customer, "REWARD", template.renderSubject(values), template.renderBody(values));
                    rewardEmailsAdded++;
                }
            }
        }
        long completedAt = Instant.now().toEpochMilli();
        sql.sql("""
                update campaign_runs
                set completed_at = ?, customer_count = ?, birthday_count = ?, voucher_count = ?, reward_email_count = ?
                where campaign_month = ?
                """).params(completedAt, preview.total(), birthdayMail.size(),
                vouchers.size(), rewardMail.size(), campaignMonth).update();
        if (workflow == CampaignWorkflow.VOUCHER) recordWorkflowRun(month, workflow, completedAt, 0, rewardEmailsAdded, vouchersAdded);
        boolean unchanged = rerun && birthdayEmailsAdded == 0 && rewardEmailsAdded == 0 && vouchersAdded == 0;
        return new Outcome(readRun(campaignMonth), unchanged, rerun, birthdayEmailsAdded, rewardEmailsAdded, vouchersAdded);
    }

    private Outcome processBirthdayEmails(YearMonth month, boolean rerun, EmailTemplate template) {
        var audience = customers.findAll();
        var birthdayMail = recipients(month.toString(), "BIRTHDAY");
        int added = 0;
        for (var customer : audience) {
            if (queueBirthday(month, customer, birthdayMail, template)) added++;
        }
        long completedAt = Instant.now().toEpochMilli();
        sql.sql("update campaign_runs set completed_at = ?, customer_count = ?, birthday_count = ? where campaign_month = ?")
                .params(completedAt, audience.size(), birthdayMail.size(), month.toString()).update();
        recordWorkflowRun(month, CampaignWorkflow.EMAIL, completedAt, added, 0, 0);
        return new Outcome(readRun(month.toString()), rerun && added == 0, rerun, added, 0, 0);
    }

    private boolean queueBirthday(YearMonth month, Customer customer, Set<Long> existing, EmailTemplate template) {
        if (customer.getDateOfBirth().getMonth() != month.getMonth() || !customer.isBirthdayEmails() || !existing.add(customer.getId())) {
            return false;
        }
        var values = Map.of("name", customer.getName());
        queue(month.toString(), customer, "BIRTHDAY", template.renderSubject(values), template.renderBody(values));
        return true;
    }

    private void recordWorkflowRun(YearMonth month, CampaignWorkflow workflow, long completedAt, int birthday, int reward, int vouchers) {
        sql.sql("""
                insert into campaign_workflow_runs (campaign_month, workflow, completed_at, birthday_emails, reward_emails, vouchers)
                values (?, ?, ?, ?, ?, ?)
                """).params(month.toString(), workflow.name(), completedAt, birthday, reward, vouchers).update();
    }

    private void saveSpending(String month, CustomerPreview row, long id, boolean exists) {
        if (exists) {
            sql.sql("update campaign_spending set spending = ?, tier = ? where campaign_month = ? and customer_id = ?")
                    .params(row.spending(), row.tier().name(), month, id).update();
        } else {
            sql.sql("insert into campaign_spending (campaign_month, customer_id, spending, tier) values (?, ?, ?, ?)")
                    .params(month, id, row.spending(), row.tier().name()).update();
        }
    }

    public List<WorkflowPreview> workflowPreviews(YearMonth month) {
        return transaction.execute(status -> {
            var audience = audience(month);
            return List.of(reviewWorkflow(month, CampaignWorkflow.EMAIL, audience), reviewWorkflow(month, CampaignWorkflow.VOUCHER, audience));
        });
    }

    private WorkflowPreview reviewWorkflow(YearMonth month, CampaignWorkflow workflow, Audience audience) {
        var rows = audience.preview().customers().stream().map(row -> {
            long id = audience.customers().get(row.customerReference()).getId();
            var voucher = audience.vouchers().get(id);
            if (workflow == CampaignWorkflow.EMAIL) {
                boolean sendsEmail = row.birthdayEmailEligible() && !audience.birthdayMail().contains(id);
                String reason = !row.birthdayMatch() ? "Birthday is outside this month" : !row.birthdayEmailEligible()
                        ? "Birthday emails disabled" : sendsEmail ? "Ready to queue" : "Already queued";
                return new Recipient(row.customerReference(), row.name(), false, sendsEmail, reason, "");
            }
            boolean issuesVoucher = row.rewardCandidate() && voucher == null;
            boolean sendsEmail = row.rewardCandidate() && canQueueReward(row, audience.voucherUsable(), voucher)
                    && !audience.rewardMail().contains(id);
            String voucherStatus = !row.rewardCandidate() ? "Below ₹5,000 net spending" : issuesVoucher ? "Ready to issue" : "Already issued";
            String emailStatus = rewardEmailStatus(row, audience, id, sendsEmail);
            return new Recipient(row.customerReference(), row.name(), issuesVoucher, sendsEmail, emailStatus, voucherStatus);
        }).toList();
        var sample = workflow == CampaignWorkflow.EMAIL ? defaultEmailTemplates().birthday() : defaultEmailTemplates().reward();
        return new WorkflowPreview(workflow, lastWorkflowRun(month, workflow).orElse(null), rows,
                rows.stream().filter(Recipient::sendsEmail).count(), rows.stream().filter(Recipient::issuesVoucher).count(), sample);
    }

    private String rewardEmailStatus(CustomerPreview row, Audience audience, long id, boolean sendsEmail) {
        if (!row.rewardCandidate()) return "Below spending threshold";
        if (sendsEmail) return "Ready to queue";
        if (audience.rewardMail().contains(id)) return "Already queued";
        if (!row.rewardEmailEnabled()) return "Reward emails disabled";
        if (!audience.voucherUsable()) return "Voucher expired";
        return "Voucher already redeemed";
    }

    public List<WorkflowRun> workflowHistory() {
        return sql.sql("select * from campaign_workflow_runs order by id desc").query(this::mapWorkflowRun).list();
    }

    public Optional<WorkflowRun> lastWorkflowRun(YearMonth month, CampaignWorkflow workflow) {
        return sql.sql("select * from campaign_workflow_runs where campaign_month = ? and workflow = ? order by id desc limit 1")
                .params(month.toString(), workflow.name()).query(this::mapWorkflowRun).optional();
    }

    private WorkflowRun mapWorkflowRun(ResultSet row, int index) throws SQLException {
        return new WorkflowRun(row.getLong("id"), row.getString("campaign_month"), CampaignWorkflow.valueOf(row.getString("workflow")),
                Instant.ofEpochMilli(row.getLong("completed_at")), row.getInt("birthday_emails"), row.getInt("reward_emails"), row.getInt("vouchers"));
    }

    private Audience audience(YearMonth month) {
        String campaignMonth = month.toString();
        var preview = previewService.preview(month);
        var customerByReference = customers.findAll().stream()
                .collect(Collectors.toMap(Customer::getCustomerReference, Function.identity()));
        var vouchers = sql.sql("""
                select customer_id, code, redeemed_at from campaign_vouchers where campaign_month = ?
                """).param(campaignMonth)
                .query((row, index) -> new SavedVoucher(row.getLong("customer_id"), row.getString("code"),
                        row.getObject("redeemed_at") != null))
                .list().stream().collect(Collectors.toMap(SavedVoucher::customerId, Function.identity()));
        return new Audience(preview, customerByReference, vouchers, recipients(campaignMonth, "BIRTHDAY"),
                recipients(campaignMonth, "REWARD"), calendar.today().isBefore(month.plusMonths(1).atDay(1)));
    }

    private boolean canQueueReward(CustomerPreview row, boolean voucherUsable, SavedVoucher voucher) {
        return row.rewardEmailEnabled() && voucherUsable && (voucher == null || !voucher.redeemed());
    }

    private Set<Long> recipients(String month, String kind) {
        return new HashSet<>(sql.sql("select customer_id from campaign_mail where campaign_month = ? and message_kind = ?")
                .params(month, kind).query(Long.class).list());
    }

    private void queue(String month, Customer customer, String kind, String subject, String body) {
        sql.sql("""
                insert into campaign_mail (campaign_month, customer_id, message_kind, recipient, subject, message_body)
                values (?, ?, ?, ?, ?, ?)
                """).params(month, customer.getId(), kind, customer.getEmail(), subject, body).update();
    }

    private EmailTemplates defaultEmailTemplates() {
        return new EmailTemplates(
                new EmailTemplate("Happy birthday from CreditWise AI",
                        "Happy birthday, {{name}}! Wishing you a wonderful birthday month."),
                new EmailTemplate("Your CreditWise demo voucher",
                        "Hello {{name}}, your ₹500 demo voucher is {{voucherCode}}. It expires on {{expiryDate}}."));
    }

    private EmailTemplates templates(CampaignWorkflow workflow) {
        if (!gemini.configured()) return defaultEmailTemplates();
        return switch (workflow) {
            case EMAIL -> new EmailTemplates(gemini.generateWorkflowTemplate(workflow), null);
            case VOUCHER -> new EmailTemplates(null, gemini.generateWorkflowTemplate(workflow));
            case COMBINED -> gemini.generateEmailTemplates();
        };
    }

    public List<Run> history() {
        return sql.sql("select * from campaign_runs order by campaign_month desc").query(this::mapRun).list();
    }

    private Run readRun(String month) {
        return sql.sql("select * from campaign_runs where campaign_month = ?").param(month).query(this::mapRun).single();
    }

    private Run mapRun(ResultSet row, int index) throws SQLException {
        return new Run(row.getString("campaign_month"), row.getString("spending_month"),
                Instant.ofEpochMilli(row.getLong("completed_at")), row.getLong("customer_count"),
                row.getLong("birthday_count"), row.getLong("voucher_count"), row.getLong("reward_email_count"));
    }

    private static class AlreadyCompleted extends RuntimeException {}

    private record SavedVoucher(long customerId, String code, boolean redeemed) {}

    public record Outcome(Run run, boolean alreadyCompleted, boolean rerun, int birthdayEmailsAdded,
                          int rewardEmailsAdded, int vouchersAdded) {}

    public record Impact(boolean rerun, int birthdayEmails, int rewardEmails, int vouchers) {}

    public record WorkflowRun(long id, String campaignMonth, CampaignWorkflow workflow, Instant completedAt,
                              int birthdayEmails, int rewardEmails, int vouchers) {}

    public record WorkflowPreview(CampaignWorkflow workflow, WorkflowRun lastRun, List<Recipient> recipients,
                                  long emails, long vouchers, EmailTemplate sample) {}

    public record Recipient(String customerReference, String name, boolean issuesVoucher, boolean sendsEmail,
                            String emailStatus, String voucherStatus) {}

    private record Audience(Preview preview, Map<String, Customer> customers, Map<Long, SavedVoucher> vouchers,
                            Set<Long> birthdayMail, Set<Long> rewardMail, boolean voucherUsable) {}
    public record Run(String campaignMonth, String spendingMonth, Instant completedAt, long customers,
                      long birthdayEmails, long vouchers, long rewardEmails) {}
}
