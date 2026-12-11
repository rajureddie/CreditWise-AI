package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.AgentFailure;
import com.example.CreditWise_AI.campaign.agent.GeminiCampaignClient.GeminiUnavailable;
import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.Outcome;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.TemplateMode;
import com.example.CreditWise_AI.campaign.service.CampaignRunService.WorkflowApproval;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CampaignAgent {
    private final GeminiCampaignClient gemini;
    private final CampaignRunService campaigns;
    private final CampaignPreviewService previews;
    private final CustomerRepository customers;
    private final AgentActivity activity;

    CampaignAgent(GeminiCampaignClient gemini, CampaignRunService campaigns, CampaignPreviewService previews,
                  CustomerRepository customers, AgentActivity activity) {
        this.gemini = gemini;
        this.campaigns = campaigns;
        this.previews = previews;
        this.customers = customers;
        this.activity = activity;
    }

    public Configuration configuration() {
        return new Configuration(gemini.configured(), gemini.campaignModel(), gemini.campaignFallbackModel());
    }

    public Outcome run(YearMonth month) {
        return run(month, CampaignWorkflow.COMBINED);
    }

    Outcome run(YearMonth month, CampaignWorkflow type) {
        return run(month, type, false, null);
    }

    Outcome runDemo(YearMonth month, CampaignWorkflow type) {
        return run(month, type, true, null);
    }

    Outcome runApproved(WorkflowApproval approval) {
        return run(approval.month(), approval.preview().workflow(), false, approval);
    }

    private Outcome run(YearMonth month, CampaignWorkflow type, boolean demo, WorkflowApproval approval) {
        campaigns.validateRunMonth(month);
        String id = UUID.randomUUID().toString();
        Engine engine = Engine.PRIMARY;
        while (true) {
            var workflow = new Workflow(month, type, id, engine, demo, approval);
            try {
                return workflow.execute();
            } catch (GeminiUnavailable failure) {
                if (engine == Engine.JAVA) throw failure;
                engine = engine == Engine.PRIMARY && gemini.hasCampaignBackup() ? Engine.BACKUP : Engine.JAVA;
                String detail = engine == Engine.BACKUP
                        ? "Gemini is unavailable. Starting a new attempt with %s.".formatted(gemini.campaignFallbackModel())
                        : "Gemini is unavailable. Continuing in Java with the built-in email template.";
                workflow.record("orchestrator", "FALLBACK", detail);
            } catch (AgentFailure failure) {
                workflow.record("orchestrator", "FAILED", failure.getMessage());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, failure.getMessage());
            }
        }
    }

    private enum Engine { PRIMARY, BACKUP, JAVA }

    private class Workflow {
        private final YearMonth month;
        private final CampaignWorkflow type;
        private final String id;
        private final Engine engine;
        private final boolean demo;
        private final WorkflowApproval approval;
        private final GeminiCampaignClient.Conversation conversation;
        private final String mode;

        Workflow(YearMonth month, CampaignWorkflow type, String id, Engine engine, boolean demo, WorkflowApproval approval) {
            this.month = month;
            this.type = type;
            this.id = id;
            this.engine = engine;
            this.demo = demo;
            this.approval = approval;
            conversation = switch (engine) {
                case PRIMARY -> !gemini.configured() ? null : type == CampaignWorkflow.COMBINED ? gemini.start(month) : gemini.start(month, type);
                case BACKUP -> gemini.startBackup(month, type);
                case JAVA -> null;
            };
            mode = conversation == null ? "JAVA" : "GEMINI";
        }

        Outcome execute() {
            choose(EnumSet.of(CampaignTool.CHECK_STATUS));
            boolean previouslyRun = type == CampaignWorkflow.COMBINED ? campaigns.findRun(month).isPresent()
                    : campaigns.lastWorkflowRun(month, type).isPresent();
            respond(CampaignTool.CHECK_STATUS, Map.of("status", previouslyRun ? "ready_to_refresh" : "pending"),
                    previouslyRun ? "A saved run exists. Recheck eligibility and add missing outputs." : "The month is ready to run.");

            var remaining = switch (type) {
                case EMAIL -> EnumSet.of(CampaignTool.CHECK_BIRTHDAYS);
                case VOUCHER -> EnumSet.of(CampaignTool.CHECK_SPENDING);
                case COMBINED -> EnumSet.of(CampaignTool.CHECK_BIRTHDAYS, CampaignTool.CHECK_SPENDING);
            };
            var retried = EnumSet.noneOf(CampaignTool.class);
            while (!remaining.isEmpty()) {
                CampaignTool tool = choose(remaining);
                try {
                    check(tool);
                    remaining.remove(tool);
                } catch (TransientDataAccessException failure) {
                    if (!retried.add(tool)) {
                        record(tool.apiName, "FAILED", "The retry failed. The campaign was held.");
                        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                                "A campaign check failed twice. Try again once the database is available.");
                    }
                    record(tool.apiName, "RETRYABLE", "A temporary database error occurred. One retry is available.");
                    sendResult(tool, Map.of("status", "retryable"));
                }
            }

            CampaignTool execute = switch (type) {
                case EMAIL -> CampaignTool.SEND_BIRTHDAY_EMAILS;
                case VOUCHER -> CampaignTool.SEND_VOUCHERS;
                case COMBINED -> CampaignTool.RUN_CAMPAIGN;
            };
            choose(EnumSet.of(execute));
            Outcome result;
            try {
                result = runCampaign();
            } catch (GeminiUnavailable failure) {
                throw failure;
            } catch (RuntimeException failure) {
                record(execute.apiName, "FAILED", "The campaign could not be completed.");
                throw failure;
            }
            String detail = "%d new birthday messages, %d new reward messages, %d new vouchers.".formatted(
                    result.birthdayEmailsAdded(), result.rewardEmailsAdded(), result.vouchersAdded());
            if (conversation != null) {
                String usedModel = engine == Engine.BACKUP ? gemini.campaignFallbackModel() : gemini.campaignModel();
                if (usedModel != null) detail += " Model: " + usedModel + ".";
            }
            record(execute.apiName, result.alreadyCompleted() ? "SKIPPED" : "SUCCEEDED", detail);
            return result;
        }

        private Outcome runCampaign() {
            TemplateMode templateMode = switch (engine) {
                case PRIMARY -> TemplateMode.PRIMARY;
                case BACKUP -> TemplateMode.BACKUP;
                case JAVA -> TemplateMode.BUILT_IN;
            };
            if (demo) return campaigns.runDemo(month, type, templateMode);
            if (approval != null) return campaigns.runApproved(month, approval, templateMode);
            return switch (engine) {
                case PRIMARY -> type == CampaignWorkflow.COMBINED ? campaigns.run(month) : campaigns.run(month, type);
                case BACKUP -> campaigns.runWithBackupTemplates(month, type);
                case JAVA -> campaigns.runWithDefaultTemplates(month, type);
            };
        }

        private void check(CampaignTool tool) {
            if (tool == CampaignTool.CHECK_BIRTHDAYS) {
                long matches = customers.countBirthdays(month.getMonthValue());
                long recipients = customers.countBirthdayRecipients(month.getMonthValue());
                respond(tool, Map.of("matches", matches, "recipients", recipients),
                        "%d birthdays, %d eligible recipients.".formatted(matches, recipients));
                return;
            }
            var preview = previews.preview(month);
            respond(tool, Map.of("spendingMonth", preview.spendingMonth(), "low", preview.low(),
                            "mid", preview.mid(), "high", preview.high()),
                    "%s: %d low, %d mid, %d high.".formatted(preview.spendingMonth(), preview.low(), preview.mid(), preview.high()));
        }

        private CampaignTool choose(EnumSet<CampaignTool> allowed) {
            return conversation == null ? allowed.iterator().next() : conversation.choose(allowed.clone());
        }

        private void respond(CampaignTool tool, Map<String, ?> result, String detail) {
            record(tool.apiName, "SUCCEEDED", detail);
            sendResult(tool, result);
        }

        private void sendResult(CampaignTool tool, Map<String, ?> result) {
            if (conversation != null) {
                conversation.respond(tool, result);
            }
        }

        private void record(String action, String outcome, String detail) {
            if (demo) detail = "Demo · " + detail;
            if (type == CampaignWorkflow.COMBINED) activity.record(id, month, mode, action, outcome, detail);
            else activity.record(id, month, mode, action, outcome, detail, type);
        }
    }

    public record Configuration(boolean geminiEnabled, String model, String fallbackModel) {}
}
