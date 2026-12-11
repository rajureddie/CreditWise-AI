package com.example.CreditWise_AI.chat;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatTurn;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplate;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.service.CustomerService;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agentic-live-campaign;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "creditwise.campaign.cron=-",
        "creditwise.mail.mode=gmail", "spring.mail.username=test@example.com", "spring.mail.password=0123456789abcdef"
})
class AgenticCampaignChatTests {
    @MockitoBean private GeminiCampaignClient gemini;
    @MockitoBean private JavaMailSender smtp;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private CampaignCalendar calendar;
    @Autowired private CustomerService customers;
    @Autowired private TransactionService transactions;
    @Autowired private CampaignRunService campaigns;
    @Autowired private CampaignDeliveryService delivery;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(gemini.configured()).thenReturn(true);
        when(gemini.generateWorkflowTemplate(CampaignWorkflow.EMAIL))
                .thenReturn(new EmailTemplate("Happy birthday", "Happy birthday, {{name}}!"));
        when(gemini.generateWorkflowTemplate(CampaignWorkflow.VOUCHER))
                .thenReturn(new EmailTemplate("Voucher", "{{name}}, your code is {{voucherCode}}. Expires {{expiryDate}}."));
    }

    @Test
    void approvesBothLiveAgentsOnceAndSharesHistoryWithTheRegularWorkflows() throws Exception {
        YearMonth month = YearMonth.from(calendar.today());
        createBirthdayCustomer("LIVE-AGENTIC", month);
        transactions.create(new NewTransaction("LIVE-AGENTIC", "LIVE-NOVEL-TX",
                month.minusMonths(1).atDay(1).toString(), "5000"));

        var review = review(month, "both", 2);
        assertTrue(campaigns.findRun(month).isEmpty());
        assertTrue(delivery.deliveryCounts(month).isEmpty());
        verifyNoInteractions(smtp);

        confirm(review, "[\"EMAIL\",\"VOUCHER\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("queued 1 birthday email")))
                .andExpect(jsonPath("$.reply", containsString("issued 1 voucher and queued 1 voucher email")))
                .andExpect(jsonPath("$.reply", containsString("2 queued")));
        confirm(review, "[\"EMAIL\",\"VOUCHER\"]").andExpect(status().isOk());
        assertEquals(1, campaigns.findRun(month).orElseThrow().vouchers());

        mvc.perform(post("/api/campaigns/workflows/EMAIL/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.birthdayEmailsAdded").value(0));
        mvc.perform(post("/api/campaigns/workflows/VOUCHER/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.vouchersAdded").value(0))
                .andExpect(jsonPath("$.rewardEmailsAdded").value(0));
        verifyNoInteractions(smtp);

        delivery.deliverQueuedMessages();
        verify(smtp, times(2)).send(any(SimpleMailMessage.class));
        when(gemini.replyToChat(any(), any(), eq(true))).thenReturn(new ChatTurn(null,
                new ChatLookup("get_campaign_delivery_status", json.createObjectNode().put("month", month.toString()))));
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"agenticMode":true,"messages":[{"role":"user","text":"What was delivered?"}]}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("2 accepted by email provider")));
    }

    @Test
    void holdsAnAgentIfItsRecipientsChangeAndUsesTheNewReviewOnRetry() throws Exception {
        YearMonth month = YearMonth.from(calendar.today()).minusMonths(4);
        createBirthdayCustomer("STALE-AGENTIC-ONE", month);
        var review = review(month, "email", 1);
        createBirthdayCustomer("STALE-AGENTIC-TWO", month);

        confirm(review, "[\"EMAIL\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("The recipient list changed")));
        assertTrue(campaigns.findRun(month).isEmpty());
        assertTrue(delivery.deliveryCounts(month).isEmpty());

        confirm(review(month, "email", 1), "[\"EMAIL\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("queued 2 birthday emails")));
        assertEquals(2L, delivery.deliveryCounts(month).get("QUEUED"));
        verifyNoInteractions(smtp);
        delivery.deliverQueuedMessages();
        verify(smtp, times(2)).send(any(SimpleMailMessage.class));
    }

    private void createBirthdayCustomer(String reference, YearMonth month) {
        customers.create(new NewCustomer(reference, new CustomerDetails("Campaign Test", "campaign-test@example.com",
                LocalDate.of(1990, month.getMonth(), 2), true, true)));
    }

    private Draft review(YearMonth month, String agent, int options) throws Exception {
        when(gemini.replyToChat(any(), any(), eq(true))).thenReturn(new ChatTurn(null,
                new ChatLookup("review_campaign_run", json.createObjectNode().put("month", month.toString()).put("agent", agent))));
        var res = mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"agenticMode":true,"messages":[{"role":"user","text":"Prepare a live campaign run"}]}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.action.title").value("Approve coordinated campaign"))
                .andExpect(jsonPath("$.action.options.length()").value(options)).andReturn();
        return new Draft(json.readTree(res.getResponse().getContentAsString()).at("/action/id").asText(),
                (MockHttpSession) res.getRequest().getSession(false));
    }

    private ResultActions confirm(Draft review, String agents) throws Exception {
        return mvc.perform(post("/api/chat/actions/{id}/confirm", review.id()).session(review.session())
                .contentType(MediaType.APPLICATION_JSON).content("{\"agents\":" + agents + "}"));
    }

    private record Draft(String id, MockHttpSession session) {}
}
