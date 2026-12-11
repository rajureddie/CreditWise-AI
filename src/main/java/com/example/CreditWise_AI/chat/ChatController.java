package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.AgentFailure;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatMessage;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.GeminiRateLimited;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.GeminiUnavailable;
import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.chat.ChatActionService.Review;
import com.example.CreditWise_AI.chat.ChatAgentService.Step;
import com.example.CreditWise_AI.chat.ChatDataService.Result;
import com.example.CreditWise_AI.chat.ChatDataService.Table;
import com.example.CreditWise_AI.chat.ChatDataService.LookupDetails;
import com.example.CreditWise_AI.chat.ChatImportService.ImportReport;
import com.example.CreditWise_AI.chat.ChatLookupRouter.Query;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

@RestController
public class ChatController {
    private static final UUID LEGACY_CONVERSATION = new UUID(0, 0);
    private static final Pattern AGENT_REVIEW = Pattern.compile(
            "(?:review|retry|rerun) (?:the )?(birthday email|voucher) agent for ([1-9]\\d{3}-\\d{2})");
    private static final Pattern IMPORT_HELP = Pattern.compile(
            "(?:help me )?(?:bulk import|import|upload) (?:(?:a |the )?csv(?: of)? )?(?:customers?|transactions?|(?:customer|transaction) csv)");
    private static final Pattern MODE_COMPARISON = Pattern.compile(
            "(?:what(?: is|['’]s) the difference|explain the difference|is there (?:a|any) difference)"
                    + " [^.!?\\r\\n]*\\b(?:agentic|agent) mode\\b[^.!?\\r\\n]*[?.]?",
            Pattern.CASE_INSENSITIVE);
    private final GeminiCampaignClient gemini;
    private final ChatDataService data;
    private final CampaignCalendar calendar;
    private final ChatActionService actions;
    private final ChatImportService imports;
    private final ChatReportService reports;
    private final ChatAgentService agent;

    ChatController(GeminiCampaignClient gemini, ChatDataService data, CampaignCalendar calendar, ChatActionService actions,
                   ChatImportService imports, ChatReportService reports, ChatAgentService agent) {
        this.gemini = gemini;
        this.data = data;
        this.calendar = calendar;
        this.actions = actions;
        this.imports = imports;
        this.reports = reports;
        this.agent = agent;
    }

    @PostMapping(path = "/api/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ChatResponse send(@RequestBody ChatRequest request, HttpServletRequest browser) {
        List<ChatMessage> messages = request.messages();
        if (messages == null || messages.isEmpty() || messages.size() > 15 || messages.size() % 2 == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send a message with up to seven prior exchanges.");
        }
        for (int index = 0; index < messages.size(); index++) {
            ChatMessage message = messages.get(index);
            boolean user = index % 2 == 0;
            String expectedRole = user ? "user" : "assistant";
            int limit = user ? 4000 : 12000;
            if (message == null || !expectedRole.equals(message.role()) || message.text() == null
                    || message.text().isBlank() || message.text().length() > limit) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Use nonblank chat messages in conversation order. User messages can contain up to 4,000 characters.");
            }
        }
        boolean agenticMode = Boolean.TRUE.equals(request.agenticMode());
        String text = messages.get(messages.size() - 1).text();
        String question = ChatLookupRouter.normalize(text);
        if (MODE_COMPARISON.matcher(text.strip()).matches()) {
            return modeComparison(agenticMode);
        }
        if (IMPORT_HELP.matcher(question).matches()) {
            return new ChatResponse("Use the CSV attachment button to choose a customer or transaction file. Review the row results before confirming.", null, null);
        }
        var today = calendar.today();
        UUID conversation = conversation(request.conversationId());
        ChatSession state = ChatSession.get(browser, false);
        Query prior = state == null ? null : state.lastLookup(conversation);
        if (prior == null && request.conversationId() == null) prior = legacyContext(messages, today);
        try {
            var retry = AGENT_REVIEW.matcher(question);
            if (agenticMode && retry.matches()) {
                var args = JsonNodeFactory.instance.objectNode().put("month", retry.group(2))
                        .put("agent", "birthday email".equals(retry.group(1)) ? "email" : "voucher");
                return review(new ChatLookup("review_campaign_run", args), today, true, browser, conversation);
            }
            var direct = ChatLookupRouter.direct(question, prior, today);
            if (direct != null) {
                if (direct.clarification() != null) return new ChatResponse(direct.clarification(), null, null);
                return lookup(direct.query(), today, agenticMode, browser, conversation);
            }
            if (!gemini.configured()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Set GEMINI_API_KEY in the backend environment to use open-ended Chat.");
            }
            var turn = prior != null ? gemini.replyToChat(messages, today, agenticMode, prior.name() + " " + prior.args())
                    : agenticMode ? gemini.replyToChat(messages, today, true) : gemini.replyToChat(messages, today);
            if (agenticMode && turn.continuation() != null) {
                return agentReply(turn, today, browser, conversation);
            }
            String expected = ChatLookupRouter.expectedLookup(question);
            if (expected != null && !matches(expected, turn.lookup())) {
                return new ChatResponse(clarification(expected), null, null);
            }
            if (turn.lookup() == null) return new ChatResponse(turn.text(), null, null);
            if (actions.handles(turn.lookup())) return review(turn.lookup(), today, agenticMode, browser, conversation);
            return lookup(ChatLookupRouter.fromModel(turn.lookup(), question, prior, today), today, agenticMode, browser, conversation);
        } catch (GeminiRateLimited failure) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, failure.getMessage());
        } catch (GeminiUnavailable failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, failure.getMessage());
        } catch (AgentFailure failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, failure.getMessage());
        } catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() != 400) throw failure;
            return new ChatResponse(failure.getReason(), null, null);
        }
    }

    private ChatResponse agentReply(GeminiCampaignClient.ChatTurn turn, LocalDate today, HttpServletRequest browser, UUID conversation) {
        var outcome = agent.run(turn, today, query -> read(query, today));
        var steps = outcome.steps();
        Review review = null;
        if (!steps.isEmpty() && (steps.size() > 1 || outcome.lastLookup() != null)) {
            ChatSession.get(browser, true).remember(conversation, outcome.lastLookup());
        }
        if (outcome.pending() != null) {
            ChatSession.get(browser, true).save(conversation, outcome.pending());
            review = outcome.pending().review();
        }
        var single = steps.size() == 1 ? steps.get(0) : null;
        return new ChatResponse(outcome.reply(), single == null ? null : single.table(), review,
                single == null ? null : single.lookup(), null, steps);
    }

    private Query legacyContext(List<ChatMessage> messages, LocalDate today) {
        for (int index = messages.size() - 3; index >= 0; index -= 2) {
            try {
                var routed = ChatLookupRouter.direct(ChatLookupRouter.normalize(messages.get(index).text()), null, today);
                if (routed != null && routed.query() != null) return routed.query();
            } catch (ResponseStatusException ignored) {
                // Older clients can supply prior messages without validated filters.
            }
        }
        return null;
    }

    private boolean matches(String expected, ChatLookup actual) {
        if (actual == null) return false;
        if (expected.equals(actual.name())) return true;
        if (ChatReportCatalog.TOOL.equals(actual.name())) {
            String dataset = actual.args().path("dataset").asText();
            return switch (expected) {
                case GeminiCampaignClient.SEARCH_CUSTOMER_SPENDING -> List.of("transactions", "spending").contains(dataset);
                case ChatLookupRouter.BIRTHDAYS -> List.of("customers", "emails", "transactions", "spending", "vouchers").contains(dataset);
                default -> List.of("vouchers", "campaigns", "workflows", "spending").contains(dataset);
            };
        }
        return ChatLookupRouter.CUSTOMER_SPENDING.equals(actual.name()) && GeminiCampaignClient.LIST_VOUCHER_CANDIDATES.equals(expected);
    }

    private String clarification(String expected) {
        return switch (expected) {
            case GeminiCampaignClient.SEARCH_CUSTOMER_SPENDING -> "What net spending amount or rank should I use, and for which month?";
            case ChatLookupRouter.BIRTHDAYS -> "Which birthday month should I check?";
            default -> "Which campaign month should I check for voucher eligibility?";
        };
    }

    private ChatResponse lookup(Query query, LocalDate today, boolean agenticMode, HttpServletRequest browser, UUID conversation) {
        var result = read(query, today);
        var details = result.lookup();
        if (details.page() <= details.pages() || details.total() == 0) {
            ChatSession.get(browser, true).remember(conversation, query);
        }
        if (!agenticMode && !details.followups().isEmpty()) {
            details = new LookupDetails(details.source(), details.month(), details.spendingMonth(), details.filters(),
                    details.total(), details.page(), details.pages(), List.of());
        }
        return new ChatResponse(result.reply(), result.table(), null, details, null);
    }

    private Result read(Query query, LocalDate today) {
        return ChatReportCatalog.TOOL.equals(query.name()) ? reports.run(query.args(), today) : data.lookup(query.lookup(), today);
    }

    private ChatResponse review(ChatLookup tool, LocalDate today, boolean agenticMode, HttpServletRequest browser, UUID conversation) {
        try {
            Pending pending = actions.review(tool, today, agenticMode);
            ChatSession.get(browser, true).save(conversation, pending);
            return new ChatResponse("Review this action before you confirm.", null, pending.review());
        } catch (ResponseStatusException failure) {
            if (!failure.getStatusCode().is4xxClientError()) throw failure;
            return new ChatResponse(failure.getReason(), null, null);
        }
    }

    private ChatResponse modeComparison(boolean agenticMode) {
        String mode = agenticMode ? "On" : "Off";
        return new ChatResponse("""
                Agentic Mode is currently %s. Both modes can look up birthdays and voucher eligibility.

                With Agentic Mode Off, Chat prepares one combined live campaign review for birthday emails and vouchers.
                With Agentic Mode On, Chat can run several lookups and explain the combined results. Campaign Studio lets you approve the Birthday Email Agent, the Voucher Agent, or both. It runs each selected agent as a separate step and reports the result for each.

                Both modes require your confirmation before a live campaign runs from Chat.
                """.formatted(mode).strip(), null, null);
    }

    @PostMapping(path = "/api/chat/actions/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ChatResponse confirm(@PathVariable UUID id, @RequestBody(required = false) ConfirmRequest request, HttpServletRequest browser) {
        var result = pending(id, browser).confirm(request == null ? null : request.agents());
        return new ChatResponse(result.reply(), null, null, null, result.importReport());
    }

    @DeleteMapping("/api/chat/actions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id, HttpServletRequest browser) {
        pending(id, browser).cancel();
    }

    @PostMapping(path = "/api/chat/imports/{resource}/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatResponse previewImport(@PathVariable String resource, @RequestParam("file") MultipartFile file,
                                      @RequestParam(required = false) UUID conversationId, HttpServletRequest browser) {
        var preview = imports.preview(resource, file);
        if (preview.action() == null) {
            return new ChatResponse("No rows are ready to import. Review the row results and upload a corrected file.",
                    null, null, null, preview.report());
        }
        ChatSession.get(browser, true).save(conversation(conversationId), preview.action());
        return new ChatResponse("Review the CSV results before confirming the import.", null, preview.action().review(), null, preview.report());
    }

    @DeleteMapping("/api/chat/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@PathVariable UUID id, HttpServletRequest browser) {
        var session = ChatSession.get(browser, false);
        if (session != null) session.clear(id);
    }

    private Pending pending(UUID id, HttpServletRequest browser) {
        var session = ChatSession.get(browser, false);
        var pending = session == null ? null : session.pending(id);
        if (pending != null) return pending;
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This review is unavailable. Ask Chat to prepare it again.");
    }

    private UUID conversation(UUID id) {
        return id == null ? LEGACY_CONVERSATION : id;
    }

    public record ChatRequest(List<ChatMessage> messages, Boolean agenticMode, UUID conversationId) {}
    public record ConfirmRequest(List<String> agents) {}
    public record ChatResponse(String reply, Table table, Review action, LookupDetails lookup, ImportReport importReport, List<Step> steps) {
        ChatResponse(String reply, Table table, Review action) {
            this(reply, table, action, null, null);
        }

        ChatResponse(String reply, Table table, Review action, LookupDetails lookup, ImportReport importReport) {
            this(reply, table, action, lookup, importReport, List.of());
        }
    }
}
