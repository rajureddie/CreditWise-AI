package com.example.CreditWise_AI.chat;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

record SpendingQuery(YearMonth month, Comparison comparison, BigDecimal amount, BigDecimal upperAmount, int top, int page) {
    private static final Pattern NAMED_MONTH = Pattern.compile(
            "(january|february|march|april|may|june|july|august|september|october|november|december)(?: ([1-9]\\d{3}))?");
    private static final Pattern SIMPLE_QUESTION = Pattern.compile(
            "(?:(?:please\\s+)?(?:show(?: me)?|list|find|get|give me|how many|count|which)\\s+(?:the\\s+)?)?"
                    + "(?:customers?(?:\\s+(?:who|that))?|who)\\s+"
                    + "(?:(?:have\\s+)?(?:spent|spend)|(?:with|whose) (?:net )?spending(?: (?:of|is|was))?)\\s*"
                    + "(?<operator>at least|at most|no less than|no more th[ae]n|more th[ae]n|greater th[ae]n|less th[ae]n"
                    + "|over|above|under|below|exactly|>=|<=|>|<|=)\\s*"
                    + "(?:₹\\s*|inr\\s*|rs\\.?\\s*)?(?<amount>-?(?:\\d{1,3}(?:,\\d{2})*,\\d{3}|\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)"
                    + "(?<thousands>k)?(?:\\s+(?:inr|rupees))?"
                    + "(?:\\s+(?:(?:in|during|for)\\s+)?(?<month>(?:this|last|previous|next) month|"
                    + NAMED_MONTH.pattern() + "|[1-9]\\d{3}-\\d{2}))?[?.]?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INR_AMOUNT = Pattern.compile("-?\\d{1,18}(?:\\.\\d{1,2})?");
    static final String QUESTION_AMOUNT = "(?:₹\\s*|inr\\s*|rs\\.?\\s*)?-?[0-9][0-9,]*(?:\\.[0-9]{1,2})?k?";

    static SpendingQuery fromQuestion(String question, LocalDate today) {
        var match = SIMPLE_QUESTION.matcher(question.strip());
        if (!match.matches()) return null;
        BigDecimal amount = parseAmount(match.group("amount").replace(",", ""));
        if (match.group("thousands") != null) amount = amount.movePointRight(3);
        Comparison comparison = switch (match.group("operator").toLowerCase(Locale.ROOT)) {
            case "more than", "more then", "greater than", "greater then", "over", "above", ">" -> Comparison.GT;
            case "at least", "no less than", ">=" -> Comparison.GTE;
            case "less than", "less then", "under", "below", "<" -> Comparison.LT;
            case "at most", "no more than", "no more then", "<=" -> Comparison.LTE;
            default -> Comparison.EQ;
        };
        String period = match.group("month") == null ? "previous" : match.group("month");
        return new SpendingQuery(month(period, today), comparison, amount, null, 0, 1);
    }

    static SpendingQuery fromTool(JsonNode args, LocalDate today, int page) {
        String rawComparison = args.path("comparison").asText("").strip();
        Comparison comparison;
        try {
            comparison = rawComparison.isEmpty() ? Comparison.ANY
                    : Comparison.valueOf(rawComparison.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw badRequest("Choose a spending comparison such as over, at least, or between.");
        }
        BigDecimal amount = args.hasNonNull("amount") ? parseAmount(args.path("amount").asText()) : null;
        BigDecimal upper = args.hasNonNull("upperAmount") ? parseAmount(args.path("upperAmount").asText()) : null;
        if ((comparison == Comparison.ANY) != (amount == null)) {
            throw badRequest("Include both a spending comparison and an amount.");
        }
        if ((comparison == Comparison.BETWEEN) != (upper != null)
                || (comparison == Comparison.BETWEEN && amount.compareTo(upper) > 0)) {
            throw badRequest("Enter a spending range with a lower and upper amount in order.");
        }
        JsonNode topArg = args.path("top");
        int top = topArg.isMissingNode() ? 0 : topArg.asInt(0);
        if (!topArg.isMissingNode() && (top < 1 || top > 10000)) {
            throw badRequest("Choose how many top spenders to show, from 1 to 10,000.");
        }
        return new SpendingQuery(month(args.path("month").asText("previous"), today), comparison, amount, upper, top, page);
    }

    boolean matches(BigDecimal netSpending) {
        if (comparison == Comparison.ANY) return true;
        int compared = netSpending.compareTo(amount);
        return switch (comparison) {
            case GT -> compared > 0;
            case GTE -> compared >= 0;
            case LT -> compared < 0;
            case LTE -> compared <= 0;
            case EQ -> compared == 0;
            case BETWEEN -> compared >= 0 && netSpending.compareTo(upperAmount) <= 0;
            case ANY -> true;
        };
    }

    ObjectNode arguments() {
        var args = JsonNodeFactory.instance.objectNode().put("month", month.toString())
                .put("comparison", comparison.name().toLowerCase(Locale.ROOT)).put("page", page);
        if (amount != null) args.put("amount", amount.toPlainString());
        if (upperAmount != null) args.put("upperAmount", upperAmount.toPlainString());
        if (top > 0) args.put("top", top);
        return args;
    }

    static String questionAmount(String value) {
        String amount = value.strip().toLowerCase(Locale.ROOT).replaceFirst("^(?:₹|inr|rs\\.?)\\s*", "");
        boolean thousands = amount.endsWith("k");
        if (thousands) amount = amount.substring(0, amount.length() - 1);
        if (amount.contains(",") && !amount.matches("-?(?:\\d{1,3}(?:,\\d{3})+|\\d{1,3}(?:,\\d{2})*,\\d{3})(?:\\.\\d{1,2})?")) {
            throw badRequest("Check the commas in the spending amount.");
        }
        BigDecimal parsed = parseAmount(amount.replace(",", ""));
        return (thousands ? parsed.movePointRight(3).stripTrailingZeros() : parsed).toPlainString();
    }

    String condition(NumberFormat money) {
        return switch (comparison) {
            case ANY -> "";
            case GT -> "over " + money.format(amount);
            case GTE -> "at least " + money.format(amount);
            case LT -> "under " + money.format(amount);
            case LTE -> "at most " + money.format(amount);
            case EQ -> "of exactly " + money.format(amount);
            case BETWEEN -> "between %s and %s inclusive".formatted(money.format(amount), money.format(upperAmount));
        };
    }

    static YearMonth month(String period, LocalDate today) {
        String normalized = period.strip().toLowerCase(Locale.ROOT);
        var named = NAMED_MONTH.matcher(normalized);
        if (named.matches()) {
            int year = named.group(2) == null ? today.getYear() : Integer.parseInt(named.group(2));
            return YearMonth.of(year, Month.valueOf(named.group(1).toUpperCase(Locale.ROOT)));
        }
        return ChatDataService.month(normalized, today);
    }

    private static BigDecimal parseAmount(String amount) {
        if (!INR_AMOUNT.matcher(amount).matches()) {
            throw badRequest("Use an INR amount with up to two decimal places.");
        }
        return new BigDecimal(amount);
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    enum Comparison { ANY, GT, GTE, LT, LTE, EQ, BETWEEN }
}
