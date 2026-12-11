package com.example.CreditWise_AI.chat;

import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.LIST_VOUCHER_CANDIDATES;
import static com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.SEARCH_CUSTOMER_SPENDING;

import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.AgentFailure;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatTurn;
import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.chat.ChatDataService.LookupDetails;
import com.example.CreditWise_AI.chat.ChatDataService.Result;
import com.example.CreditWise_AI.chat.ChatDataService.Table;
import com.example.CreditWise_AI.chat.ChatLookupRouter.Query;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ChatAgentService {
    private static final int MAX_LOOKUPS = 4;
    private static final int MAX_ROUNDS = 3;
    private static final int MODEL_SAMPLE_ROWS = 8;
    private static final int DISPLAY_ROWS = 12;
    private static final Set<String> READS = Set.of(ChatReportCatalog.TOOL, ChatLookupRouter.BIRTHDAYS, ChatLookupRouter.SUMMARY,
            ChatLookupRouter.DELIVERY, ChatLookupRouter.CUSTOMER_SPENDING, LIST_VOUCHER_CANDIDATES, SEARCH_CUSTOMER_SPENDING);
    private static final Set<String> REFERENCES = Set.of("reference", "customer reference", "transaction reference");
    private static final Set<String> CATEGORY_COLUMNS = Set.of("metric", "workflow", "status", "kind", "outcome",
            "tier", "birthday emails", "rewards emails", "voucher candidate");
    private static final Set<String> PERIOD_COLUMNS = Set.of("transaction month", "campaign month", "spending month");
    private static final Set<String> NUMBER_COLUMNS = Set.of("count", "amount", "net spending", "spending", "queued",
            "sending", "accepted", "rejected", "unconfirmed", "simulated", "recorded", "vouchers issued", "vouchers",
            "birthday emails", "reward emails", "customers");
    private static final Pattern NUMBER = Pattern.compile("₹?\\s*-?\\d[\\d,]*(?:\\.\\d+)?");
    private static final Pattern REFERENCE = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,39}");
    private static final Pattern PERIOD = Pattern.compile("[1-9]\\d{3}-(?:0[1-9]|1[0-2])");
    private static final Pattern CATEGORY = Pattern.compile("[a-zA-Z][a-zA-Z _-]{0,39}");

    private final ChatActionService actions;

    ChatAgentService(ChatActionService actions) {
        this.actions = actions;
    }

    Outcome run(ChatTurn first, LocalDate today, Function<Query, Result> read) {
        var steps = new ArrayList<Step>();
        var attempted = new HashSet<Query>();
        ChatTurn turn = first;
        Query last = null;
        int checks = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            var continuation = turn.continuation();
            var replies = new ArrayList<Map<String, ?>>();
            var proposed = new ArrayList<ChatLookup>();
            for (var lookup : continuation.lookups()) {
                if (actions.handles(lookup)) {
                    proposed.add(lookup);
                    replies.add(Map.of("status", "Requires user approval"));
                    continue;
                }
                if (!READS.contains(lookup.name()) || checks >= MAX_LOOKUPS) {
                    replies.add(Map.of("error", "This read is unavailable in the current turn."));
                    continue;
                }
                try {
                    // Compound questions can contain several dates. Each tool selects its own period.
                    Query query = ChatLookupRouter.fromModel(lookup, "", null, today);
                    if (!attempted.add(query)) {
                        replies.add(Map.of("error", "This identical lookup already ran."));
                        continue;
                    }
                    checks++;
                    Result result = read.apply(query);
                    if (result.lookup().page() <= result.lookup().pages() || result.lookup().total() == 0) last = query;
                    steps.add(new Step(result.reply(), result.table(), result.lookup(), false));
                    replies.add(evidence(result));
                } catch (ResponseStatusException failure) {
                    if (!failure.getStatusCode().is4xxClientError()) throw failure;
                    replies.add(Map.of("error", failure.getReason() == null ? "Review the lookup parameters." : failure.getReason()));
                } catch (DataAccessException unavailable) {
                    replies.add(Map.of("error", "CreditWise could not complete this lookup."));
                }
            }
            if (!proposed.isEmpty()) return review(proposed, steps, last, today);
            try {
                boolean finalOnly = checks >= MAX_LOOKUPS || round == MAX_ROUNDS - 1;
                turn = continuation.respond(replies, finalOnly);
                if (turn.continuation() == null) {
                    String reply = steps.isEmpty() ? "I couldn’t complete those lookups. Which record or period should I check first?" : turn.text();
                    return outcome(reply, steps, last, null);
                }
                if (finalOnly) break;
            } catch (AgentFailure failure) {
                if (steps.isEmpty()) throw failure;
                return outcome("Gemini paused before it could explain the results. The completed lookups are below.", steps, last, null);
            }
        }
        return outcome(steps.isEmpty() ? "I couldn’t complete a lookup. Which record or period should I check first?"
                : "I reached the lookup limit for this turn. The completed lookups are below.", steps, last, null);
    }

    private Outcome review(List<ChatLookup> proposed, List<Step> steps, Query last, LocalDate today) {
        if (proposed.stream().distinct().count() > 1) {
            return outcome("Which action should I prepare for review first?", steps, last, null);
        }
        try {
            Pending review = actions.review(proposed.get(0), today, true);
            return outcome("Review the proposed action before confirming.", steps, last, review);
        } catch (ResponseStatusException failure) {
            if (!failure.getStatusCode().is4xxClientError()) throw failure;
            return outcome(failure.getReason(), steps, last, null);
        }
    }

    private Outcome outcome(String reply, List<Step> steps, Query last, Pending review) {
        var display = steps.size() > 1 ? steps.stream().map(this::limitStep).toList() : List.copyOf(steps);
        return new Outcome(reply, display, steps.size() == 1 ? last : null, review);
    }

    private Step limitStep(Step step) {
        var table = step.table();
        if (table == null || table.rows().size() <= DISPLAY_ROWS) return step;
        var preview = new Table(table.caption(), table.headers(), List.copyOf(table.rows().subList(0, DISPLAY_ROWS)));
        return new Step(step.reply(), preview, step.lookup(), true);
    }

    private Map<String, ?> evidence(Result result) {
        var lookup = result.lookup();
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("source", lookup.source());
        evidence.put("summary", result.reply());
        evidence.put("matchingResults", lookup.total());
        if (lookup.month() != null) evidence.put("month", lookup.month());
        if (lookup.spendingMonth() != null) evidence.put("spendingMonth", lookup.spendingMonth());
        if (result.table() != null) {
            var table = result.table();
            var rows = table.rows().stream().limit(MODEL_SAMPLE_ROWS).map(row -> safeRow(table.headers(), row))
                    .filter(row -> !row.isEmpty()).toList();
            evidence.put("sample", rows);
            evidence.put("sampleIsLimited", table.rows().size() > rows.size() || lookup.total() > table.rows().size());
        }
        return evidence;
    }

    private Map<String, String> safeRow(List<String> headers, List<String> row) {
        var cells = new LinkedHashMap<String, String>();
        for (int index = 0; index < Math.min(headers.size(), row.size()); index++) {
            String header = headers.get(index);
            String key = header.toLowerCase(Locale.ROOT);
            String value = row.get(index);
            if (REFERENCES.contains(key) && REFERENCE.matcher(value).matches()
                    || PERIOD_COLUMNS.contains(key) && PERIOD.matcher(value).matches()
                    || CATEGORY_COLUMNS.contains(key) && CATEGORY.matcher(value).matches()
                    || numericColumn(key) && NUMBER.matcher(value).matches()) {
                cells.put(header, value);
            }
        }
        return cells;
    }

    private boolean numericColumn(String header) {
        return NUMBER_COLUMNS.contains(header) || header.startsWith("count distinct · ") || header.startsWith("sum · ")
                || header.startsWith("avg · ") || header.startsWith("min · ") || header.startsWith("max · ");
    }

    public record Step(String reply, Table table, LookupDetails lookup, boolean limited) {}
    record Outcome(String reply, List<Step> steps, Query lastLookup, Pending pending) {}
}
