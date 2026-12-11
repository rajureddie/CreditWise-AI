package com.example.CreditWise_AI.chat;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatContinuation;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatTurn;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplate;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.EmailTemplates;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.chat.ChatActionService.ActionResult;
import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.customer.service.CustomerService;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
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
    @Autowired private JdbcClient jdbc;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(gemini.configured()).thenReturn(true);
    }

    @Test
    void explainsTheActualCampaignReviewInBothModesWithoutCallingGemini() throws Exception {
        for (boolean enabled : List.of(false, true)) {
            mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                    {"agenticMode":%b,"messages":[{"role":"user","text":"What is the difference between Agentic Mode On and Off?"}]}
                    """.formatted(enabled))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.reply", containsString("currently " + (enabled ? "On" : "Off"))))
                    .andExpect(jsonPath("$.reply", containsString("one combined live campaign review")))
                    .andExpect(jsonPath("$.reply", containsString("each selected agent as a separate step")))
                    .andExpect(jsonPath("$.action").doesNotExist());
        }
        verifyNoInteractions(gemini);
    }

    @Test
    @Transactional
    void filtersActualMonthlySpendingWithoutUsingVoucherEligibilityInEitherMode() throws Exception {
        addCustomer("SPENDING-ABOVE", LocalDate.of(1990, 1, 2), false);
        addCustomer("SPENDING-EXACT", LocalDate.of(1990, 1, 2), false);
        addCustomer("SPENDING-REFUND", LocalDate.of(1990, 1, 2), false);
        transactions.create(new NewTransaction("SPENDING-ABOVE", "SPENDING-ENTRY-1", "2024-12-31", "10000.01"));
        transactions.create(new NewTransaction("SPENDING-EXACT", "SPENDING-ENTRY-2", "2024-12-10", "10000"));
        transactions.create(new NewTransaction("SPENDING-REFUND", "SPENDING-ENTRY-3", "2024-12-05", "15000"));
        transactions.create(new NewTransaction("SPENDING-REFUND", "SPENDING-ENTRY-4", "2024-12-20", "-5000.01"));
        transactions.create(new NewTransaction("SPENDING-EXACT", "SPENDING-ENTRY-5", "2025-01-01", "8000"));

        for (boolean enabled : List.of(false, true)) {
            mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                    {"agenticMode":%b,"messages":[{"role":"user","text":"customers who spend more then ₹10,000 in December 2024"}]}
                    """.formatted(enabled))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.table.caption").value("Customer net spending · December 2024"))
                    .andExpect(jsonPath("$.table.rows.length()").value(1))
                    .andExpect(jsonPath("$.table.rows[0][1]").value("SPENDING-ABOVE"))
                    .andExpect(jsonPath("$.table.rows[0][2]").value("₹10,000.01"))
                    .andExpect(jsonPath("$.action").doesNotExist());
            chat(new MockHttpSession(), UUID.randomUUID(), enabled, "Customers who spent at least ₹10,000 in December 2024")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.total").value(2))
                    .andExpect(jsonPath("$.table.rows[1][1]").value("SPENDING-EXACT"));
        }
        verifyNoInteractions(gemini);
    }

    @Test
    @Transactional
    void keepsLookupFiltersAcrossFollowupsAndSeparatesConversations() throws Exception {
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        for (int index = 0; index < 51; index++) {
            String reference = "CHAT-PAGE-%02d".formatted(index);
            addCustomer(reference, LocalDate.of(1994, 12, 2), true);
            transactions.create(new NewTransaction(reference, reference + "-TX", "2024-12-15", index == 0 ? "15000.01" : "12000"));
        }
        chat(session, conversation, false, "Show customers who spent over ₹10,000 in December 2024")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.pages").value(2))
                .andExpect(jsonPath("$.table.rows[0][1]").value("CHAT-PAGE-00"));
        chat(session, conversation, true, "Next page")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.page").value(2))
                .andExpect(jsonPath("$.table.rows[0][1]").value("CHAT-PAGE-50"));
        chat(session, conversation, true, "Make that ₹15,000")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.page").value(1))
                .andExpect(jsonPath("$.lookup.month").value("December 2024"))
                .andExpect(jsonPath("$.lookup.total").value(1));
        chat(session, conversation, false, "What about January 2025?")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.month").value("January 2025"))
                .andExpect(jsonPath("$.lookup.total").value(0));
        chat(session, conversation, false, "What about eligible vouchers?")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.month").value("January 2025"))
                .andExpect(jsonPath("$.lookup.spendingMonth").value("December 2024"))
                .andExpect(jsonPath("$.lookup.total").value(51));
        chat(session, UUID.randomUUID(), false, "Next page").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("Which customer list")));
        mvc.perform(delete("/api/chat/conversations/{id}", conversation).session(session)).andExpect(status().isNoContent());
        chat(session, conversation, false, "Next page").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("Which customer list")));
        verifyNoInteractions(gemini);
    }

    @Test
    @Transactional
    void asksForAReferenceWhenMultipleCustomersShareTheName() throws Exception {
        for (String reference : List.of("SHARED-01", "SHARED-02")) {
            customers.create(new NewCustomer(reference, new CustomerDetails(
                    "Duplicate Shopper", reference + "@example.test", LocalDate.of(1991, 3, 5), false, false)));
        }
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        chat(session, conversation, false, "Is Duplicate Shopper eligible for a voucher in December 2024?")
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("Which customer reference")))
                .andExpect(jsonPath("$.lookup.total").value(2));
        chat(session, conversation, true, "Use SHARED-02").andExpect(status().isOk())
                .andExpect(jsonPath("$.table.rows.length()").value(1))
                .andExpect(jsonPath("$.table.rows[0][1]").value("SHARED-02"));
    }

    @Test
    void keepsDirectLookupsAvailableDuringProviderErrors() throws Exception {
        when(gemini.replyToChat(any(), any())).thenThrow(GeminiCampaignClient.GeminiRateLimited.class,
                GeminiCampaignClient.GeminiUnavailable.class);
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        chat(session, conversation, false, "Hi").andExpect(status().isTooManyRequests());
        chat(session, conversation, false, "Hi").andExpect(status().isServiceUnavailable());
        chat(session, conversation, false, "Who has a birthday next month?").andExpect(status().isOk())
                .andExpect(jsonPath("$.lookup.source").value("Customer records"));
        chat(session, conversation, true, "Show campaign results for this month").andExpect(status().isOk())
                .andExpect(jsonPath("$.table.rows[0][0]").value("Birthday Email Agent"))
                .andExpect(jsonPath("$.table.rows[1][0]").value("Voucher Agent"));
    }

    @Test
    @Transactional
    void combinesVerifiedLookupsAndLetsGeminiPerformADependentCheck() throws Exception {
        addCustomer("MULTI-A", LocalDate.of(1990, 12, 4), true);
        addCustomer("MULTI-B", LocalDate.of(1990, 11, 9), true);
        transactions.create(new NewTransaction("MULTI-A", "MULTI-TX", "2024-11-05", "6000"));
        var first = mock(ChatContinuation.class);
        var second = mock(ChatContinuation.class);
        var birthdays = new ChatLookup("list_customer_birthdays", json.readTree("{\"month\":\"2024-12\",\"eligibleOnly\":true}"));
        var vouchers = new ChatLookup("list_voucher_candidates", json.readTree("{\"month\":\"2024-12\"}"));
        var previous = new ChatLookup("list_customer_birthdays", json.readTree("{\"month\":\"2024-11\",\"eligibleOnly\":true}"));
        when(first.lookups()).thenReturn(List.of(birthdays, vouchers));
        when(second.lookups()).thenReturn(List.of(previous));
        when(gemini.replyToChat(any(), any(), eq(true))).thenReturn(new ChatTurn(null, birthdays, first));
        when(first.respond(anyList(), eq(false))).thenAnswer(invocation -> {
            List<Map<String, ?>> values = invocation.getArgument(0);
            assertEquals(1L, values.get(0).get("matchingResults"));
            assertEquals(1L, values.get(1).get("matchingResults"));
            assertEquals("November 2024", values.get(1).get("spendingMonth"));
            assertFalse(values.get(0).toString().contains("4 Dec"));
            return new ChatTurn(null, previous, second);
        });
        when(second.respond(anyList(), eq(false))).thenReturn(new ChatTurn("The checks use birthday months and earlier voucher spending.", null));
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        chat(session, conversation, true, "Compare December 2024 birthdays and voucher candidates with November birthdays.")
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("earlier voucher spending")))
                .andExpect(jsonPath("$.steps.length()").value(3))
                .andExpect(jsonPath("$.steps[0].lookup.month").value("December 2024"))
                .andExpect(jsonPath("$.steps[1].lookup.source").value("Campaign eligibility"))
                .andExpect(jsonPath("$.steps[2].lookup.month").value("November 2024"))
                .andExpect(jsonPath("$.action").doesNotExist());
        verify(second).respond(anyList(), eq(false));
        chat(session, conversation, true, "Next page").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply", containsString("Which customer list")));
    }

    @Test
    @Transactional
    void multiStepTurnsKeepCompletedChecksWhenGeminiPausesAndRequireApprovalForChanges() throws Exception {
        addCustomer("MULTI-REVIEW", LocalDate.of(1990, 2, 8), true);
        var read = new ChatLookup("list_customer_birthdays", json.readTree("{\"month\":\"2024-02\"}"));
        var update = new ChatLookup("review_customer_update", json.readTree("""
                {"customerReference":"MULTI-REVIEW","name":"Reviewed Name"}"""));
        var session = new MockHttpSession();
        var fallback = mock(ChatContinuation.class);
        when(fallback.lookups()).thenReturn(List.of(read));
        when(fallback.respond(anyList(), eq(false))).thenThrow(GeminiCampaignClient.GeminiUnavailable.class);
        var write = mock(ChatContinuation.class);
        when(write.lookups()).thenReturn(List.of(read, update));
        when(gemini.replyToChat(any(), any(), eq(true))).thenReturn(new ChatTurn(null, read, fallback), new ChatTurn(null, read, write));

        chat(session, UUID.randomUUID(), true, "Read the birthdays and explain the campaign results")
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("completed lookups")))
                .andExpect(jsonPath("$.steps.length()").value(1));
        var proposed = chat(session, UUID.randomUUID(), true, "Check the birthdays and prepare a customer rename")
                .andExpect(status().isOk()).andExpect(jsonPath("$.steps.length()").value(1))
                .andExpect(jsonPath("$.action.title").value("Update customer")).andReturn();
        assertFalse(customerRecords.findByCustomerReference("MULTI-REVIEW").orElseThrow().getName().equals("Reviewed Name"));
        approveImport(session, actionId(proposed.getResponse().getContentAsString())).andExpect(status().isOk());
        assertEquals("Reviewed Name", customerRecords.findByCustomerReference("MULTI-REVIEW").orElseThrow().getName());
    }

    @Test
    void agentTurnsUseAReadBudgetAndDeclineToolsAfterTheFinalRound() throws Exception {
        var initial = mock(ChatContinuation.class);
        var extra = mock(ChatContinuation.class);
        var calls = java.util.stream.IntStream.rangeClosed(1, 5).mapToObj(month ->
                new ChatLookup("list_customer_birthdays", json.createObjectNode().put("month", "2024-0" + month))).toList();
        when(initial.lookups()).thenReturn(calls);
        when(gemini.replyToChat(any(), any(), eq(true))).thenReturn(new ChatTurn(null, calls.get(0), initial));
        when(initial.respond(anyList(), eq(true))).thenAnswer(invocation -> {
            List<Map<String, ?>> replies = invocation.getArgument(0);
            assertEquals(5, replies.size());
            assertTrue(replies.get(4).containsKey("error"));
            return new ChatTurn(null, calls.get(4), extra);
        });
        chat(new MockHttpSession(), UUID.randomUUID(), true, "Compare birthdays from January through May 2024.")
                .andExpect(status().isOk()).andExpect(jsonPath("$.steps.length()").value(4))
                .andExpect(jsonPath("$.reply", containsString("lookup limit")));
        verifyNoInteractions(extra);
    }

    @Test
    @Transactional
    void supportsFlexibleReportsAcrossCustomersAndTransactions() throws Exception {
        addCustomer("REPORT-ONE", LocalDate.of(1990, 12, 1), false);
        addCustomer("REPORT-TWO", LocalDate.of(1990, 12, 1), true);
        transactions.create(new NewTransaction("REPORT-ONE", "REPORT-TX-1", "2024-11-10", "14000"));
        transactions.create(new NewTransaction("REPORT-ONE", "REPORT-TX-2", "2024-12-10", "-3999.99"));
        transactions.create(new NewTransaction("REPORT-TWO", "REPORT-TX-3", "2024-12-04", "10000"));
        var args = json.readTree("""
                {"dataset":"transactions","filters":[
                   {"field":"transactionDate","op":"gte","value":"2024-11-01"},
                   {"field":"transactionDate","op":"lt","value":"2025-01-01"},
                   {"field":"customerReference","op":"contains","value":"REPORT-"},
                   {"field":"birthdayMonth","op":"eq","value":"12"}],
                 "metric":{"function":"sum","field":"amount"},"groupBy":["customerReference","customerName"],
                 "aboveResult":"10000","sortBy":"result","descending":true}
                """);
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup(ChatReportCatalog.TOOL, args)));
        chat(new MockHttpSession(), UUID.randomUUID(), false, "Customers who spent over ₹10,000 across November and December 2024")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lookup.total").value(1))
                .andExpect(jsonPath("$.table.rows[0][0]").value("REPORT-ONE"))
                .andExpect(jsonPath("$.table.rows[0][2]").value("10000.01"));

        var monthly = json.readTree("""
                {"dataset":"transactions","filters":[{"field":"customerReference","op":"eq","value":"REPORT-ONE"}],
                 "metric":{"function":"sum","field":"amount"},"groupBy":["transactionMonth"],"sortBy":"transactionMonth"}
                """);
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup(ChatReportCatalog.TOOL, monthly)));
        chat(new MockHttpSession(), UUID.randomUUID(), false, "Compare my test customer's totals per month")
                .andExpect(status().isOk()).andExpect(jsonPath("$.table.rows[0][0]").value("2024-11"))
                .andExpect(jsonPath("$.table.rows[1][1]").value("-3999.99"));

        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup(ChatReportCatalog.TOOL,
                json.readTree("{\"dataset\":\"customers\",\"columns\":[\"unavailableField\"]}"))));
        chat(new MockHttpSession(), UUID.randomUUID(), false, "Show me a custom report")
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("field is unavailable")));
    }

    @Test
    @Transactional
    void reviewsCustomerEditsAndRejectsStaleApproval() throws Exception {
        addCustomer("CHAT-EDIT-1", LocalDate.of(1990, 8, 1), true);
        var before = customerRecords.findByCustomerReference("CHAT-EDIT-1").orElseThrow();
        var edited = new ChatLookup("review_customer_update", json.readTree("""
                {"customerReference":"CHAT-EDIT-1","name":"Edited Customer","birthdayEmails":false}
                """));
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, edited));
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        var draft = chat(session, conversation, false, "Edit CHAT-EDIT-1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.action.title").value("Update customer")).andReturn();
        assertTrue(customerRecords.findByCustomerReference("CHAT-EDIT-1").orElseThrow().isBirthdayEmails());
        customers.update(before.getId(), new CustomerDetails("Changed in Customers", before.getEmail(), before.getDateOfBirth(), true, false));
        approveImport(session, actionId(draft.getResponse().getContentAsString())).andExpect(status().isConflict());
        var refreshed = chat(session, conversation, false, "Review the customer edit again")
                .andExpect(status().isOk()).andReturn();
        approveImport(session, actionId(refreshed.getResponse().getContentAsString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply", containsString("Updated customer")));
        var updated = customerRecords.findByCustomerReference("CHAT-EDIT-1").orElseThrow();
        assertEquals("Edited Customer", updated.getName());
        assertFalse(updated.isBirthdayEmails());
        assertEquals(before.getEmail(), updated.getEmail());
    }

    @Test
    @Transactional
    void listsIssuedVouchersAndRedeemsOnlyAfterApproval() throws Exception {
        addCustomer("REPORT-VOUCHER", LocalDate.of(1990, 12, 1), false);
        long id = customerRecords.findByCustomerReference("REPORT-VOUCHER").orElseThrow().getId();
        var month = YearMonth.from(calendar.today()).minusMonths(7);
        jdbc.sql("""
                insert into campaign_runs(campaign_month, spending_month, completed_at, customer_count, birthday_count, voucher_count, reward_email_count)
                values (?, ?, ?, 1, 0, 1, 0)
                """).params(month.toString(), month.minusMonths(1).toString(), Instant.now().toEpochMilli()).update();
        jdbc.sql("""
                insert into campaign_vouchers(campaign_month, customer_id, code, amount, expires_on)
                values (?, ?, 'REPORT-CODE', 500, ?)
                """).params(month.toString(), id, calendar.today().plusDays(1)).update();
        var session = new MockHttpSession();
        chat(session, UUID.randomUUID(), false, "Show issued vouchers").andExpect(status().isOk())
                .andExpect(jsonPath("$.table.rows[0][3]").value("REPORT-CODE"))
                .andExpect(jsonPath("$.table.rows[0][6]").value("ACTIVE"));
        var tool = new ChatLookup("review_voucher_redeem", json.createObjectNode().put("code", "REPORT-CODE"));
        when(gemini.replyToChat(any(), any(), org.mockito.ArgumentMatchers.eq(true))).thenReturn(new ChatTurn(null, tool));
        var draft = chat(session, UUID.randomUUID(), true, "Redeem voucher REPORT-CODE")
                .andExpect(status().isOk()).andExpect(jsonPath("$.action.title").value("Redeem voucher")).andReturn();
        chat(session, UUID.randomUUID(), true, "Show issued vouchers").andExpect(status().isOk())
                .andExpect(jsonPath("$.table.rows[0][6]").value("ACTIVE"));
        approveImport(session, actionId(draft.getResponse().getContentAsString())).andExpect(status().isOk());
        chat(session, UUID.randomUUID(), true, "Show issued vouchers").andExpect(status().isOk())
                .andExpect(jsonPath("$.table.rows[0][6]").value("REDEEMED"));
    }

    @Test
    @Transactional
    void previewsAndConfirmsACustomerCsvOnce() throws Exception {
        addCustomer("CSV-KNOWN", LocalDate.of(1990, 1, 1), false);
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        var review = importPreview("customers", conversation, session, """
                customer_reference,name,email,date_of_birth
                CSV-APPROVED,Approved,approved@example.test,1988-04-03
                CSV-KNOWN,Existing,known@example.test,1988-04-03
                CSV-INVALID,Invalid,invalid@example.test,tomorrow
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.importReport.ready").value(1))
                .andExpect(jsonPath("$.importReport.duplicates").value(1))
                .andExpect(jsonPath("$.importReport.invalid").value(1))
                .andExpect(jsonPath("$.importReport.rows[2].row").value(4))
                .andReturn();
        UUID id = actionId(review.getResponse().getContentAsString());
        assertFalse(customerRecords.existsByCustomerReference("CSV-APPROVED"));
        approveImport(new MockHttpSession(), id).andExpect(status().isNotFound());
        var first = approveImport(session, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.importReport.added").value(1)).andReturn();
        var second = approveImport(session, id).andExpect(status().isOk()).andReturn();
        assertEquals(first.getResponse().getContentAsString(), second.getResponse().getContentAsString());
        assertTrue(customerRecords.existsByCustomerReference("CSV-APPROVED"));
    }

    @Test
    @Transactional
    void confirmsOnlyPreviouslyReadyTransactionRowsAndClosesUnusedReviews() throws Exception {
        addCustomer("CSV-CUSTOMER", LocalDate.of(1990, 1, 1), false);
        var session = new MockHttpSession();
        var conversation = UUID.randomUUID();
        var outcome = importPreview("transactions", conversation, session, """
                transaction_reference,customer_reference,transaction_date,amount
                CSV-TX-READY,CSV-CUSTOMER,2024-01-01,40.25
                CSV-TX-CONFLICT,CSV-CUSTOMER,2024-01-01,30
                CSV-TX-NEWLY-VALID,CSV-FUTURE-CUSTOMER,2024-01-01,50
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.importReport.ready").value(2))
                .andExpect(jsonPath("$.importReport.invalid").value(1))
                .andReturn();
        UUID id = actionId(outcome.getResponse().getContentAsString());
        addCustomer("CSV-FUTURE-CUSTOMER", LocalDate.of(1990, 1, 1), false);
        transactions.create(new NewTransaction("CSV-CUSTOMER", "CSV-TX-CONFLICT", "2024-01-01", "99"));
        approveImport(session, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.importReport.added").value(1))
                .andExpect(jsonPath("$.importReport.duplicates").value(1))
                .andExpect(jsonPath("$.importReport.skipped").value(1))
                .andExpect(jsonPath("$.importReport.rows[2].status").value("SKIPPED"));
        assertFalse(transactionRecords.existsByTransactionReference("CSV-TX-NEWLY-VALID"));

        var unused = importPreview("transactions", conversation, session, """
                transaction_reference,customer_reference,transaction_date,amount
                CSV-TX-CANCELED,CSV-CUSTOMER,2024-01-01,50
                """).andExpect(status().isOk()).andReturn();
        UUID canceled = actionId(unused.getResponse().getContentAsString());
        mvc.perform(delete("/api/chat/actions/{id}", canceled).session(session)).andExpect(status().isNoContent());
        approveImport(session, canceled).andExpect(status().isGone());
        assertFalse(transactionRecords.existsByTransactionReference("CSV-TX-CANCELED"));

        var expired = new Pending("Import transactions", "", List.of(), List.of(),
                selected -> new ActionResult("This should never run", null), Instant.EPOCH);
        var request = new MockHttpServletRequest();
        request.setSession(session);
        ChatSession.get(request, true).save(conversation, expired);
        approveImport(session, expired.review().id()).andExpect(status().isGone());
    }

    private ResultActions chat(MockHttpSession session, UUID conversation, boolean agentic, String text) throws Exception {
        var body = java.util.Map.of("conversationId", conversation, "agenticMode", agentic,
                "messages", List.of(java.util.Map.of("role", "user", "text", text)));
        return mvc.perform(post("/api/chat").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private ResultActions importPreview(String resource, UUID conversation, MockHttpSession session, String csv) throws Exception {
        var file = new MockMultipartFile("file", "test.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        return mvc.perform(multipart("/api/chat/imports/{resource}/preview", resource).file(file).session(session)
                .param("conversationId", conversation.toString()));
    }

    private UUID actionId(String body) {
        return UUID.fromString(json.readTree(body).path("action").path("id").asText());
    }

    private ResultActions approveImport(MockHttpSession session, UUID id) throws Exception {
        return mvc.perform(post("/api/chat/actions/{id}/confirm", id).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{}"));
    }

    @Test
    @Transactional
    void groundsExplicitBirthdayQuestionsWhenGeminiGuessesACountOrFilter() throws Exception {
        for (int day = 1; day <= 2; day++) {
            addCustomer("CHAT-BIRTHDAY-" + day, LocalDate.of(1990, 12, day), true);
        }
        addCustomer("CHAT-BIRTHDAY-OPT-OUT", LocalDate.of(1990, 12, 3), false);
        addCustomer("CHAT-BIRTHDAY-JANUARY", LocalDate.of(1990, 1, 4), true);

        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn("0 matching customers for December.", null));
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"user","text":"List customers with a birthday in December and birthday emails enabled."}]}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("2 customers have birthdays in December and have birthday emails enabled."))
                .andExpect(jsonPath("$.table.rows.length()").value(2))
                .andExpect(jsonPath("$.table.rows[0][3]").value("Enabled"))
                .andExpect(jsonPath("$.table.rows[1][3]").value("Enabled"));

        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup("list_customer_birthdays",
                json.readTree("{\"month\":\"january\",\"eligibleOnly\":true}"))));
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"user","text":"How many customers have birthdays in December?"}]}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("3 customers have birthdays in December."))
                .andExpect(jsonPath("$.table.rows.length()").value(3))
                .andExpect(jsonPath("$.table.rows[2][3]").value("Disabled"));
    }

    @Test
    @Transactional
    void listsVoucherCandidatesByPreviousMonthNetSpendingAfterABirthdayQuestion() throws Exception {
        addCustomer("CHAT-VOUCHER-QUALIFIES", LocalDate.of(1990, 1, 2), false);
        addCustomer("CHAT-VOUCHER-BIRTHDAY", LocalDate.of(1990, 12, 3), true);
        transactions.create(new NewTransaction("CHAT-VOUCHER-QUALIFIES", "CHAT-VOUCHER-TX-1",
                "2024-11-01", "5000"));
        transactions.create(new NewTransaction("CHAT-VOUCHER-BIRTHDAY", "CHAT-VOUCHER-TX-2",
                "2024-11-30", "4999.99"));
        transactions.create(new NewTransaction("CHAT-VOUCHER-BIRTHDAY", "CHAT-VOUCHER-TX-3",
                "2024-12-01", "5000"));
        when(gemini.replyToChat(any(), any())).thenReturn(new ChatTurn(null, new ChatLookup("list_voucher_candidates",
                json.readTree("{\"month\":\"2024-12\"}"))));

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"messages":[{"role":"user","text":"Show December 2024 birthdays"},
                 {"role":"assistant","text":"1 customer has a birthday in December."},
                 {"role":"user","text":"What about eligible vouchers?"}]}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value(
                        "1 customer qualifies for a demo voucher in December 2024, based on November 2024 net spending of at least ₹5,000.00."))
                .andExpect(jsonPath("$.table.caption").value("Voucher candidates · December 2024"))
                .andExpect(jsonPath("$.table.rows.length()").value(1))
                .andExpect(jsonPath("$.table.rows[0][1]").value("CHAT-VOUCHER-QUALIFIES"))
                .andExpect(jsonPath("$.action").doesNotExist());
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
