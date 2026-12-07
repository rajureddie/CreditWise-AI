CREATE TABLE campaign_runs (
    campaign_month CHAR(7) PRIMARY KEY,
    spending_month CHAR(7) NOT NULL,
    completed_at BIGINT NOT NULL,
    customer_count BIGINT NOT NULL,
    birthday_count BIGINT NOT NULL,
    voucher_count BIGINT NOT NULL,
    reward_email_count BIGINT NOT NULL
);

CREATE TABLE campaign_spending (
    campaign_month CHAR(7) NOT NULL,
    customer_id BIGINT NOT NULL,
    spending DECIMAL(24, 2) NOT NULL,
    tier VARCHAR(8) NOT NULL,
    PRIMARY KEY (campaign_month, customer_id),
    FOREIGN KEY (campaign_month) REFERENCES campaign_runs (campaign_month),
    FOREIGN KEY (customer_id) REFERENCES customers (id)
);

CREATE TABLE campaign_vouchers (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    campaign_month CHAR(7) NOT NULL,
    customer_id BIGINT NOT NULL,
    code VARCHAR(40) NOT NULL UNIQUE,
    amount DECIMAL(14, 2) NOT NULL,
    expires_on DATE NOT NULL,
    redeemed_at BIGINT,
    UNIQUE (campaign_month, customer_id),
    FOREIGN KEY (campaign_month) REFERENCES campaign_runs (campaign_month),
    FOREIGN KEY (customer_id) REFERENCES customers (id)
);

CREATE TABLE campaign_mail (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    campaign_month CHAR(7) NOT NULL,
    customer_id BIGINT NOT NULL,
    message_kind VARCHAR(10) NOT NULL,
    recipient VARCHAR(254) NOT NULL,
    subject VARCHAR(160) NOT NULL,
    message_body TEXT NOT NULL,
    delivered_at BIGINT,
    UNIQUE (campaign_month, customer_id, message_kind),
    FOREIGN KEY (campaign_month) REFERENCES campaign_runs (campaign_month),
    FOREIGN KEY (customer_id) REFERENCES customers (id)
);
