package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Outcome;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.WorkflowApproval;
import java.time.YearMonth;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CampaignCoordinator {
    private static final Logger LOGGER = LoggerFactory.getLogger(CampaignCoordinator.class);
    private final CampaignRunService campaigns;
    private final CampaignAgent agent;

    CampaignCoordinator(CampaignRunService campaigns, CampaignAgent agent) {
        this.campaigns = campaigns;
        this.agent = agent;
    }

    public List<WorkflowApproval> plan(YearMonth month) {
        return campaigns.coordinatedPreviews(month);
    }

    public List<StepResult> execute(List<WorkflowApproval> approvedSteps) {
        return approvedSteps.stream().map(this::executeStep).toList();
    }

    private StepResult executeStep(WorkflowApproval step) {
        CampaignWorkflow workflow = step.preview().workflow();
        if (step.targets().isEmpty()) {
            return new StepResult(workflow, null, "No new work in this review.");
        }
        try {
            return new StepResult(workflow, agent.runApproved(step), null);
        } catch (ResponseStatusException failure) {
            return new StepResult(workflow, null, "Needs attention. " + failure.getReason());
        } catch (RuntimeException failure) {
            LOGGER.error("Campaign {} workflow {} did not complete.", step.month(), workflow, failure);
            return new StepResult(workflow, null, "Needs attention. Check Agent activity and prepare a retry.");
        }
    }

    public record StepResult(CampaignWorkflow workflow, Outcome outcome, String status) {}
}
