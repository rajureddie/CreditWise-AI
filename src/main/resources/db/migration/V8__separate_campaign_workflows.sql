ALTER TABLE agent_activity ADD COLUMN workflow VARCHAR(10) NOT NULL DEFAULT 'COMBINED';

CREATE TABLE campaign_workflow_runs (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    campaign_month CHAR(7) NOT NULL,
    workflow VARCHAR(10) NOT NULL,
    completed_at BIGINT NOT NULL,
    birthday_emails INT NOT NULL,
    reward_emails INT NOT NULL,
    vouchers INT NOT NULL,
    FOREIGN KEY (campaign_month) REFERENCES campaign_runs (campaign_month)
);

CREATE INDEX idx_workflow_runs_month_type ON campaign_workflow_runs (campaign_month, workflow, id);
