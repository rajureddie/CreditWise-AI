package com.example.CreditWise_AI.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository.SpendingTotal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.ObjectMapper;

class ChatDataServiceTests {
    @Test
    void ranksFilteredSpendingAndUsesTheRequestedTransactionMonth() {
        var customers = mock(CustomerRepository.class);
        var records = List.of(customer(1, "Lower"), customer(2, "Higher"), customer(3, "Outside"));
        when(customers.findAll()).thenReturn(records);
        var transactions = mock(TransactionRepository.class);
        var totals = List.of(total(1, "7500"), total(2, "10000"), total(3, "10501"));
        when(transactions.spendingBetween(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)))
                .thenReturn(totals);
        var service = new ChatDataService(customers, transactions, mock(CampaignPreviewService.class), mock(CampaignRunService.class),
                mock(CampaignDeliveryService.class));
        var args = new ObjectMapper().readTree("""
                {"comparison":"between","amount":"7500","upperAmount":"10000","top":1}
                """);

        var response = service.lookup(new ChatLookup("search_customer_spending", args), LocalDate.of(2026, 12, 7));
        assertEquals("Customer net spending · November 2026", response.table().caption());
        assertEquals(List.of(List.of("Higher", "HIGHER", "₹10,000.00")), response.table().rows());
        assertEquals("2 customers matched for November 2026 with net spending between ₹7,500.00 and ₹10,000.00 inclusive."
                + " Showing the top 1 by net spending.", response.reply());
    }

    @Test
    void resolvesNextMonthAcrossNewYearAndShowsOnlyBirthdayDayAndMonth() {
        var customers = mock(CustomerRepository.class);
        var customer = new Customer("CW-TEST", "Test Customer", "test@example.com", LocalDate.of(1991, 1, 8), true, false);
        when(customers.findBirthdays(eq(1), eq(true), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(customer)));
        var service = new ChatDataService(customers, mock(TransactionRepository.class), mock(CampaignPreviewService.class), mock(CampaignRunService.class),
                mock(CampaignDeliveryService.class));
        var args = new ObjectMapper().readTree("{\"month\":\"next\",\"eligibleOnly\":true}");

        var response = service.lookup(new ChatLookup("list_customer_birthdays", args), LocalDate.of(2026, 12, 7));
        assertEquals("Birthday email recipients · January 2027", response.table().caption());
        assertEquals(List.of("Test Customer", "CW-TEST", "8 Jan", "Enabled"), response.table().rows().get(0));
    }

    private Customer customer(long id, String name) {
        var customer = mock(Customer.class);
        when(customer.getId()).thenReturn(id);
        when(customer.getName()).thenReturn(name);
        when(customer.getCustomerReference()).thenReturn(name.toUpperCase(java.util.Locale.ROOT));
        return customer;
    }

    private SpendingTotal total(long id, String amount) {
        var total = mock(SpendingTotal.class);
        when(total.getCustomerId()).thenReturn(id);
        when(total.getTotal()).thenReturn(new BigDecimal(amount));
        return total;
    }
}
