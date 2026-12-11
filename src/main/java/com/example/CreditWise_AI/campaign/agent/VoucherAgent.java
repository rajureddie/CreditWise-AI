package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Outcome;
import java.time.YearMonth;
import org.springframework.stereotype.Service;

@Service
public class VoucherAgent {
    private final CampaignAgent coordinator;

    VoucherAgent(CampaignAgent coordinator) {
        this.coordinator = coordinator;
    }

    public Outcome run(YearMonth month) {
        return coordinator.run(month, CampaignWorkflow.VOUCHER);
    }

    public Outcome runDemo(YearMonth month) {
        return coordinator.runDemo(month, CampaignWorkflow.VOUCHER);
    }
}
