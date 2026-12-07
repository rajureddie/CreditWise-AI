package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.AgentFailure;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatMessage;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.GeminiUnavailable;
import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.chat.ChatActionService.Review;
import com.example.CreditWise_AI.chat.ChatDataService.Table;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ChatController {
    private static final String PENDING_ACTION = ChatController.class.getName() + ".action";
    private final GeminiCampaignClient gemini;
    private final ChatDataService data;
    private final CampaignCalendar calendar;
    private final ChatActionService actions;

    ChatController(GeminiCampaignClient gemini, ChatDataService data, CampaignCalendar calendar, ChatActionService actions) {
        this.gemini = gemini;
        this.data = data;
        this.calendar = calendar;
        this.actions = actions;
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
        if (!gemini.configured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Set GEMINI_API_KEY in the backend environment to use Chat.");
        }
        try {
            var today = calendar.today();
            var turn = gemini.replyToChat(messages, today);
            if (turn.lookup() == null) return new ChatResponse(turn.text(), null, null);
            if (actions.handles(turn.lookup())) {
                Pending pending;
                try {
                    pending = actions.review(turn.lookup(), today);
                } catch (ResponseStatusException failure) {
                    if (!failure.getStatusCode().is4xxClientError()) throw failure;
                    return new ChatResponse(failure.getReason(), null, null);
                }
                browser.getSession().setAttribute(PENDING_ACTION, pending);
                return new ChatResponse("Review this action before you confirm.", null, pending.review());
            }
            var result = data.lookup(turn.lookup(), today);
            return new ChatResponse(result.reply(), result.table(), null);
        } catch (GeminiUnavailable failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, failure.getMessage());
        } catch (AgentFailure failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, failure.getMessage());
        }
    }

    @PostMapping(path = "/api/chat/actions/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ChatResponse confirm(@PathVariable UUID id, HttpServletRequest browser) {
        return new ChatResponse(pending(id, browser).confirm(), null, null);
    }

    @DeleteMapping("/api/chat/actions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id, HttpServletRequest browser) {
        pending(id, browser).cancel();
    }

    private Pending pending(UUID id, HttpServletRequest browser) {
        var session = browser.getSession(false);
        if (session != null && session.getAttribute(PENDING_ACTION) instanceof Pending pending
                && pending.review().id().equals(id)) {
            return pending;
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This review is unavailable. Ask Chat to prepare it again.");
    }

    public record ChatRequest(List<ChatMessage> messages) {}
    public record ChatResponse(String reply, Table table, Review action) {}
}
