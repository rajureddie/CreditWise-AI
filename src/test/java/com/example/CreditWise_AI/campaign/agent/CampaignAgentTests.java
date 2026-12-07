package com.example.CreditWise_AI.campaign.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CampaignAgentTests {
    @Test
    void aGeminiSpendingRetryCanFollowTheBirthdayCheckAndASecondFailureHoldsTheRun() {
        var gemini = mock(GeminiCampaignClient.class);
        var conversation = mock(GeminiCampaignClient.Conversation.class);
        var campaigns = mock(CampaignRunService.class);
        var previews = mock(CampaignPreviewService.class);
        var customers = mock(CustomerRepository.class);
        var activity = mock(AgentActivity.class);
        var month = YearMonth.of(2026, 2);
        when(gemini.configured()).thenReturn(true);
        when(gemini.start(month)).thenReturn(conversation);
        when(campaigns.findRun(month)).thenReturn(Optional.empty());
        when(conversation.choose(EnumSet.of(CampaignTool.CHECK_STATUS))).thenReturn(CampaignTool.CHECK_STATUS);
        when(conversation.choose(EnumSet.of(CampaignTool.CHECK_BIRTHDAYS, CampaignTool.CHECK_SPENDING)))
                .thenReturn(CampaignTool.CHECK_SPENDING, CampaignTool.CHECK_BIRTHDAYS);
        when(conversation.choose(EnumSet.of(CampaignTool.CHECK_SPENDING))).thenReturn(CampaignTool.CHECK_SPENDING);
        when(previews.preview(month)).thenThrow(new TransientDataAccessResourceException("Temporary failure"));

        var agent = new CampaignAgent(gemini, campaigns, previews, customers, activity);
        var error = assertThrows(ResponseStatusException.class, () -> agent.run(month));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        verify(previews, times(2)).preview(month);
        verify(customers).countBirthdayRecipients(2);
        verify(campaigns, never()).run(any());
        var order = inOrder(activity);
        order.verify(activity).record(anyString(), eq(month), eq("GEMINI"), eq("check_spending"), eq("RETRYABLE"), anyString());
        order.verify(activity).record(anyString(), eq(month), eq("GEMINI"), eq("check_birthdays"), eq("SUCCEEDED"), anyString());
        order.verify(activity).record(anyString(), eq(month), eq("GEMINI"), eq("check_spending"), eq("FAILED"), anyString());
    }
}
