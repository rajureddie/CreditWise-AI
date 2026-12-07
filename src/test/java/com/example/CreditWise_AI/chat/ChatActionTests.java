package com.example.CreditWise_AI.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatTurn;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplate;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplates;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.customer.service.CustomerService;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-actions;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "creditwise.mail.mode=test",
        "creditwise.campaign.cron=-"
})
class ChatActionTests {
    @MockitoBean private GeminiCampaignClient gemini;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private CustomerRepository customerRecords;
    @Autowired private CustomerService customers;
    @Autowired private TransactionRepository transactionRecords;
    @Autowired private TransactionService transactions;
    @Autowired private CampaignCalendar calendar;
    @Autowired private CampaignRunService campaigns;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(gemini.configured()).thenReturn(true);
    }

    @Test
    void reviewsCustomerWithoutWritingAndConfirmsOnlyForTheSameBrowser() throws Exception {
        var review = review("review_customer_add", """
                {"customerReference":"chat-customer","name":"Chat Customer","email":"chat@example.com",
                 "dateOfBirth":"1990-02-12"}
                """);
        assertFalse(customerRecords.existsByCustomerReference("CHAT-CUSTOMER"));
        mvc.perform(confirm(review.id())).andExpect(status().isNotFound());
        mvc.perform(confirm(review.id()).session(review.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Added customer Chat Customer (CHAT-CUSTOMER)."));
        mvc.perform(confirm(review.id()).session(review.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Added customer Chat Customer (CHAT-CUSTOMER)."));
        assertFalse(customerRecords.findByCustomerReference("CHAT-CUSTOMER").orElseThrow().isBirthdayEmails());
    }

    @Test
    void addsTransactionsAndProtectsCanceledAndStaleEdits() throws Exception {
        addCustomer("CHAT-TX-CUSTOMER", LocalDate.of(1990, 1, 3), false);
        var creation = review("review_transaction_add", """
                {"transactionReference":"CHAT-TX","customerReference":"CHAT-TX-CUSTOMER",
                 "transactionDate":"2026-02-01","amount":"1000"}
                """);
        assertFalse(transactionRecords.existsByTransactionReference("CHAT-TX"));
        mvc.perform(confirm(creation.id()).session(creation.session())).andExpect(status().isOk());

        var canceled = review("review_transaction_update", """
                {"transactionReference":"CHAT-TX","amount":"2000"}
                """);
        mvc.perform(delete("/api/chat/actions/{id}", canceled.id()).session(canceled.session())).andExpect(status().isNoContent());
        mvc.perform(confirm(canceled.id()).session(canceled.session())).andExpect(status().isGone());
        assertEquals("1000.00", amount("CHAT-TX"));

        var stale = review("review_transaction_update", """
                {"transactionReference":"CHAT-TX","amount":"3000"}
                """);
        var edit = review("review_transaction_update", """
                {"transactionReference":"CHAT-TX","amount":"2500"}
                """);
        mvc.perform(confirm(edit.id()).session(edit.session())).andExpect(status().isOk());
        mvc.perform(confirm(stale.id()).session(stale.session())).andExpect(status().isConflict());
        assertEquals("2500.00", amount("CHAT-TX"));
    }

    @Test
    void reviewsCampaignImpactAndReportsTheActualRunAfterConfirmation() throws Exception {
        YearMonth month = YearMonth.from(calendar.today());
        addCustomer("CHAT-CAMPAIGN", LocalDate.of(1990, month.getMonth(), 2), true);
        transactions.create(new NewTransaction("CHAT-CAMPAIGN", "CHAT-CAMPAIGN-TX",
                month.minusMonths(1).atDay(1).toString(), "6000"));
        when(gemini.generateEmailTemplates()).thenReturn(new EmailTemplates(
                new EmailTemplate("Birthday", "Happy birthday, {{name}}!"),
                new EmailTemplate("Reward", "{{name}}, your demo voucher is {{voucherCode}} until {{expiryDate}}.")));

        var draft = review("review_campaign_run", "{\"month\":\"this\"}");
        assertEquals("Run campaign", draft.title());
        assertEquals("1", draft.fields().at("/3/value").asText());
        assertEquals("1", draft.fields().at("/5/value").asText());
        assertFalse(campaigns.findRun(month).isPresent());
        mvc.perform(confirm(draft.id()).session(draft.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Campaign completed for %s. Queued 1 birthday and 0 reward emails. Issued 1 demo voucher."
                        .formatted(month)));

        var rerun = review("review_campaign_run", "{\"month\":\"this\"}");
        assertEquals("Rerun campaign", rerun.title());
        assertEquals("0", rerun.fields().at("/3/value").asText());
        assertEquals("0", rerun.fields().at("/5/value").asText());
    }

    private Review review(String tool, String arguments) throws Exception {
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup(tool, json.readTree(arguments))));
        var response = mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"user","text":"Prepare the requested change."}]}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.action.id").isString()).andReturn();
        var card = json.readTree(response.getResponse().getContentAsString()).path("action");
        return new Review(card.path("id").asText(), card.path("title").asText(), card.path("fields"),
                (MockHttpSession) response.getRequest().getSession(false));
    }

    private MockHttpServletRequestBuilder confirm(String id) {
        return post("/api/chat/actions/{id}/confirm", id).contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    private void addCustomer(String reference, LocalDate date, boolean birthdayEmails) {
        customers.create(new NewCustomer(reference, new CustomerDetails("Chat Test", "chat@example.com", date,
                birthdayEmails, false)));
    }

    private String amount(String reference) {
        return transactionRecords.findByTransactionReference(reference).orElseThrow().getAmount().toPlainString();
    }

    private record Review(String id, String title, tools.jackson.databind.JsonNode fields, MockHttpSession session) {}
}
