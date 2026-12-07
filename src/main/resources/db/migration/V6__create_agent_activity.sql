CREATE TABLE agent_activity (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    attempt_id CHAR(36) NOT NULL,
    campaign_month CHAR(7) NOT NULL,
    recorded_at BIGINT NOT NULL,
    execution_mode VARCHAR(12) NOT NULL,
    action_name VARCHAR(40) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    detail VARCHAR(240) NOT NULL
);
