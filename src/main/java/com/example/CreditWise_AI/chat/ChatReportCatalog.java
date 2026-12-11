package com.example.CreditWise_AI.chat;

import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.BOOLEAN;
import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.DATE;
import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.INSTANT;
import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.NUMBER;
import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.TEXT;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

public final class ChatReportCatalog {
    public static final String TOOL = "query_creditwise";
    private static final String CUSTOMER_JOIN = " join customers c on c.id = r.customer_id";
    private static final Column CUSTOMER_REFERENCE = new Column("customerReference", "c.customer_reference", TEXT);
    private static final Column CUSTOMER_NAME = new Column("customerName", "c.name", TEXT);
    private static final Column BIRTHDAY_MONTH = new Column("birthdayMonth", "month(c.date_of_birth)", NUMBER);
    private static final Column BIRTHDAY_EMAILS = new Column("birthdayEmails", "c.birthday_emails", BOOLEAN);
    private static final Column REWARD_EMAILS = new Column("rewardsEmails", "c.rewards_emails", BOOLEAN);
    private static final Column CAMPAIGN_MONTH = new Column("campaignMonth", "r.campaign_month", TEXT);

    private ChatReportCatalog() {}

    public static Map<String, Object> declaration() {
        var text = Map.of("type", "string");
        var filters = Map.of("type", "array", "items", Map.of("type", "object",
                "required", List.of("field", "op", "value"), "properties", Map.of("field", text, "value", text,
                        "op", Map.of("type", "string", "enum", List.of("eq", "ne", "gt", "gte", "lt", "lte", "contains")))));
        var datasets = Arrays.stream(Dataset.values()).map(Dataset::key).toList();
        var fields = Arrays.stream(Dataset.values()).map(dataset -> dataset.key() + " (" + dataset.columns.stream()
                .map(column -> column.key + (column.kind == INSTANT ? " [UTC timestamp]" : ""))
                .collect(Collectors.joining(", ")) + ")").collect(Collectors.joining("; "));
        return Map.of("name", TOOL, "description", "List, filter, group or summarize actual CreditWise records. Available datasets and field names: " + fields,
                "parameters", Map.of("type", "object", "required", List.of("dataset"), "properties", Map.ofEntries(
                        Map.entry("dataset", Map.of("type", "string", "enum", datasets)),
                        Map.entry("columns", Map.of("type", "array", "items", text, "description", "Fields to display for a row listing.")),
                        Map.entry("filters", filters),
                        Map.entry("match", Map.of("type", "string", "enum", List.of("all", "any"), "description", "Require all filters by default. Use any for alternatives.")),
                        Map.entry("groupBy", Map.of("type", "array", "items", text, "description", "Fields to group by with a metric.")),
                        Map.entry("metric", Map.of("type", "object", "required", List.of("function"), "properties", Map.of(
                                "function", Map.of("type", "string", "enum", List.of("count", "countDistinct", "sum", "avg", "min", "max")),
                                "field", text))),
                        Map.entry("minimumResult", Map.of("type", "string", "description", "Return metric values greater than or equal to this number.")),
                        Map.entry("aboveResult", Map.of("type", "string", "description", "Return metric values strictly greater than this number.")),
                        Map.entry("sortBy", Map.of("type", "string", "description", "Displayed field or result for a metric.")),
                        Map.entry("descending", Map.of("type", "boolean")),
                        Map.entry("limit", Map.of("type", "integer", "description", "Total rows requested, such as 10 for a top-10 ranking.")),
                        Map.entry("page", Map.of("type", "integer", "description", "One-based page. Defaults to 1.")))));
    }

    enum Kind { TEXT, BOOLEAN, DATE, NUMBER, INSTANT }

    record Column(String key, String sql, Kind kind) {}

    enum Dataset {
        CUSTOMERS("Customers", "customers c", "c.id", List.of("customerReference", "customerName", "email", "birthdayEmails", "rewardsEmails"),
                CUSTOMER_REFERENCE, CUSTOMER_NAME, new Column("email", "c.email", TEXT), new Column("dateOfBirth", "c.date_of_birth", DATE),
                BIRTHDAY_MONTH, BIRTHDAY_EMAILS, REWARD_EMAILS),
        TRANSACTIONS("Transactions", "card_transactions r" + CUSTOMER_JOIN, "r.transaction_date desc, r.id desc",
                List.of("transactionReference", "customerReference", "customerName", "transactionDate", "amount"),
                new Column("transactionReference", "r.transaction_reference", TEXT), CUSTOMER_REFERENCE, CUSTOMER_NAME,
                new Column("transactionDate", "r.transaction_date", DATE),
                new Column("transactionMonth", "substring(cast(r.transaction_date as char(10)), 1, 7)", TEXT),
                new Column("amount", "r.amount", NUMBER), BIRTHDAY_MONTH, BIRTHDAY_EMAILS, REWARD_EMAILS),
        CAMPAIGNS("Campaign runs", "campaign_runs r", "r.campaign_month desc",
                List.of("campaignMonth", "spendingMonth", "customers", "birthdayEmails", "vouchers", "rewardEmails"),
                CAMPAIGN_MONTH, new Column("spendingMonth", "r.spending_month", TEXT), new Column("completedAt", "r.completed_at", INSTANT),
                new Column("customers", "r.customer_count", NUMBER), new Column("birthdayEmails", "r.birthday_count", NUMBER),
                new Column("vouchers", "r.voucher_count", NUMBER), new Column("rewardEmails", "r.reward_email_count", NUMBER)),
        WORKFLOWS("Campaign workflow runs", "campaign_workflow_runs r", "r.id desc",
                List.of("campaignMonth", "workflow", "completedAt", "birthdayEmails", "vouchers", "rewardEmails"),
                CAMPAIGN_MONTH, new Column("workflow", "r.workflow", TEXT), new Column("completedAt", "r.completed_at", INSTANT),
                new Column("birthdayEmails", "r.birthday_emails", NUMBER), new Column("vouchers", "r.vouchers", NUMBER),
                new Column("rewardEmails", "r.reward_emails", NUMBER)),
        SPENDING("Saved campaign spending", "campaign_spending r" + CUSTOMER_JOIN, "r.campaign_month desc, c.id",
                List.of("campaignMonth", "customerReference", "customerName", "spending", "tier"),
                CAMPAIGN_MONTH, CUSTOMER_REFERENCE, CUSTOMER_NAME, new Column("spending", "r.spending", NUMBER),
                new Column("tier", "r.tier", TEXT), BIRTHDAY_MONTH, BIRTHDAY_EMAILS, REWARD_EMAILS),
        VOUCHERS("Issued vouchers", "campaign_vouchers r" + CUSTOMER_JOIN, "r.id desc",
                List.of("campaignMonth", "customerReference", "customerName", "code", "amount", "expiresOn", "status"),
                CAMPAIGN_MONTH, CUSTOMER_REFERENCE, CUSTOMER_NAME, new Column("code", "r.code", TEXT), new Column("amount", "r.amount", NUMBER),
                new Column("expiresOn", "r.expires_on", DATE), new Column("redeemedAt", "r.redeemed_at", INSTANT),
                new Column("status", "case when r.redeemed_at is not null then 'REDEEMED' when r.expires_on <= :businessDate then 'EXPIRED' else 'ACTIVE' end", TEXT),
                BIRTHDAY_MONTH, BIRTHDAY_EMAILS, REWARD_EMAILS),
        EMAILS("Email history", "campaign_mail r" + CUSTOMER_JOIN, "r.id desc",
                List.of("campaignMonth", "customerReference", "customerName", "kind", "subject", "status"),
                CAMPAIGN_MONTH, CUSTOMER_REFERENCE, CUSTOMER_NAME, new Column("kind", "r.message_kind", TEXT),
                new Column("recipient", "r.recipient", TEXT), new Column("subject", "r.subject", TEXT),
                new Column("body", "r.message_body", TEXT), new Column("deliveredAt", "r.delivered_at", INSTANT),
                new Column("status", """
                        case when r.delivery_state = 'SENDING' and coalesce(r.delivery_attempted_at, 0) < :sendingCutoff then 'UNCONFIRMED'
                             when r.delivery_state is not null then r.delivery_state
                             when r.delivered_at is not null then 'RECORDED' else 'QUEUED' end""", TEXT),
                BIRTHDAY_MONTH, BIRTHDAY_EMAILS, REWARD_EMAILS),
        AGENT_ACTIVITY("Agent activity", "agent_activity r", "r.id desc",
                List.of("campaignMonth", "workflow", "recordedAt", "mode", "action", "outcome", "detail"),
                CAMPAIGN_MONTH, new Column("workflow", "r.workflow", TEXT), new Column("recordedAt", "r.recorded_at", INSTANT),
                new Column("mode", "r.execution_mode", TEXT), new Column("action", "r.action_name", TEXT),
                new Column("outcome", "r.outcome", TEXT), new Column("detail", "r.detail", TEXT),
                new Column("attemptId", "r.attempt_id", TEXT));

        final String label;
        final String from;
        final String order;
        final List<String> defaults;
        final List<Column> columns;

        Dataset(String label, String from, String order, List<String> defaults, Column... columns) {
            this.label = label;
            this.from = from;
            this.order = order;
            this.defaults = defaults;
            this.columns = List.of(columns);
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
