CREATE TABLE card_transactions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    transaction_reference VARCHAR(40) NOT NULL,
    customer_id BIGINT NOT NULL,
    transaction_date DATE NOT NULL,
    amount DECIMAL(14, 2) NOT NULL,
    CONSTRAINT uq_transactions_reference UNIQUE (transaction_reference),
    CONSTRAINT fk_transactions_customer FOREIGN KEY (customer_id) REFERENCES customers (id)
);

CREATE INDEX ix_transactions_date_customer ON card_transactions (transaction_date, customer_id);
