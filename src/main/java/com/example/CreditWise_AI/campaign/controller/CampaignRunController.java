package com.example.CreditWise_AI.campaign.controller;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.AgentActivity;
import com.example.CreditWise_AI.campaign.agent.CampaignAgent;
import com.example.CreditWise_AI.campaign.service.CampaignDeliveryService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Run;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/campaigns")
public class CampaignRunController {
    private final CampaignRunService campaigns;
    private final CampaignDeliveryService delivery;
    private final CampaignAgent agent;
    private final AgentActivity activity;

    public CampaignRunController(CampaignRunService campaigns, CampaignDeliveryService delivery,
                                 CampaignAgent agent, AgentActivity activity) {
        this.campaigns = campaigns;
        this.delivery = delivery;
        this.agent = agent;
        this.activity = activity;
    }

    @GetMapping("/runs")
    public List<Run> history() {
        return campaigns.history();
    }

    @PostMapping("/runs")
    public CampaignRunService.Outcome run(@RequestParam String month) {
        return agent.run(CampaignCalendar.parseMonth(month));
    }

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
