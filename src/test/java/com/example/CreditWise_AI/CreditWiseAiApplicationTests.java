package com.example.CreditWise_AI;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:creditwise-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "creditwise.mail.mode=test",
        "creditwise.gemini.api-key="
})
class CreditWiseAiApplicationTests {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CampaignCalendar calendar;

    @Autowired
    private CampaignDeliveryService delivery;

    private MockMvc mvc;

    @Test
    void rejectsInvalidChatHistoryAndReportsMissingGeminiKey() throws Exception {
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"assistant","text":"Wrong starting role."}]}
                """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"user","text":"What is a REST API?"}]}
                """)).andExpect(status().isServiceUnavailable());
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void canAddSearchAndEditCustomer() throws Exception {
        String input = """
                {"customerReference":"cw-test-1","details":{"name":"Mina Patel",
                "email":"mina@example.com","dateOfBirth":"1991-02-10"}}
                """;
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerReference").value("CW-TEST-1"))
                .andExpect(jsonPath("$.dateOfBirth").value("1991-02-10"))
                .andExpect(jsonPath("$.birthdayEmails").value(false));
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isConflict());

        var result = mvc.perform(get("/api/customers").param("q", "mina@example"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        Number customerId = JsonPath.read(result.getResponse().getContentAsString(), "$.customers[0].id");
        mvc.perform(put("/api/customers/{id}", customerId).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Mina Patel","email":"mina.updated@example.com","dateOfBirth":"1991-02-10",
                "birthdayEmails":true,"rewardsEmails":true}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rewardsEmails").value(true));
        mvc.perform(get("/api/customers").param("q", "mina.updated"))
                .andExpect(jsonPath("$.customers[0].customerReference").value("CW-TEST-1"));
    }

    @Test
    void previewsAndImportsOnlyValidNewRows() throws Exception {
        var file = csv("\uFEFF" + """
                customer_reference,name,email,date_of_birth,birthday_emails,rewards_emails
                import-1,"Parker, Jamie",jamie@example.com,1988-02-23,true,false
                IMPORT-1,Repeat,duplicate@example.com,1988-02-23,false,true
                IMPORT-2,Invalid,invalid,2024-02-30,,
                IMPORT-3,Drew,drew@example.com,1990-01-01,,
                """);
        mvc.perform(multipart("/api/customers/imports/preview").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(2))
                .andExpect(jsonPath("$.invalid").value(1))
                .andExpect(jsonPath("$.duplicates").value(1))
                .andExpect(jsonPath("$.rows[0].row").value(2))
                .andExpect(jsonPath("$.rows[0].name").value("Parker, Jamie"));
        mvc.perform(get("/api/customers").param("q", "IMPORT-"))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(multipart("/api/customers/imports/confirm").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(2));
        mvc.perform(multipart("/api/customers/imports/confirm").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.duplicates").value(3));
        mvc.perform(get("/api/customers").param("q", "import-3"))
                .andExpect(jsonPath("$.customers[0].birthdayEmails").value(false));
    }

    @Test
    void rejectsMalformedFileBeforeWritingRows() throws Exception {
        var file = csv("""
                customer_reference,name,email,date_of_birth
                BROKEN-1,Uma,uma@example.com,1995-02-01
                BROKEN-2,"Unclosed,invalid,2001-01-01
                """);
        mvc.perform(multipart("/api/customers/imports/confirm").file(file)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/customers").param("q", "BROKEN-"))
                .andExpect(jsonPath("$.total").value(0));
    }

    private MockMultipartFile csv(String content) {
        return new MockMultipartFile("file", "customers.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void importsTransactionsAndPreviewsJanuaryUsingDecemberNetSpending() throws Exception {
        for (int i = 1; i <= 4; i++) {
            String customer = """
                    {"customerReference":"CAMPAIGN-%d","details":{"name":"Campaign %d",
                    "email":"campaign%d@example.com","dateOfBirth":"1991-01-10","birthdayEmails":%s}}
                    """.formatted(i, i, i, i == 4);
            mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(customer))
                    .andExpect(status().isCreated());
        }
        var file = csv("""
                transaction_reference,customer_reference,transaction_date,amount
                T-CAMPAIGN-1,CAMPAIGN-1,2025-12-01,999.99
                T-CAMPAIGN-2,CAMPAIGN-2,2025-12-31,1000
                T-CAMPAIGN-3,CAMPAIGN-3,2025-12-31,4999.99
                T-CAMPAIGN-4,CAMPAIGN-4,2025-12-01,5100.00
                T-CAMPAIGN-5,CAMPAIGN-4,2025-12-02,-100.00
                T-CAMPAIGN-6,CAMPAIGN-1,2026-01-01,6000
                T-CAMPAIGN-7,UNKNOWN,2025-12-01,1.00
                T-CAMPAIGN-8,CAMPAIGN-1,2025-12-01,1.001
                t-campaign-1,CAMPAIGN-1,2025-12-01,1000
                """);
        mvc.perform(multipart("/api/transactions/imports/preview").file(file))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(6))
                .andExpect(jsonPath("$.invalid").value(2)).andExpect(jsonPath("$.duplicates").value(1));
        mvc.perform(get("/api/transactions").param("q", "CAMPAIGN-"))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(multipart("/api/transactions/imports/confirm").file(file))
                .andExpect(status().isOk()).andExpect(jsonPath("$.added").value(6));
        mvc.perform(multipart("/api/transactions/imports/confirm").file(file))
                .andExpect(status().isOk()).andExpect(jsonPath("$.added").value(0));
        mvc.perform(get("/api/transactions").param("q", "T-CAMPAIGN-5"))
                .andExpect(jsonPath("$.transactions[0].amount").value(-100.00));
        mvc.perform(get("/api/campaigns/preview").param("month", "2026-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spendingMonth").value("2025-12"))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'CAMPAIGN-1')].tier").value(contains("LOW")))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'CAMPAIGN-2')].tier").value(contains("MID")))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'CAMPAIGN-3')].tier").value(contains("MID")))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'CAMPAIGN-4')].tier").value(contains("HIGH")))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'CAMPAIGN-4')].birthdayEmailEligible").value(contains(true)))
                .andExpect(jsonPath("$.rewardCandidates").value(1));
    }

    @Test
    void addsOneTransactionForAnExistingCustomerAndSharesImportUniqueness() throws Exception {
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content("""
                {"customerReference":"MANUAL-CUSTOMER","details":{"name":"Manual Test Customer",
                "email":"manual@example.com","dateOfBirth":"1991-02-10"}}
                """)).andExpect(status().isCreated());

        String transaction = """
                {"transactionReference":"manual-tx","customerReference":"manual-customer",
                "transactionDate":"2020-07-10","amount":"5000.00"}
                """;
        mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON).content(transaction))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transactionReference").value("MANUAL-TX"))
                .andExpect(jsonPath("$.customerReference").value("MANUAL-CUSTOMER"))
                .andExpect(jsonPath("$.customerName").value("Manual Test Customer"));
        mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON).content(transaction))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON)
                        .content(transaction.replace("manual-customer", "missing")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON)
                        .content(transaction.replace("5000.00", "12.345")))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/transactions/imports/confirm").file(csv("""
                transaction_reference,customer_reference,transaction_date,amount
                MANUAL-TX,MANUAL-CUSTOMER,2020-07-10,5000.00
                """)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.duplicates").value(1))
                .andExpect(jsonPath("$.added").value(0));
        mvc.perform(get("/api/campaigns/preview").param("month", "2020-08"))
                .andExpect(jsonPath("$.customers[?(@.customerReference == 'MANUAL-CUSTOMER')].tier").value(contains("HIGH")));
    }

    @Test
    void runsOnceAndDeliversMessagesAndVoucherToLocalViews() throws Exception {
        var month = YearMonth.from(calendar.today());
        String customer = """
                {"customerReference":"RUN-QA","details":{"name":"Campaign Run Test",
                "email":"run@example.com","dateOfBirth":"1990-%02d-01","birthdayEmails":true,"rewardsEmails":true}}
                """.formatted(month.getMonthValue());
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(customer))
                .andExpect(status().isCreated());
        var file = csv("""
                transaction_reference,customer_reference,transaction_date,amount
                RUN-TX,RUN-QA,%s,5000.00
                """.formatted(month.minusMonths(1).atDay(1)));
        mvc.perform(multipart("/api/transactions/imports/confirm").file(file)).andExpect(status().isOk());

        mvc.perform(post("/api/campaigns/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyCompleted").value(false))
                .andExpect(jsonPath("$.run.vouchers").value(1)).andExpect(jsonPath("$.run.rewardEmails").value(1));
        mvc.perform(post("/api/campaigns/runs").param("month", month.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyCompleted").value(true));
        mvc.perform(get("/api/campaigns/agent/configuration"))
                .andExpect(jsonPath("$.geminiEnabled").value(false));
        mvc.perform(get("/api/campaigns/agent/activity"))
                .andExpect(jsonPath("$[0].outcome").value("SKIPPED"))
                .andExpect(jsonPath("$[0].action").value("run_campaign"))
                .andExpect(jsonPath("$[1].action").value("check_spending"))
                .andExpect(jsonPath("$[3].action").value("check_campaign_status"))
                .andExpect(jsonPath("$[3].mode").value("JAVA"));
        delivery.deliverQueuedMessages();
        mvc.perform(get("/api/campaigns/inbox"))
                .andExpect(jsonPath("$.rows[?(@.recipient == 'run@example.com')].kind")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("BIRTHDAY", "REWARD")))
                .andExpect(jsonPath("$.rows[0].deliveredAt").isNotEmpty());
        var vouchers = mvc.perform(get("/api/campaigns/vouchers"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].expiresOn").value(month.plusMonths(1).atDay(1).toString()))
                .andReturn();
        Number id = JsonPath.read(vouchers.getResponse().getContentAsString(), "$.rows[0].id");
        mvc.perform(post("/api/campaigns/vouchers/{id}/redeem", id)).andExpect(status().isNoContent());
        mvc.perform(post("/api/campaigns/vouchers/{id}/redeem", id)).andExpect(status().isConflict());
        mvc.perform(get("/api/campaigns/vouchers"))
                .andExpect(jsonPath("$.rows[0].status").value("REDEEMED"));
        mvc.perform(post("/api/campaigns/runs").param("month", month.plusMonths(1).toString()))
                .andExpect(status().isBadRequest());

        String newCustomer = """
                {"customerReference":"RUN-NEW","details":{"name":"Late Customer","email":"late@example.com",
                "dateOfBirth":"1992-%02d-05","birthdayEmails":true,"rewardsEmails":true}}
                """.formatted(month.getMonthValue());
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(newCustomer))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/campaigns/runs").param("month", month.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rerun").value(true))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(1))
                .andExpect(jsonPath("$.vouchersAdded").value(0));

        String lateSpending = """
                {"customerReference":"RUN-NEW","transactionReference":"RUN-LATE",
                "transactionDate":"%s","amount":"6700.00"}
                """.formatted(month.minusMonths(1).atDay(5));
        mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON).content(lateSpending))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/campaigns/runs").param("month", month.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rerun").value(true))
                .andExpect(jsonPath("$.birthdayEmailsAdded").value(0))
                .andExpect(jsonPath("$.vouchersAdded").value(1))
                .andExpect(jsonPath("$.rewardEmailsAdded").value(1))
                .andExpect(jsonPath("$.run.vouchers").value(2))
                .andExpect(jsonPath("$.run.rewardEmails").value(2));
        mvc.perform(post("/api/campaigns/runs").param("month", month.toString()))
                .andExpect(jsonPath("$.alreadyCompleted").value(true))
                .andExpect(jsonPath("$.vouchersAdded").value(0));
        mvc.perform(get("/api/campaigns/vouchers"))
                .andExpect(jsonPath("$.rows[?(@.customerReference == 'RUN-QA')].status").value(contains("REDEEMED")))
                .andExpect(jsonPath("$.rows[?(@.customerReference == 'RUN-NEW')].status").value(contains("ACTIVE")));
    }
}
