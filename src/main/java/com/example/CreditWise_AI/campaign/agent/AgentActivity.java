package com.example.CreditWise_AI.campaign.agent;

import com.example.CreditWise_AI.campaign.CampaignWorkflow;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AgentActivity {
    private final JdbcClient sql;

    public AgentActivity(JdbcClient sql) {
        this.sql = sql;
    }

    void record(String attempt, YearMonth month, String mode, String action, String outcome, String detail) {
        record(attempt, month, mode, action, outcome, detail, CampaignWorkflow.COMBINED);
    }

    void record(String attempt, YearMonth month, String mode, String action, String outcome, String detail, CampaignWorkflow workflow) {
        sql.sql("""
                insert into agent_activity (attempt_id, campaign_month, recorded_at, execution_mode, action_name, outcome, detail, workflow)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """).params(attempt, month.toString(), Instant.now().toEpochMilli(), mode, action, outcome, detail, workflow.name()).update();
    }

    public List<Event> recent() {
        return sql.sql("select * from agent_activity order by id desc limit 100")
                .query((row, index) -> new Event(row.getLong("id"), row.getString("attempt_id"), row.getString("campaign_month"),
                        Instant.ofEpochMilli(row.getLong("recorded_at")), row.getString("execution_mode"),
                        row.getString("action_name"), row.getString("outcome"), row.getString("detail"),
                        CampaignWorkflow.valueOf(row.getString("workflow")))).list();
    }

    public record Event(long id, String attemptId, String campaignMonth, Instant recordedAt, String mode, String action,
                        String outcome, String detail, CampaignWorkflow workflow) {}
}
