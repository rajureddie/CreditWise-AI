package com.example.CreditWise_AI.campaign.controller;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.agent.AgentActivity;
import com.example.CreditWise_AI.campaign.agent.BirthdayEmailAgent;
import com.example.CreditWise_AI.campaign.agent.CampaignAgent;
import com.example.CreditWise_AI.campaign.agent.VoucherAgent;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Run;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/campaigns")
public class CampaignRunController {
    private final CampaignRunService campaigns;
    private final CampaignDeliveryService delivery;
    private final CampaignAgent agent;
    private final AgentActivity activity;
    private final BirthdayEmailAgent emailAgent;
    private final VoucherAgent voucherAgent;

    public CampaignRunController(CampaignRunService campaigns, CampaignDeliveryService delivery,
                                 CampaignAgent agent, AgentActivity activity, BirthdayEmailAgent emailAgent, VoucherAgent voucherAgent) {
        this.campaigns = campaigns;
        this.delivery = delivery;
        this.agent = agent;
        this.activity = activity;
        this.emailAgent = emailAgent;
        this.voucherAgent = voucherAgent;
    }

    @GetMapping("/runs")
    public List<Run> history() {
        return campaigns.history();
    }

    @PostMapping("/runs")
    public CampaignRunService.Outcome run(@RequestParam String month) {
        return agent.run(CampaignCalendar.parseMonth(month));
    }

    @GetMapping("/workflows/preview")
    public WorkflowsPreview previewWorkflows(@RequestParam String month) {
        var selected = CampaignCalendar.parseMonth(month);
        return new WorkflowsPreview(campaigns.canRun(selected), delivery.deliveryMode(), campaigns.workflowPreviews(selected));
    }

    @GetMapping("/workflows/runs")
    public List<CampaignRunService.WorkflowRun> workflowHistory() {
        return campaigns.workflowHistory();
    }

    @PostMapping("/workflows/{workflow}/runs")
    public CampaignRunService.Outcome runWorkflow(@PathVariable CampaignWorkflow workflow, @RequestParam String month) {
        var selected = CampaignCalendar.parseMonth(month);
        return switch (workflow) {
            case EMAIL -> emailAgent.run(selected);
            case VOUCHER -> voucherAgent.run(selected);
            case COMBINED -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the email or voucher workflow.");
        };
    }

    public record WorkflowsPreview(boolean canRun, String deliveryMode, List<CampaignRunService.WorkflowPreview> workflows) {}

    @GetMapping("/agent/configuration")
    public CampaignAgent.Configuration configuration() {
        return agent.configuration();
    }

    @GetMapping("/agent/activity")
    public List<AgentActivity.Event> activity() {
        return activity.recent();
    }

    @GetMapping("/inbox")
    public CampaignDeliveryService.Inbox inbox(@RequestParam(defaultValue = "0") @Min(0) int page) {
        return delivery.inbox(page);
    }

    @GetMapping("/vouchers")
    public CampaignDeliveryService.Page<CampaignDeliveryService.Voucher> vouchers(@RequestParam(defaultValue = "0") @Min(0) int page) {
        return delivery.vouchers(page);
    }

    @PostMapping("/vouchers/{id}/redeem")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void redeem(@PathVariable long id) {
        delivery.redeem(id);
    }
}
