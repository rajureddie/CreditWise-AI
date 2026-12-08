package com.example.CreditWise_AI.campaign.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class GeminiCampaignClientTests {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void sendsChatHistoryAsTextWithLookupAndReviewTools() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var response = answer("""
                {"candidates":[{"content":{"parts":[{"thought":true,"text":"internal"},
                {"text":"A short answer."}]}}]}
                """);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(response);
        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);
        var history = List.of(new GeminiCampaignClient.ChatMessage("user", "What is Java?"),
                new GeminiCampaignClient.ChatMessage("assistant", "A programming language."),
                new GeminiCampaignClient.ChatMessage("user", "Give me a short example."));
        var turn = client.replyToChat(history, LocalDate.of(2026, 12, 7));
        assertEquals("A short answer.", turn.text());
        assertNull(turn.lookup());

        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(requests.capture(), any());
        var request = json.readTree(body(requests.getValue()));
        assertEquals("model", request.at("/contents/1/role").asText());
        assertEquals("Give me a short example.", request.at("/contents/2/parts/0/text").asText());
        var tools = request.at("/tools/0/functionDeclarations");
        assertEquals(7, tools.size());
        assertEquals("list_customer_birthdays", tools.path(0).path("name").asText());
        assertEquals("get_campaign_summary", tools.path(1).path("name").asText());
        assertEquals("get_customer_spending", tools.path(2).path("name").asText());
        assertEquals("review_campaign_run", tools.path(3).path("name").asText());
        assertEquals("review_customer_add", tools.path(4).path("name").asText());
        assertEquals("review_transaction_add", tools.path(5).path("name").asText());
        assertEquals("review_transaction_update", tools.path(6).path("name").asText());
    }

    @Test
    void retriesAnUnavailableResponseAndReturnsTheChatReply() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var unavailable = unavailable(Map.of());
        var success = answer("""
                {"candidates":[{"content":{"parts":[{"text":"Hi!"}]}}]}
                """);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(unavailable).thenReturn(success);
        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);
        var history = List.of(new GeminiCampaignClient.ChatMessage("user", "Hi"));

        assertEquals("Hi!", client.replyToChat(history, LocalDate.of(2026, 12, 7)).text());
        verify(http, times(2)).send(any(HttpRequest.class), any());
    }

    @Test
    void stopsAfterTwoRetriesWhenGeminiRemainsUnavailable() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var unavailable = unavailable(Map.of());
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(unavailable);
        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);
        var history = List.of(new GeminiCampaignClient.ChatMessage("user", "Hi"));

        assertThrows(GeminiCampaignClient.GeminiUnavailable.class,
                () -> client.replyToChat(history, LocalDate.of(2026, 12, 7)));
        verify(http, times(3)).send(any(HttpRequest.class), any());
    }

    @Test
    void returnsUnavailableWhenGeminiAsksForALongerWait() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var unavailable = unavailable(Map.of("Retry-After", List.of("30")));
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(unavailable);
        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);
        var history = List.of(new GeminiCampaignClient.ChatMessage("user", "Hi"));

        assertThrows(GeminiCampaignClient.GeminiUnavailable.class,
                () -> client.replyToChat(history, LocalDate.of(2026, 12, 7)));
        verify(http).send(any(HttpRequest.class), any());
    }

    @Test
    void usesTheConfiguredChatBackupAndKeepsTheToolResponse() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var unavailable = unavailable(Map.of("Retry-After", List.of("30")));
        var backup = answer("""
                {"candidates":[{"content":{"parts":[{"functionCall":{"name":"list_customer_birthdays","args":{"month":"next"}}}]}}]}
                """);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(unavailable).thenReturn(backup);
        var client = new GeminiCampaignClient(json, "test-key", "gemini-primary", "gemini-backup", http);
        var history = List.of(new GeminiCampaignClient.ChatMessage("user", "Who has a birthday next month?"));

        var turn = client.replyToChat(history, LocalDate.of(2026, 12, 7));
        assertEquals("list_customer_birthdays", turn.lookup().name());
        assertEquals("next", turn.lookup().args().path("month").asText());
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(requests.capture(), any());
        assertEquals("/v1beta/models/gemini-primary:generateContent", requests.getAllValues().get(0).uri().getPath());
        assertEquals("/v1beta/models/gemini-backup:generateContent", requests.getAllValues().get(1).uri().getPath());
    }

    @Test
    void generatesReusableEmailTemplatesWithoutCustomerData() throws Exception {
        HttpClient http = mock(HttpClient.class);
        String templates = json.writeValueAsString(Map.of(
                "birthday", Map.of("subject", "A birthday wish", "body", "Happy birthday, {{name}}!"),
                "reward", Map.of("subject", "Your voucher", "body",
                        "Hello {{name}}, use {{voucherCode}} by {{expiryDate}}.")));
        String apiResponse = json.writeValueAsString(Map.of("candidates", List.of(Map.of("content",
                Map.of("parts", List.of(Map.of("text", templates)))))));
        var response = answer(apiResponse);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(response);

        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);
        var result = client.generateEmailTemplates();

        assertEquals("Happy birthday, Mina!", result.birthday().renderBody(Map.of("name", "Mina")));
        assertEquals("Hello Mina, use CW-DEMO by 2026-03-01.",
                result.reward().renderBody(Map.of("name", "Mina", "voucherCode", "CW-DEMO", "expiryDate", "2026-03-01")));

        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(requests.capture(), any());
        var request = requests.getValue();
        var requestJson = json.readTree(body(request));
        assertEquals("test-key", request.headers().firstValue("x-goog-api-key").orElseThrow());
        assertEquals("application/json", requestJson.at("/generationConfig/responseMimeType").asText());
        String requestBody = new String(body(request), StandardCharsets.UTF_8);
        assertFalse(requestBody.contains("Mina"));
        assertTrue(requestBody.contains("{{voucherCode}}"));
    }

    @Test
    void rejectsEmailTemplatesMissingRequiredPlaceholders() throws Exception {
        HttpClient http = mock(HttpClient.class);
        String templates = json.writeValueAsString(Map.of(
                "birthday", Map.of("subject", "A birthday wish", "body", "Happy birthday, {{name}}!"),
                "reward", Map.of("subject", "Your voucher", "body", "Your voucher is ready.")));
        String apiResponse = json.writeValueAsString(Map.of("candidates", List.of(Map.of("content",
                Map.of("parts", List.of(Map.of("text", templates)))))));
        var response = answer(apiResponse);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(response);

        var client = new GeminiCampaignClient(json, "test-key", "gemini-test", http);

        assertThrows(GeminiCampaignClient.AgentFailure.class, client::generateEmailTemplates);
    }

    @Test
    void returnsTheToolResultWithTheOriginalModelSignatureAndCallId() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var first = answer("""
                {"candidates":[{"content":{"role":"model","parts":[{"thoughtSignature":"sample-signature",
                "functionCall":{"name":"check_spending","id":"call-1","args":{}}}]}}]}
                """);
        var second = answer("""
                {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"check_birthdays"}}]}}]}
                """);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(first, second);
        var agent = new GeminiCampaignClient(json, "test-key", "gemini-test", http).start(YearMonth.of(2026, 2));
        assertEquals(CampaignTool.CHECK_SPENDING,
                agent.choose(EnumSet.of(CampaignTool.CHECK_BIRTHDAYS, CampaignTool.CHECK_SPENDING)));
        agent.respond(CampaignTool.CHECK_SPENDING, Map.of("high", 2));
        assertEquals(CampaignTool.CHECK_BIRTHDAYS, agent.choose(EnumSet.of(CampaignTool.CHECK_BIRTHDAYS)));

        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(requests.capture(), any());
        HttpRequest request = requests.getAllValues().get(1);
        var requestJson = json.readTree(body(request));
        assertEquals("test-key", request.headers().firstValue("x-goog-api-key").orElseThrow());
        assertEquals("sample-signature", requestJson.at("/contents/1/parts/0/thoughtSignature").asText());
        assertEquals("call-1", requestJson.at("/contents/2/parts/0/functionResponse/id").asText());
        assertEquals(2, requestJson.at("/contents/2/parts/0/functionResponse/response/high").asInt());
        assertEquals("check_birthdays", requestJson.at("/toolConfig/functionCallingConfig/allowedFunctionNames/0").asText());
    }

    @Test
    void rejectsCommitWhenOnlyTheStatusToolIsAllowed() throws Exception {
        HttpClient http = mock(HttpClient.class);
        var invalidCall = answer("""
                {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"run_campaign"}}]}}]}
                """);
        when(http.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(invalidCall);
        var agent = new GeminiCampaignClient(json, "test-key", "gemini-test", http).start(YearMonth.of(2026, 2));
        assertThrows(GeminiCampaignClient.AgentFailure.class, () -> agent.choose(EnumSet.of(CampaignTool.CHECK_STATUS)));
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> unavailable(Map<String, List<String>> headers) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(503);
        when(response.headers()).thenReturn(HttpHeaders.of(headers, (name, value) -> true));
        return response;
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> answer(String content) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(content);
        return response;
    }

    private byte[] body(HttpRequest request) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var completed = new CompletableFuture<byte[]>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            public void onError(Throwable error) { completed.completeExceptionally(error); }
            public void onComplete() { completed.complete(bytes.toByteArray()); }
        });
        return completed.get(2, TimeUnit.SECONDS);
    }
}
