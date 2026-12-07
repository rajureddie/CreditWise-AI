ALTER TABLE campaign_mail ADD COLUMN delivery_state VARCHAR(24);
ALTER TABLE campaign_mail ADD COLUMN delivery_attempted_at BIGINT;
