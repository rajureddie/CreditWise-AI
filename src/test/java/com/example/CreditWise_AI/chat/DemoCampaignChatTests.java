package com.example.CreditWise_AI.chat;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:coordinated-campaign;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "creditwise.campaign.cron=-",
        "creditwise.mail.mode=gmail", "spring.mail.username=demo@example.com", "spring.mail.password=0123456789abcdef"
})
class DemoCampaignChatTests {
    @MockitoBean private GeminiCampaignClient gemini;
    @MockitoBean private JavaMailSender smtp;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private CampaignCalendar calendar;
    @Autowired private CustomerService customers;
    @Autowired private TransactionService transactions;
    @Autowired private CampaignRunService campaigns;
    @Autowired private CampaignDeliveryService delivery;

    @Test
    void coordinatesBothAgentsAndRetriesOnlyTheFailedOneWithoutUsingSmtp() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        YearMonth month = YearMonth.from(calendar.today());
        customers.create(new NewCustomer("DEMO-COORDINATOR", new CustomerDetails("Demo Customer", "synthetic@example.com",
                LocalDate.of(1990, month.getMonth(), 2), true, true)));
        transactions.create(new NewTransaction("DEMO-COORDINATOR", "DEMO-COORDINATOR-TX",
                month.minusMonths(1).atDay(1).toString(), "6000"));
        when(gemini.configured()).thenReturn(true);
        when(gemini.generateWorkflowTemplate(CampaignWorkflow.EMAIL)).thenThrow(new IllegalStateException("Test failure"))
                .thenReturn(new EmailTemplate("Happy birthday", "Happy birthday, {{name}}!"));
        when(gemini.generateWorkflowTemplate(CampaignWorkflow.VOUCHER))
                .thenReturn(new EmailTemplate("Voucher", "{{name}}, your code is {{voucherCode}}. Expires {{expiryDate}}."));

        var review = review(mvc, "both", 2);
        assertTrue(campaigns.findRun(month).isEmpty());
        confirm(mvc, review, "[]").andExpect(status().isBadRequest());
        confirm(mvc, review, "[\"EMAIL\",\"VOUCHER\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("Birthday Email Agent needs attention")))
                .andExpect(jsonPath("$.reply", containsString("Voucher Agent issued 1 demo voucher and simulated 1 voucher email")));
        confirm(mvc, review, "[\"EMAIL\",\"VOUCHER\"]").andExpect(status().isOk());
        assertEquals(1, campaigns.workflowHistory().size());
        assertEquals(CampaignWorkflow.VOUCHER, campaigns.workflowHistory().get(0).workflow());

        var retry = review(mvc, "email", 1);
        confirm(mvc, retry, "[\"VOUCHER\"]").andExpect(status().isBadRequest());
        confirm(mvc, retry, "[\"EMAIL\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("Birthday Email Agent simulated 1 birthday email")));
        assertEquals(2, campaigns.workflowHistory().size());
        var inbox = delivery.inbox(0);
        assertEquals("GMAIL", inbox.deliveryMode());
        assertEquals(2, inbox.rows().size());
        assertTrue(inbox.rows().stream().allMatch(row -> row.deliveryStatus().equals("SIMULATED")));
        delivery.deliverQueuedMessages();
        verifyNoInteractions(smtp);
    }

    private Draft review(MockMvc mvc, String agent, int expectedOptions) throws Exception {
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup("review_demo_campaign",
                json.createObjectNode().put("month", "this").put("agent", agent))));
        var result = mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messages\":[{\"role\":\"user\",\"text\":\"Review this month's demo campaign\"}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.action.options.length()").value(expectedOptions)).andReturn();
        return new Draft(json.readTree(result.getResponse().getContentAsString()).at("/action/id").asText(),
                (MockHttpSession) result.getRequest().getSession(false));
    }

    private ResultActions confirm(MockMvc mvc, Draft review, String agents) throws Exception {
        return mvc.perform(post("/api/chat/actions/{id}/confirm", review.id()).session(review.session())
                .contentType(MediaType.APPLICATION_JSON).content("{\"agents\":" + agents + "}"));
    }

    private record Draft(String id, MockHttpSession session) {}
}
