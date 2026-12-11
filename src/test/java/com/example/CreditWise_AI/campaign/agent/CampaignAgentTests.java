package com.example.CreditWise_AI.campaign.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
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
    void bothCampaignAgentsUseTheSecondGeminiModelBeforeJava() {
        for (var type : EnumSet.of(CampaignWorkflow.EMAIL, CampaignWorkflow.VOUCHER)) {
            var gemini = mock(GeminiCampaignClient.class);
            var primary = mock(GeminiCampaignClient.Conversation.class);
            var backup = mock(GeminiCampaignClient.Conversation.class);
            var campaigns = mock(CampaignRunService.class);
            var previews = mock(CampaignPreviewService.class);
            var customers = mock(CustomerRepository.class);
            var activity = mock(AgentActivity.class);
            var month = YearMonth.of(2026, 2);
            var check = type == CampaignWorkflow.EMAIL ? CampaignTool.CHECK_BIRTHDAYS : CampaignTool.CHECK_SPENDING;
            var send = type == CampaignWorkflow.EMAIL ? CampaignTool.SEND_BIRTHDAY_EMAILS : CampaignTool.SEND_VOUCHERS;
            var result = new CampaignRunService.Outcome(null, false, false, 0, 0, 0);
            when(gemini.configured()).thenReturn(true);
            when(gemini.hasCampaignBackup()).thenReturn(true);
            when(gemini.campaignFallbackModel()).thenReturn("gemini-backup");
            when(gemini.start(month, type)).thenReturn(primary);
            when(gemini.startBackup(month, type)).thenReturn(backup);
            when(primary.choose(EnumSet.of(CampaignTool.CHECK_STATUS))).thenThrow(new GeminiCampaignClient.GeminiUnavailable());
            when(backup.choose(EnumSet.of(CampaignTool.CHECK_STATUS))).thenReturn(CampaignTool.CHECK_STATUS);
            when(backup.choose(EnumSet.of(check))).thenReturn(check);
            when(backup.choose(EnumSet.of(send))).thenReturn(send);
            when(previews.preview(month)).thenReturn(new CampaignPreviewService.Preview("2026-02", "2026-01", 0, 0, 0, 0, 0, 0, 0, java.util.List.of()));
            when(campaigns.runWithBackupTemplates(month, type)).thenReturn(result);

            var coordinator = new CampaignAgent(gemini, campaigns, previews, customers, activity);
            assertEquals(result, coordinator.run(month, type));
            verify(backup).choose(EnumSet.of(check));
            verify(campaigns, never()).runWithDefaultTemplates(any(), any());
            verify(activity).record(anyString(), eq(month), eq("GEMINI"), eq(send.apiName), eq("SUCCEEDED"),
                    contains("gemini-backup"), eq(type));
        }
    }

    @Test
    void anUnavailableGeminiFallsBackToJavaWithoutChangingTheAgentScopes() {
        var gemini = mock(GeminiCampaignClient.class);
        var email = mock(GeminiCampaignClient.Conversation.class);
        var voucher = mock(GeminiCampaignClient.Conversation.class);
        var campaigns = mock(CampaignRunService.class);
        var previews = mock(CampaignPreviewService.class);
        var customers = mock(CustomerRepository.class);
        var activity = mock(AgentActivity.class);
        var month = YearMonth.of(2026, 2);
        when(gemini.configured()).thenReturn(true);
        when(gemini.start(month, CampaignWorkflow.EMAIL)).thenReturn(email);
        when(gemini.start(month, CampaignWorkflow.VOUCHER)).thenReturn(voucher);
        when(email.choose(EnumSet.of(CampaignTool.CHECK_STATUS))).thenThrow(new GeminiCampaignClient.GeminiUnavailable());
        when(voucher.choose(EnumSet.of(CampaignTool.CHECK_STATUS))).thenReturn(CampaignTool.CHECK_STATUS);
        when(voucher.choose(EnumSet.of(CampaignTool.CHECK_SPENDING))).thenReturn(CampaignTool.CHECK_SPENDING);
        when(voucher.choose(EnumSet.of(CampaignTool.SEND_VOUCHERS))).thenReturn(CampaignTool.SEND_VOUCHERS);
        when(previews.preview(month)).thenReturn(new CampaignPreviewService.Preview("2026-02", "2026-01", 0, 0, 0, 0, 0, 0, 0, java.util.List.of()));
        when(campaigns.run(month, CampaignWorkflow.VOUCHER)).thenReturn(new CampaignRunService.Outcome(null, false, false, 0, 0, 0));
        when(campaigns.runWithDefaultTemplates(month, CampaignWorkflow.EMAIL)).thenReturn(new CampaignRunService.Outcome(null, false, false, 1, 0, 0));

        var coordinator = new CampaignAgent(gemini, campaigns, previews, customers, activity);
        assertEquals(1, new BirthdayEmailAgent(coordinator).run(month).birthdayEmailsAdded());
        new VoucherAgent(coordinator).run(month);
        verify(voucher).choose(EnumSet.of(CampaignTool.CHECK_SPENDING));
        verify(voucher).choose(EnumSet.of(CampaignTool.SEND_VOUCHERS));
        verify(campaigns, never()).run(month, CampaignWorkflow.EMAIL);
        verify(campaigns).runWithDefaultTemplates(month, CampaignWorkflow.EMAIL);
        verify(activity).record(anyString(), eq(month), eq("GEMINI"), eq("orchestrator"), eq("FALLBACK"), anyString(), eq(CampaignWorkflow.EMAIL));
    }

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
