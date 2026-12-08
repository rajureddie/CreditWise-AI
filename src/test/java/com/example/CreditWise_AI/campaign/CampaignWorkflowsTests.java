package com.example.CreditWise_AI.campaign;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campaign-workflows;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "creditwise.mail.mode=test",
        "creditwise.gemini.api-key=", "creditwise.campaign.cron=-"
})
class CampaignWorkflowsTests {
    @Autowired private WebApplicationContext context;
    @Autowired private CampaignCalendar calendar;
    @Autowired private CustomerService customers;
    @Autowired private TransactionService transactions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void birthdayAndVoucherRunsHaveIndependentPreviewsAndRerunWithoutDuplicates() throws Exception {
        var month = YearMonth.from(calendar.today());
        addEligible("EMAIL-FIRST", month);
        mvc.perform(get("/api/campaigns/workflows/preview").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deliveryMode").value("TEST"))
                .andExpect(jsonPath("$.workflows[0].emails").value(1))
                .andExpect(jsonPath("$.workflows[1].vouchers").value(1))
                .andExpect(jsonPath("$.workflows[1].emails").value(1));

        mvc.perform(post("/api/campaigns/workflows/EMAIL/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(false))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(1))
                .andExpect(jsonPath("$.rewardEmailsAdded").value(0)).andExpect(jsonPath("$.vouchersAdded").value(0));
        mvc.perform(get("/api/campaigns/workflows/preview").param("month", month.toString()))
                .andExpect(jsonPath("$.workflows[0].lastRun.workflow").value("EMAIL"))
                .andExpect(jsonPath("$.workflows[0].emails").value(0))
                .andExpect(jsonPath("$.workflows[1].lastRun").isEmpty())
                .andExpect(jsonPath("$.workflows[1].vouchers").value(1));

        mvc.perform(post("/api/campaigns/workflows/VOUCHER/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(false))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(0))
                .andExpect(jsonPath("$.rewardEmailsAdded").value(1)).andExpect(jsonPath("$.vouchersAdded").value(1));
        mvc.perform(post("/api/campaigns/workflows/VOUCHER/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyCompleted").value(true))
                .andExpect(jsonPath("$.vouchersAdded").value(0)).andExpect(jsonPath("$.rewardEmailsAdded").value(0));

        addEligible("LATE-ELIGIBLE", month);
        mvc.perform(post("/api/campaigns/workflows/EMAIL/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(true))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(1)).andExpect(jsonPath("$.vouchersAdded").value(0));
        mvc.perform(get("/api/campaigns/workflows/runs"))
                .andExpect(jsonPath("$[?(@.campaignMonth == '%s' && @.workflow == 'EMAIL')]".formatted(month)).isArray());
        mvc.perform(get("/api/campaigns/agent/activity"))
                .andExpect(jsonPath("$[0].workflow").value("EMAIL"))
                .andExpect(jsonPath("$[0].action").value("send_birthday_emails"));
    }

    @Test
    void voucherCanRunFirstAndSkipsNotificationForAnExpiredVoucher() throws Exception {
        var month = YearMonth.from(calendar.today()).minusMonths(1);
        addEligible("VOUCHER-FIRST", month);
        mvc.perform(post("/api/campaigns/workflows/VOUCHER/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.birthdayEmailsAdded").value(0))
                .andExpect(jsonPath("$.vouchersAdded").value(1)).andExpect(jsonPath("$.rewardEmailsAdded").value(0));
        mvc.perform(post("/api/campaigns/workflows/EMAIL/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(false))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(1)).andExpect(jsonPath("$.vouchersAdded").value(0));
    }

    private void addEligible(String reference, YearMonth month) {
        customers.create(new NewCustomer(reference, new CustomerDetails("Campaign Test", "workflow@example.com",
                LocalDate.of(1990, month.getMonth(), 5), true, true)));
        transactions.create(new NewTransaction(reference, "TX-" + reference, month.minusMonths(1).atDay(1).toString(), "6000"));
    }
}
