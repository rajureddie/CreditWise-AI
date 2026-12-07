package com.example.CreditWise_AI.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.ChatLookup;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.ObjectMapper;

class ChatDataServiceTests {
    @Test
    void resolvesNextMonthAcrossNewYearAndShowsOnlyBirthdayDayAndMonth() {
        var customers = mock(CustomerRepository.class);
        var customer = new Customer("CW-TEST", "Test Customer", "test@example.com", LocalDate.of(1991, 1, 8), true, false);
        when(customers.findBirthdays(eq(1), eq(true), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(customer)));
        var service = new ChatDataService(customers, mock(CampaignPreviewService.class), mock(CampaignRunService.class));
        var args = new ObjectMapper().readTree("{\"month\":\"next\",\"eligibleOnly\":true}");

        var response = service.lookup(new ChatLookup("list_customer_birthdays", args), LocalDate.of(2026, 12, 7));
        assertEquals("Birthday email recipients · January 2027", response.table().caption());
        assertEquals(List.of("Test Customer", "CW-TEST", "8 Jan", "Enabled"), response.table().rows().get(0));
    }
}
