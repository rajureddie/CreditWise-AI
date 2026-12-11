package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.chat.ChatLookupRouter.Query;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.UUID;

final class ChatSession {
    private static final String ATTRIBUTE = ChatSession.class.getName();
    private static final int MAX_ENTRIES = 12;
    private final LinkedHashMap<UUID, Query> queries = new LinkedHashMap<>(16, 0.75f, true);
    private final LinkedHashMap<UUID, StoredReview> reviews = new LinkedHashMap<>(16, 0.75f, true);

    static ChatSession get(HttpServletRequest request, boolean create) {
        var session = request.getSession(create);
        if (session == null) return null;
        synchronized (session) {
            if (session.getAttribute(ATTRIBUTE) instanceof ChatSession existing) return existing;
            if (!create) return null;
            var state = new ChatSession();
            session.setAttribute(ATTRIBUTE, state);
            return state;
        }
    }

    synchronized Query lastLookup(UUID conversation) {
        return queries.get(conversation);
    }

    synchronized void remember(UUID conversation, Query query) {
        if (query == null) {
            queries.remove(conversation);
            return;
        }
        queries.put(conversation, query);
        if (queries.size() > MAX_ENTRIES) queries.remove(queries.keySet().iterator().next());
    }

    synchronized void save(UUID conversation, Pending pending) {
        reviews.values().stream().filter(review -> conversation.equals(review.conversation()))
                .forEach(review -> review.pending().cancel());
        reviews.put(pending.review().id(), new StoredReview(conversation, pending));
        if (reviews.size() > MAX_ENTRIES) reviews.remove(reviews.keySet().iterator().next()).pending().cancel();
    }

    synchronized Pending pending(UUID id) {
        var found = reviews.get(id);
        return found == null ? null : found.pending();
    }

    synchronized void clear(UUID conversation) {
        queries.remove(conversation);
        reviews.values().stream().filter(review -> conversation.equals(review.conversation()))
                .forEach(review -> review.pending().cancel());
    }

    private record StoredReview(UUID conversation, Pending pending) {}
}
