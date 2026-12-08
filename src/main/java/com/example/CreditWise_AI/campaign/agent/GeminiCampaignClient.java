package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Component
public class GeminiCampaignClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(GeminiCampaignClient.class);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final int UNAVAILABLE = 503;
    private static final int MAX_UNAVAILABLE_RETRIES = 2;
    private static final Duration MAX_INLINE_RETRY_DELAY = Duration.ofSeconds(2);
    private final ObjectMapper json;
    private final HttpClient http;
    private final String apiKey;
    private final String model;
    private final String chatFallbackModel;

    @Autowired
    GeminiCampaignClient(ObjectMapper json, @Value("${creditwise.gemini.api-key}") String apiKey,
                         @Value("${creditwise.gemini.model}") String model,
                         @Value("${creditwise.gemini.chat-fallback-model:}") String chatFallbackModel) {
        this(json, apiKey, model, chatFallbackModel, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
    }

    GeminiCampaignClient(ObjectMapper json, String apiKey, String model, HttpClient http) {
        this(json, apiKey, model, "", http);
    }

    GeminiCampaignClient(ObjectMapper json, String apiKey, String model, String chatFallbackModel, HttpClient http) {
        this.json = json;
        this.http = http;
        this.apiKey = apiKey.strip();
        this.model = validateModel(model.strip(), "GEMINI_MODEL");
        String backup = chatFallbackModel.strip();
        this.chatFallbackModel = backup.isEmpty() || this.model.equals(backup) ? "" : validateModel(backup, "GEMINI_CHAT_FALLBACK_MODEL");
    }

    private static String validateModel(String model, String variable) {
        if (!model.matches("gemini-[a-z0-9][a-z0-9.-]{0,95}")) {
            throw new IllegalArgumentException(variable + " must contain a Gemini model ID.");
        }
        return model;
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    String model() {
        return model;
    }

    public ChatTurn replyToChat(List<ChatMessage> messages, LocalDate today) {
        var contents = messages.stream().map(message -> Map.of(
                "role", "assistant".equals(message.role()) ? "model" : "user",
                "parts", List.of(Map.of("text", message.text())))).toList();
        var request = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", """
                        You are a chat assistant in CreditWise AI. Answer general questions in readable plain text.
                        For questions about actual CreditWise records, select one read-only lookup tool.
                        For requests to run or rerun a campaign, add a customer, or add or edit a transaction,
                        request the appropriate review tool. The app displays the exact action and a confirmation button.
                        Every tool call in this chat is read-only. Never say an action was completed based on a tool call.
                        Ask for missing or ambiguous details. Do not invent identifiers, amounts, dates, or contact details.
                        Enable an email preference only if the user explicitly requests it.
                        Today's business date is %s. Translate relative months to this, next, or previous.
                        For named months use YYYY-MM or the lowercase English month name for a recurring birthday lookup.
                        For birthdays use the current month if the user did not specify a month or context.
                        For spending and campaign summaries the month is the campaign month, which uses prior-month spending.
                        """.formatted(today)))),
                "contents", contents,
                "tools", List.of(Map.of("functionDeclarations", chatTools())),
                "generationConfig", Map.of("maxOutputTokens", 1536));
        var parts = sendChat(request).path("candidates").path(0).path("content").path("parts");
        ChatLookup lookup = null;
        var reply = new StringBuilder();
        for (JsonNode part : parts) {
            if (part.has("functionCall")) {
                if (lookup != null) {
                    throw new AgentFailure("Ask for one CreditWise lookup at a time.");
                }
                JsonNode function = part.path("functionCall");
                lookup = new ChatLookup(function.path("name").asText(), function.path("args"));
            }
            if (part.has("text") && !part.path("thought").asBoolean(false)) {
                reply.append(part.path("text").asText());
            }
        }
        if (lookup != null) {
            return new ChatTurn(null, lookup);
        }
        if (reply.toString().isBlank()) {
            throw new AgentFailure("Gemini returned no chat reply. Try rephrasing your message.");
        }
        return new ChatTurn(reply.toString().strip(), null);
    }

    private JsonNode sendChat(Map<String, ?> request) {
        try {
            return send(request);
        } catch (GeminiUnavailable unavailable) {
            if (chatFallbackModel.isEmpty()) throw unavailable;
            LOGGER.info("Gemini Chat model {} is unavailable. Trying {}.", model, chatFallbackModel);
            return send(request, chatFallbackModel, 0);
        }
    }

    private List<Map<String, Object>> chatTools() {
        var month = Map.of("type", "string", "description", "this, next, previous, or YYYY-MM.");
        var birthdayMonth = Map.of("type", "string", "description", "this, next, previous, YYYY-MM, or an English month name.");
        var text = Map.of("type", "string");
        var date = Map.of("type", "string", "description", "Use the supplied date in YYYY-MM-DD format.");
        var reference = Map.of("type", "string", "description", "The exact reference supplied by the user.");
        var emailPreference = Map.of("type", "boolean", "description", "True only when the user explicitly opts in.");
        var transactionFields = Map.of("customerReference", reference, "transactionReference", reference,
                "transactionDate", date, "amount", Map.of("type", "string", "description",
                        "INR as a plain decimal with at most 2 decimal places. Use a negative value for a refund."));
        return List.of(
                Map.of("name", "list_customer_birthdays",
                        "description", "Find actual CreditWise customers whose birthday falls in a month or who qualify for its birthday email.",
                        "parameters", Map.of("type", "object", "required", List.of("month"), "properties", Map.of(
                                "month", birthdayMonth,
                                "eligibleOnly", Map.of("type", "boolean", "description", "True only when the user asks for birthday email recipients."),
                                "page", Map.of("type", "integer", "description", "One-based page, default 1. Use the next page if requested.")))),
                Map.of("name", "get_campaign_summary",
                        "description", "Show the birthday, spending tier, and voucher counts for a CreditWise campaign month.",
                        "parameters", Map.of("type", "object", "required", List.of("month"), "properties", Map.of("month", month))),
                Map.of("name", "get_customer_spending",
                        "description", "Check an existing customer's spending and reward eligibility for a CreditWise campaign month.",
                        "parameters", Map.of("type", "object", "required", List.of("month", "customer"), "properties", Map.of(
                                "month", month, "customer", Map.of("type", "string", "description", "Customer reference or name given by the user.")))),
                reviewTool("review_campaign_run", "Review the effect of running or rerunning a selected campaign month.",
                        List.of("month"), Map.of("month", month)),
                reviewTool("review_customer_add", "Prepare a single new customer for confirmation.",
                        List.of("customerReference", "name", "email", "dateOfBirth"), Map.of(
                                "customerReference", reference, "name", text, "email", text, "dateOfBirth", date,
                                "birthdayEmails", emailPreference, "rewardsEmails", emailPreference)),
                reviewTool("review_transaction_add", "Prepare a new transaction for confirmation.",
                        List.of("customerReference", "transactionReference", "transactionDate", "amount"), transactionFields),
                reviewTool("review_transaction_update", "Review a change to an existing transaction by its reference. Include only changed fields.",
                        List.of("transactionReference"), transactionFields));
    }

    private Map<String, Object> reviewTool(String name, String description, List<String> required, Map<String, ?> fields) {
        return Map.of("name", name, "description", description, "parameters",
                Map.of("type", "object", "required", required, "properties", fields));
    }

    public EmailTemplates generateEmailTemplates() {
        String prompt = """
                Write reusable, plain-text email templates for CreditWise AI.
                Return only a JSON object with "birthday" and "reward" objects, each containing "subject" and "body".
                Birthday body must include the exact placeholder {{name}}.
                Reward body must include the exact placeholders {{name}}, {{voucherCode}}, and {{expiryDate}}.
                The reward is only a ₹500 demo voucher. Do not invent offers, links, financial advice, or other facts.
                Keep subjects at most 160 characters and each body at most 2000 characters.
                Do not include markdown or any customer-specific information.
                """;
        JsonNode templates = generateTemplateJson(prompt);
        return new EmailTemplates(
                parseTemplate(templates.path("birthday"), Set.of("name"), "birthday"),
                parseTemplate(templates.path("reward"), Set.of("name", "voucherCode", "expiryDate"), "reward"));
    }

    public EmailTemplate generateWorkflowTemplate(CampaignWorkflow workflow) {
        boolean birthday = workflow == CampaignWorkflow.EMAIL;
        String instruction = birthday ? "Write a birthday greeting. The body must contain {{name}}."
                : "Write a notification for a ₹500 demo voucher. The body must contain {{name}}, {{voucherCode}}, and {{expiryDate}}.";
        String prompt = instruction + "\n" + """
                Return a JSON object with subject and body. Use a plain-text subject of up to 160 characters
                and body of up to 2000 characters. Use only the specified placeholders. Do not invent offers,
                links, financial advice, or customer-specific information.
                """;
        return parseTemplate(generateTemplateJson(prompt), birthday ? Set.of("name") : Set.of("name", "voucherCode", "expiryDate"),
                birthday ? "birthday" : "reward");
    }

    private JsonNode generateTemplateJson(String prompt) {
        var request = Map.of(
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of("responseMimeType", "application/json"));
        JsonNode response = send(request);
        String generated = "";
        for (JsonNode part : response.path("candidates").path(0).path("content").path("parts")) {
            if (part.has("text")) {
                generated = part.path("text").asText();
                break;
            }
        }
        if (generated.isBlank()) {
            throw new AgentFailure("Gemini returned no email templates.");
        }
        try {
            return json.readTree(generated);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new AgentFailure("Gemini returned invalid email template JSON.");
        }
    }

    private EmailTemplate parseTemplate(JsonNode template, Set<String> required, String kind) {
        String subject = template.path("subject").asText("").strip();
        String body = template.path("body").asText("").strip();
        if (subject.isBlank() || subject.length() > 160 || subject.contains("\r") || subject.contains("\n")
                || body.isBlank() || body.length() > 2000) {
            throw new AgentFailure("Gemini returned an invalid " + kind + " email template.");
        }
        for (String token : required) {
            if (!body.contains("{{" + token + "}}")) {
                throw new AgentFailure("Gemini omitted a required placeholder from the " + kind + " email.");
            }
        }
        Matcher matcher = PLACEHOLDER.matcher(subject + "\n" + body);
        while (matcher.find()) {
            if (!required.contains(matcher.group(1))) {
                throw new AgentFailure("Gemini returned an unsupported placeholder in the " + kind + " email.");
            }
        }
        String withoutPlaceholders = PLACEHOLDER.matcher(subject + body).replaceAll("");
        if (withoutPlaceholders.contains("{{") || withoutPlaceholders.contains("}}")) {
            throw new AgentFailure("Gemini returned a malformed placeholder in the " + kind + " email.");
        }
        return new EmailTemplate(subject, body);
    }

    Conversation start(YearMonth month) {
        return start(month, CampaignWorkflow.COMBINED);
    }

    Conversation start(YearMonth month, CampaignWorkflow workflow) {
        return new Conversation(month, workflow);
    }

    class Conversation {
        private final ArrayNode contents = json.createArrayNode();
        private final Set<CampaignTool> tools;
        private String callId;

        Conversation(YearMonth month, CampaignWorkflow workflow) {
            tools = switch (workflow) {
                case EMAIL -> EnumSet.of(CampaignTool.CHECK_STATUS, CampaignTool.CHECK_BIRTHDAYS, CampaignTool.SEND_BIRTHDAY_EMAILS);
                case VOUCHER -> EnumSet.of(CampaignTool.CHECK_STATUS, CampaignTool.CHECK_SPENDING, CampaignTool.SEND_VOUCHERS);
                case COMBINED -> EnumSet.of(CampaignTool.CHECK_STATUS, CampaignTool.CHECK_BIRTHDAYS, CampaignTool.CHECK_SPENDING, CampaignTool.RUN_CAMPAIGN);
            };
            String steps = switch (workflow) {
                case EMAIL -> "You are the birthday email agent. Check campaign status, check birthdays, then request sending birthday emails.";
                case VOUCHER -> "You are the voucher agent. Check campaign status, check prior-month spending, then request sending vouchers.";
                case COMBINED -> "Check the campaign first. Choose the order of the birthday and spending checks, then request the campaign run.";
            };
            contents.addObject().put("role", "user").putArray("parts").addObject().put("text",
                    "Coordinate the authorized CreditWise campaign for " + month + ". " + steps + " "
                    + "Request one available tool per turn with no arguments. A transient check failure can be retried once. "
                    + "Complete the authorized workflow even if a prior run exists. "
                    + "The Java service applies the campaign rules and prevents duplicates.");
        }

        CampaignTool choose(Set<CampaignTool> allowed) {
            var names = allowed.stream().map(tool -> tool.apiName).toList();
            var declarations = tools.stream()
                    .map(tool -> Map.of("name", tool.apiName, "description", tool.description)).toList();
            var request = Map.of("contents", contents, "tools", List.of(Map.of("functionDeclarations", declarations)),
                    "toolConfig", Map.of("functionCallingConfig", Map.of("mode", "ANY", "allowedFunctionNames", names)));
            JsonNode content = send(request).path("candidates").path(0).path("content");
            JsonNode call = null;
            for (JsonNode part : content.path("parts")) {
                if (part.has("functionCall")) {
                    if (call != null) {
                        throw new AgentFailure("Gemini requested multiple tools in one turn.");
                    }
                    call = part.path("functionCall");
                }
            }
            if (call == null) {
                throw new AgentFailure("Gemini returned no tool call.");
            }
            JsonNode args = call.path("args");
            if (!args.isMissingNode() && (!args.isObject() || args.size() != 0)) {
                throw new AgentFailure("Gemini supplied arguments to a tool that takes none.");
            }
            String name = call.path("name").asText();
            CampaignTool tool = allowed.stream().filter(candidate -> candidate.apiName.equals(name)).findFirst()
                    .orElseThrow(() -> new AgentFailure("Gemini requested an unavailable tool."));
            contents.add(content);
            callId = call.path("id").asText("");
            return tool;
        }

        void respond(CampaignTool tool, Map<String, ?> result) {
            var response = contents.addObject().put("role", "user").putArray("parts")
                    .addObject().putObject("functionResponse");
            response.put("name", tool.apiName);
            if (!callId.isEmpty()) {
                response.put("id", callId);
            }
            response.set("response", json.valueToTree(result));
        }
    }

    private JsonNode send(Map<String, ?> body) {
        return send(body, model, MAX_UNAVAILABLE_RETRIES);
    }

    private JsonNode send(Map<String, ?> body, String selectedModel, int maxRetries) {
        try {
            var request = HttpRequest.newBuilder(
                            URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + selectedModel + ":generateContent"))
                    .timeout(Duration.ofSeconds(18))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            var response = sendWithRetry(request, maxRetries);
            if (response.statusCode() != 200) {
                throw new AgentFailure("Gemini returned HTTP " + response.statusCode() + ".");
            }
            return json.readTree(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AgentFailure("The Gemini request was interrupted.");
        } catch (IOException | tools.jackson.core.JacksonException exception) {
            throw new AgentFailure("The Gemini response could not be retrieved or read.");
        }
    }

    private HttpResponse<String> sendWithRetry(HttpRequest request, int maxRetries) throws IOException, InterruptedException {
        long backoffMillis = 500;
        for (int attempt = 0; ; attempt++) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != UNAVAILABLE) {
                return response;
            }
            if (attempt == maxRetries) {
                throw new GeminiUnavailable();
            }
            Duration delay = Duration.ofMillis(backoffMillis + ThreadLocalRandom.current().nextLong(150));
            Duration providerDelay = retryAfter(response.headers().firstValue("Retry-After").orElse(""));
            if (providerDelay.compareTo(MAX_INLINE_RETRY_DELAY) > 0) {
                throw new GeminiUnavailable();
            }
            Thread.sleep(Math.max(delay.toMillis(), providerDelay.toMillis()));
            backoffMillis *= 2;
        }
    }

    private Duration retryAfter(String value) {
        if (value.isBlank()) return Duration.ZERO;
        try {
            return Duration.ofSeconds(Math.max(0, Long.parseLong(value)));
        } catch (NumberFormatException ignored) {
            try {
                return Duration.between(Instant.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            } catch (DateTimeParseException invalidDate) {
                return Duration.ZERO;
            }
        }
    }

    public static class AgentFailure extends RuntimeException {
        AgentFailure(String message) {
            super(message);
        }
    }

    public static final class GeminiUnavailable extends AgentFailure {
        GeminiUnavailable() {
            super("Gemini is temporarily unavailable. Please try again in a moment.");
        }
    }

    public record ChatMessage(String role, String text) {}
    public record ChatLookup(String name, JsonNode args) {}
    public record ChatTurn(String text, ChatLookup lookup) {}

    public record EmailTemplates(EmailTemplate birthday, EmailTemplate reward) {}

    public record EmailTemplate(String subject, String body) {
        public String renderSubject(Map<String, String> values) {
            return render(subject, values);
        }

        public String renderBody(Map<String, String> values) {
            return render(body, values);
        }

        private String render(String template, Map<String, String> values) {
            String result = template;
            for (var entry : values.entrySet()) {
                result = result.replace("{{" + entry.getKey() + "}}", entry.getValue());
            }
            return result;
        }
    }
}
