package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Outcome;
import java.time.YearMonth;
import org.springframework.stereotype.Service;

@Service
public class BirthdayEmailAgent {
    private final CampaignAgent coordinator;

    BirthdayEmailAgent(CampaignAgent coordinator) {
        this.coordinator = coordinator;
    }

    public Outcome run(YearMonth month) {
        return coordinator.run(month, CampaignWorkflow.EMAIL);
    }

    public Outcome runDemo(YearMonth month) {
        return coordinator.runDemo(month, CampaignWorkflow.EMAIL);
    }
}
