CREATE TABLE customers (
    id BIGINT NOT NULL AUTO_INCREMENT,
    customer_reference VARCHAR(40) NOT NULL,
    name VARCHAR(120) NOT NULL,
    email VARCHAR(254) NOT NULL,
    date_of_birth DATE NOT NULL,
    birthday_emails BOOLEAN NOT NULL DEFAULT FALSE,
    rewards_emails BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT uq_customers_reference UNIQUE (customer_reference)
);
