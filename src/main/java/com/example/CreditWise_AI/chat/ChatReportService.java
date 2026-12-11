package com.example.CreditWise_AI.chat;

import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.NUMBER;
import static com.example.CreditWise_AI.chat.ChatReportCatalog.Kind.TEXT;

import com.example.CreditWise_AI.chat.ChatDataService.LookupDetails;
import com.example.CreditWise_AI.chat.ChatDataService.Result;
import com.example.CreditWise_AI.chat.ChatDataService.Table;
import com.example.CreditWise_AI.chat.ChatReportCatalog.Column;
import com.example.CreditWise_AI.chat.ChatReportCatalog.Dataset;
import com.example.CreditWise_AI.chat.ChatReportCatalog.Kind;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class ChatReportService {
    private static final int PAGE_SIZE = 50;
    private final JdbcClient jdbc;

    ChatReportService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, timeout = 8, isolation = Isolation.REPEATABLE_READ)
    public Result run(JsonNode args, LocalDate today) {
        Dataset dataset;
        try {
            dataset = Dataset.valueOf(args.path("dataset").asText("").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw invalid("Choose customers, transactions, campaign runs, workflows, saved spending, vouchers, email history, or agent activity.");
        }
        int page = integer(args, "page", 1, 10000);
        int limit = integer(args, "limit", Integer.MAX_VALUE, 10000);
        var metric = metric(dataset, args.path("metric"));
        var groups = columns(dataset, args.path("groupBy"), 3);
        var selected = new ArrayList<Column>();
        if (metric != null) {
            selected.addAll(groups);
            selected.add(metric);
        } else {
            if (!groups.isEmpty() || args.has("minimumResult") || args.has("aboveResult")) {
                throw invalid("Grouping and result thresholds require a metric such as count or sum.");
            }
            var requested = columns(dataset, args.path("columns"), dataset.columns.size());
            selected.addAll(requested.isEmpty() ? dataset.defaults.stream().map(name -> column(dataset, name)).toList() : requested);
        }
        var params = new HashMap<String, Object>();
        params.put("businessDate", today);
        params.put("sendingCutoff", CampaignDeliveryService.sendingCutoff().toEpochMilli());
        var filters = new ArrayList<String>();
        String body = " from " + dataset.from + where(dataset, args, params, filters);
        String selection = selected.stream().map(Column::sql).collect(Collectors.joining(", "));
        if (!groups.isEmpty()) body += " group by " + groups.stream().map(Column::sql).collect(Collectors.joining(", "));
        if (metric != null) body += having(args, metric, params, filters);
        String data = "select " + selection + body;
        String countSql = metric == null ? "select count(*)" + body
                : "select count(*) from (select " + (groups.isEmpty() ? "" : groups.stream().map(Column::sql)
                        .collect(Collectors.joining(", ")) + ", ") + metric.sql() + " as metric_value" + body + ") report_count";
        long total = jdbc.sql(countSql).params(params).query(Long.class).single();
        long visible = Math.min(total, limit);
        int pages = (int) Math.min(10000, (visible + PAGE_SIZE - 1) / PAGE_SIZE);
        long start = (long) (page - 1) * PAGE_SIZE;
        String order = order(args, dataset, selected, groups, metric);
        if (args.has("sortBy") && !args.path("sortBy").asText().isBlank()) {
            filters.add("Sorted by " + label(args.path("sortBy").asText()) + (args.path("descending").asBoolean() ? " ↓" : " ↑"));
        }
        var details = new LookupDetails(dataset.label, null, null, List.copyOf(filters), visible, page, pages, List.of());
        if (total == 0) return new Result("No matching " + dataset.label.toLowerCase(Locale.ROOT) + " results.", null, details);
        if (start >= visible) return new Result("Choose a results page from 1 to " + pages + ".", null, details);
        params.put("reportLimit", Math.min(PAGE_SIZE, visible - start));
        params.put("reportStart", start);
        var rows = jdbc.sql(data + order + " limit :reportLimit offset :reportStart").params(params).query((row, index) -> {
            var formatted = new ArrayList<String>();
            for (int field = 0; field < selected.size(); field++) {
                formatted.add(format(selected.get(field).kind(), row.getObject(field + 1)));
            }
            return List.copyOf(formatted);
        }).list();
        String reply = metric == null || !groups.isEmpty()
                ? (visible == 1 ? "1 matching result." : visible + " matching results.")
                : "Summary calculated from " + dataset.label.toLowerCase(Locale.ROOT) + ".";
        if (visible < total) reply += " Showing " + visible + " of " + total + ".";
        if (pages > 1) reply += " Page " + page + " of " + pages + ".";
        var headers = selected.stream().map(field -> field == metric ? metricLabel(args) : label(field.key())).toList();
        return new Result(reply, new Table(dataset.label, headers, rows), details);
    }

    private String where(Dataset dataset, JsonNode query, Map<String, Object> params, List<String> labels) {
        var args = query.path("filters");
        if (args.isMissingNode()) return "";
        if (!args.isArray() || args.size() > 12) throw invalid("Use up to 12 report filters.");
        String match = query.path("match").asText("all");
        if (!"all".equals(match) && !"any".equals(match)) throw invalid("Choose whether to match all or any report filters.");
        boolean any = "any".equals(match);
        if (any && args.size() > 1) labels.add("Any of these filters");
        var conditions = new ArrayList<String>();
        for (JsonNode filter : args) {
            Column field = column(dataset, filter.path("field").asText(""));
            String operation = filter.path("op").asText("");
            String raw = filter.path("value").asText("");
            Object value = value(field.kind(), raw);
            String parameter = "reportFilter" + conditions.size();
            if ("contains".equals(operation)) {
                if (field.kind() != TEXT) throw invalid("Contains is available for text fields.");
                conditions.add("locate(lower(:" + parameter + "), lower(" + field.sql() + ")) > 0");
            } else {
                String op = operator(operation);
                conditions.add(field.kind() == TEXT
                        ? "lower(" + field.sql() + ") " + op + " lower(:" + parameter + ")"
                        : field.sql() + " " + op + " :" + parameter);
            }
            params.put(parameter, value);
            labels.add(label(field.key()) + " " + operationLabel(operation) + " " + raw);
        }
        return conditions.isEmpty() ? "" : " where " + String.join(any ? " or " : " and ", conditions);
    }

    private Column metric(Dataset dataset, JsonNode args) {
        if (args.isMissingNode()) return null;
        String function = args.path("function").asText("");
        if ("count".equals(function)) return new Column("result", "count(*)", NUMBER);
        Column field = column(dataset, args.path("field").asText(""));
        if ("countDistinct".equals(function)) return new Column("result", "count(distinct " + field.sql() + ")", NUMBER);
        if (!List.of("sum", "avg", "min", "max").contains(function)) throw invalid("Choose count, distinct count, sum, average, minimum, or maximum.");
        if (List.of("sum", "avg").contains(function) && field.kind() != NUMBER) throw invalid("Choose a number field for sum or average.");
        return new Column("result", function + "(" + field.sql() + ")", field.kind());
    }

    private String having(JsonNode args, Column metric, Map<String, Object> params, List<String> labels) {
        boolean strict = args.has("aboveResult");
        if (!strict && !args.has("minimumResult")) return "";
        if (metric.kind() != NUMBER || (strict && args.has("minimumResult"))) throw invalid("Choose one numeric result threshold.");
        String threshold = args.path(strict ? "aboveResult" : "minimumResult").asText();
        params.put("metricThreshold", value(NUMBER, threshold));
        labels.add(metricLabel(args) + (strict ? " > " : " ≥ ") + threshold);
        return " having " + metric.sql() + (strict ? " > " : " >= ") + ":metricThreshold";
    }

    private String order(JsonNode args, Dataset dataset, List<Column> selected, List<Column> groups, Column metric) {
        if (metric != null && groups.isEmpty()) return "";
        String requested = args.path("sortBy").asText("");
        String stable = metric == null ? dataset.order : groups.stream().map(Column::sql).collect(Collectors.joining(", "));
        if (requested.isBlank()) return " order by " + stable;
        Column sort = selected.stream().filter(field -> field.key().equals(requested)).findFirst()
                .orElseThrow(() -> invalid("Choose a displayed column to sort the report."));
        return " order by " + sort.sql() + (args.path("descending").asBoolean() ? " desc, " : " asc, ") + stable;
    }

    private List<Column> columns(Dataset dataset, JsonNode args, int max) {
        if (args.isMissingNode()) return List.of();
        if (!args.isArray() || args.size() > max) throw invalid("Choose up to " + max + " report fields.");
        var result = new ArrayList<Column>();
        for (JsonNode key : args) result.add(column(dataset, key.asText("")));
        return result.stream().distinct().toList();
    }

    private Column column(Dataset dataset, String name) {
        return dataset.columns.stream().filter(field -> field.key().equals(name)).findFirst()
                .orElseThrow(() -> invalid("That field is unavailable in " + dataset.label + "."));
    }

    private int integer(JsonNode args, String field, int fallback, int max) {
        if (!args.has(field)) return fallback;
        var raw = args.path(field);
        int parsed = raw.asInt(0);
        if (!raw.isIntegralNumber() || parsed < 1 || parsed > max) {
            throw invalid("Choose a " + field + " from 1 to " + max + ".");
        }
        return parsed;
    }

    private Object value(Kind type, String value) {
        if (value.isBlank() || value.length() > 300) throw invalid("Enter a value for each report filter.");
        try {
            return switch (type) {
                case TEXT -> value;
                case DATE -> LocalDate.parse(value);
                case INSTANT -> (value.length() == 10 ? LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant()
                        : Instant.parse(value)).toEpochMilli();
                case NUMBER -> {
                    if (!value.matches("-?\\d{1,22}(?:\\.\\d{1,6})?")) throw new NumberFormatException();
                    yield new BigDecimal(value);
                }
                case BOOLEAN -> {
                    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) throw invalid("Use true or false for an email preference.");
                    yield Boolean.parseBoolean(value);
                }
            };
        } catch (DateTimeParseException | NumberFormatException | ArithmeticException failure) {
            throw invalid("A report filter uses an invalid number or date.");
        }
    }

    private String operator(String operation) {
        return switch (operation) {
            case "eq" -> "=";
            case "ne" -> "<>";
            case "gt" -> ">";
            case "gte" -> ">=";
            case "lt" -> "<";
            case "lte" -> "<=";
            default -> throw invalid("Choose a supported comparison for each report filter.");
        };
    }

    private String operationLabel(String operation) {
        return "contains".equals(operation) ? operation : operator(operation);
    }

    private String metricLabel(JsonNode args) {
        String function = args.path("metric").path("function").asText();
        String field = args.path("metric").path("field").asText("");
        return "count".equals(function) ? "Count" : label(function) + " · " + label(field);
    }

    private String label(String key) {
        if (key.isBlank()) return key;
        return key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1).replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
    }

    private String format(Kind type, Object value) {
        if (value == null) return "—";
        if (type == Kind.INSTANT) return Instant.ofEpochMilli(((Number) value).longValue()).toString();
        if (value instanceof BigDecimal decimal) return decimal.stripTrailingZeros().toPlainString();
        if (type == Kind.BOOLEAN) return Boolean.TRUE.equals(value) || (value instanceof Number number && number.intValue() != 0)
                ? "Yes" : "No";
        return value.toString();
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
