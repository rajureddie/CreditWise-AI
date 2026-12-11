package com.example.CreditWise_AI.chat;

import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.LIST_VOUCHER_CANDIDATES;
import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.SEARCH_CUSTOMER_SPENDING;

import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

final class ChatLookupRouter {
    static final String BIRTHDAYS = "list_customer_birthdays";
    static final String DELIVERY = "get_campaign_delivery_status";
    static final String SUMMARY = "get_campaign_summary";
    static final String CUSTOMER_SPENDING = "get_customer_spending";
    static final String NAMED_MONTHS = "january|february|march|april|may|june|july|august|september|october|november|december";
    private static final String PERIOD = "(?:this|next|last|previous) month|(?:this|next|last|previous) month['’]s"
            + "|(?:" + NAMED_MONTHS + ")(?: [1-9]\\d{3})?|[1-9]\\d{3}-\\d{2}";
    private static final Pattern MONTH = Pattern.compile("\\b(" + PERIOD + ")\\b");
    private static final Pattern CUSTOMER_REFERENCE = Pattern.compile("(?:use |customer reference |reference )?([a-z0-9][a-z0-9_-]{1,39})");
    private static final Pattern BIRTHDAY = Pattern.compile(
            "(?:who has|who have|which customers have|how many|list|show(?: me)?|find|count|what about)? ?(?:the )?"
                    + "(?:(?:customers (?:with|who have|have|whose) )?(?:a )?(?:customer )?birthdays?"
                    + "|(?<recipients>birthday email recipients))(?: are there)?"
                    + "(?: (?:in |for )?(?<month>" + PERIOD + "))?"
                    + "(?<enabled> (?:and|with) birthday emails enabled)?");
    private static final Pattern MONTH_FIRST_BIRTHDAY = Pattern.compile(
            "(?:(?:list|show(?: me)?|find|count) (?:the )?)?(" + PERIOD + ") birthdays");
    private static final Pattern VOUCHER = Pattern.compile(
            "(?:(?:what about|list|show(?: me)?|find|count|how many) )?(?:the )?"
                    + "(?:eligible vouchers|voucher (?:eligibility|candidates|recipients)|customers (?:who )?(?:qualify|are eligible) for (?:a |demo )?vouchers?"
                    + "|who (?:qualifies|is eligible) for (?:a |demo )?vouchers?)"
                    + "(?: (?:in |for )?(?<month>" + PERIOD + "))?");
    private static final Pattern NAMED_VOUCHER = Pattern.compile(
            "(?:is |does |why (?:is|isn't|is not|does|doesn't|does not) )(?<customer>[^?]{1,120}?)"
                    + " (?:eligible|ineligible|not eligible|qualify|not qualify) for (?:a |the |demo )?vouchers?"
                    + "(?: (?:in |for )?(?<month>" + PERIOD + "))?");
    private static final Pattern CAMPAIGN_STATUS = Pattern.compile(
            "(?:what happened (?:in|with|to)|(?:(?:show(?: me)?|check|what is|what['’]s) (?:the )?)?(?:campaign status|campaign results|campaign delivery status|email delivery status"
                    + "|voucher and email delivery results)"
                    + "|(?:show(?: me)? )?results for) ?(?:the )?(?:(?<before>" + PERIOD + ") )?(?:campaign|run)?"
                    + "(?: ?(?:in |for )?(?<after>" + PERIOD + "))?");
    private static final Pattern PERIOD_CHANGE = Pattern.compile(
            "(?:(?:what|how) about |(?:and |try |use |show me )?(?:in |for )?|(?:switch|change) (?:it |that )?to )(" + PERIOD + ")");
    private static final Pattern THRESHOLD = Pattern.compile(
            "(?:make (?:that|it)|change (?:that|it|the threshold) to|set (?:the threshold to)|(?:what|how) about) ("
                    + SpendingQuery.QUESTION_AMOUNT + ")");
    private static final Pattern PAGE = Pattern.compile("(?:(?:show(?: me)?|go to) )?(?:(next|previous) page|page (\\d{1,5}))");
    private static final Pattern TOP = Pattern.compile(
            "(?:(?:show(?: me)?|list|find) (?:the )?)?top (\\d{1,5}) (?:spenders|customers by (?:net )?spending)"
                    + "(?: (?:in |for |during )?(" + PERIOD + "))?");
    private static final Pattern RANGE = Pattern.compile(
            "(?:(?:show(?: me)?|list|find|count) )?(?:customers? (?:who |that )?|who )(?:spent|spend) between ("
                    + SpendingQuery.QUESTION_AMOUNT + ") and (" + SpendingQuery.QUESTION_AMOUNT + ")"
                    + "(?: (?:in |for |during )?(" + PERIOD + "))?");
    private static final Pattern SPENDING_INTENT = Pattern.compile(
            "\\b(?:customers? (?:who |that )?(?:spent|spend)|(?:top|highest|biggest) spenders|customers? (?:with|by) (?:net )?spending)\\b");
    private static final Pattern BIRTHDAY_INTENT = Pattern.compile(
            "\\b(?:who has (?:a )?birthdays?|customers [^?]{0,35}birthdays?|birthday email recipients|how many birthdays)\\b");
    private static final Pattern VOUCHER_INTENT = Pattern.compile(
            "\\b(?:eligible vouchers|voucher (?:eligibility|candidates|recipients)|(?:qualify|qualifies|eligible) for (?:a |the |demo )?vouchers?)\\b");
    private static final Pattern REPORT_LIST = Pattern.compile(
            "(?:(?:list|show(?: me)?|count|how many) (?:all |the )?)(customers|transactions|issued vouchers|email history|agent activity|saved campaign runs|campaign workflow runs|saved campaign spending)(?: are there)?");

    private ChatLookupRouter() {}

    static Routed direct(String question, Query prior, LocalDate today) {
        var report = REPORT_LIST.matcher(question);
        if (report.matches()) {
            String dataset = switch (report.group(1)) {
                case "issued vouchers" -> "vouchers";
                case "email history" -> "emails";
                case "agent activity" -> "agent_activity";
                case "saved campaign runs" -> "campaigns";
                case "campaign workflow runs" -> "workflows";
                case "saved campaign spending" -> "spending";
                default -> report.group(1);
            };
            var args = JsonNodeFactory.instance.objectNode().put("dataset", dataset);
            if (question.startsWith("count ") || question.startsWith("how many ")) args.putObject("metric").put("function", "count");
            return new Routed(new Query(ChatReportCatalog.TOOL, args, false), null);
        }
        if (prior != null && CUSTOMER_SPENDING.equals(prior.name())) {
            var reference = CUSTOMER_REFERENCE.matcher(question);
            if (reference.matches() && (question.contains("reference ") || reference.group(1).matches(".*[0-9_-].*"))) {
                return new Routed(prior.with(prior.args().deepCopy().put("customer", reference.group(1))), null);
            }
        }
        var page = PAGE.matcher(question);
        if (page.matches()) {
            if (prior == null || !prior.pageable()) return clarify("Which customer list should I page through?");
            int oldPage = prior.args().path("page").asInt(1);
            int requested = page.group(1) == null ? Integer.parseInt(page.group(2))
                    : oldPage + ("next".equals(page.group(1)) ? 1 : -1);
            if (requested < 1 || requested > 10000) return clarify("Choose a results page from 1 to 10,000.");
            return new Routed(prior.with(prior.args().deepCopy().put("page", requested)), null);
        }
        var threshold = THRESHOLD.matcher(question);
        if (threshold.matches()) {
            if (prior == null || !SEARCH_CUSTOMER_SPENDING.equals(prior.name())) {
                return clarify("Which spending search should I apply that threshold to?");
            }
            String comparison = prior.args().path("comparison").asText();
            if ("any".equals(comparison) || "between".equals(comparison)) {
                return clarify("Should I use that amount as a minimum, maximum, or exact match?");
            }
            return new Routed(prior.with(prior.args().deepCopy()
                    .put("amount", SpendingQuery.questionAmount(threshold.group(1))).put("page", 1)), null);
        }
        var change = PERIOD_CHANGE.matcher(question);
        if (change.matches()) {
            if (prior == null) return clarify("What should I look up for that month?");
            if (ChatReportCatalog.TOOL.equals(prior.name())) return null;
            return route(prior.name(), prior.args().deepCopy().put("month", change.group(1)).put("page", 1), true, today);
        }

        var spending = SpendingQuery.fromQuestion(question, today);
        if (spending != null) return route(SEARCH_CUSTOMER_SPENDING, spending.arguments(), monthIn(question) != null, today);
        var top = TOP.matcher(question);
        if (top.matches()) return route(SEARCH_CUSTOMER_SPENDING, arguments(top.group(2)).put("top", Integer.parseInt(top.group(1))), top.group(2) != null, today);
        var range = RANGE.matcher(question);
        if (range.matches()) {
            return route(SEARCH_CUSTOMER_SPENDING, arguments(range.group(3)).put("comparison", "between")
                    .put("amount", SpendingQuery.questionAmount(range.group(1))).put("upperAmount", SpendingQuery.questionAmount(range.group(2))),
                    range.group(3) != null, today);
        }
        var birthday = BIRTHDAY.matcher(question);
        if (birthday.matches()) return route(BIRTHDAYS, arguments(birthday.group("month"))
                .put("eligibleOnly", birthday.group("recipients") != null || birthday.group("enabled") != null), birthday.group("month") != null, today);
        var monthFirst = MONTH_FIRST_BIRTHDAY.matcher(question);
        if (monthFirst.matches()) return route(BIRTHDAYS, arguments(monthFirst.group(1)), true, today);
        var named = NAMED_VOUCHER.matcher(question);
        if (named.matches()) {
            int start = named.start("customer");
            return route(CUSTOMER_SPENDING, arguments(named.group("month")).put("customer", question.substring(start, named.end("customer"))),
                    named.group("month") != null, today);
        }
        var voucher = VOUCHER.matcher(question);
        if (voucher.matches()) {
            String period = voucher.group("month");
            if (period == null && prior != null && prior.explicitMonth() && followup(question)) {
                period = prior.args().path("month").asText();
            }
            return route(LIST_VOUCHER_CANDIDATES, arguments(period), period != null, today);
        }
        var campaign = CAMPAIGN_STATUS.matcher(question);
        if (campaign.matches()) {
            String period = campaign.group("after") == null ? campaign.group("before") : campaign.group("after");
            if (period == null && prior != null && (DELIVERY.equals(prior.name()) || SUMMARY.equals(prior.name()))) {
                period = prior.args().path("month").asText();
            }
            return route(DELIVERY, arguments(period), period != null, today);
        }
        return null;
    }

    static Query fromModel(ChatLookup lookup, String question, Query prior, LocalDate today) {
        if (!(lookup.args() instanceof ObjectNode args)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "I need valid filters to look that up.");
        }
        if (ChatReportCatalog.TOOL.equals(lookup.name())) return new Query(lookup.name(), args.deepCopy(), false);
        String period = monthIn(question);
        boolean explicit = period != null;
        var resolved = args.deepCopy();
        if (explicit) {
            resolved.put("month", period);
        } else if (prior != null && (followup(question) || prior.name().equals(lookup.name()))) {
            if (prior.name().equals(lookup.name()) || (LIST_VOUCHER_CANDIDATES.equals(lookup.name()) && prior.explicitMonth())) {
                resolved.put("month", prior.args().path("month").asText());
                explicit = prior.explicitMonth();
            }
        }
        return route(lookup.name(), resolved, explicit, today).query();
    }

    static String expectedLookup(String question) {
        if (VOUCHER_INTENT.matcher(question).find()) return LIST_VOUCHER_CANDIDATES;
        if (SPENDING_INTENT.matcher(question).find()) return SEARCH_CUSTOMER_SPENDING;
        if (BIRTHDAY_INTENT.matcher(question).find()) return BIRTHDAYS;
        return null;
    }

    static String normalize(String question) {
        return question.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("[.?!]+$", "").strip();
    }

    static String monthIn(String text) {
        var matcher = MONTH.matcher(text);
        while (matcher.find()) {
            if (!"may".equals(matcher.group(1)) || !text.substring(matcher.end()).startsWith(" i ")) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private static boolean followup(String question) {
        return question.startsWith("what about ") || question.startsWith("how about ") || question.startsWith("and ");
    }

    private static Routed route(String name, ObjectNode args, boolean explicit, LocalDate today) {
        String period = args.path("month").asText(SEARCH_CUSTOMER_SPENDING.equals(name) ? "previous" : "this");
        period = period.replaceFirst("['’]s$", "");
        String canonical = BIRTHDAYS.equals(name) && period.matches(NAMED_MONTHS)
                ? period : SpendingQuery.month(period, today).toString();
        var filters = JsonNodeFactory.instance.objectNode().put("month", canonical);
        for (String field : fields(name)) {
            if (args.has(field)) filters.set(field, args.get(field));
        }
        return new Routed(new Query(name, filters, explicit), null);
    }

    private static String[] fields(String name) {
        return switch (name) {
            case BIRTHDAYS -> new String[]{"eligibleOnly", "page"};
            case LIST_VOUCHER_CANDIDATES -> new String[]{"page"};
            case SEARCH_CUSTOMER_SPENDING -> new String[]{"comparison", "amount", "upperAmount", "top", "page"};
            case CUSTOMER_SPENDING -> new String[]{"customer"};
            default -> new String[0];
        };
    }

    private static ObjectNode arguments(String period) {
        var args = JsonNodeFactory.instance.objectNode();
        if (period != null) args.put("month", period);
        return args;
    }

    private static Routed clarify(String question) {
        return new Routed(null, question);
    }

    record Routed(Query query, String clarification) {}

    record Query(String name, ObjectNode args, boolean explicitMonth) {
        Query with(ObjectNode replacement) {
            return new Query(name, replacement, explicitMonth);
        }

        boolean pageable() {
            return BIRTHDAYS.equals(name) || LIST_VOUCHER_CANDIDATES.equals(name) || SEARCH_CUSTOMER_SPENDING.equals(name)
                    || ChatReportCatalog.TOOL.equals(name);
        }

        ChatLookup lookup() {
            return new ChatLookup(name, args);
        }
    }
}
