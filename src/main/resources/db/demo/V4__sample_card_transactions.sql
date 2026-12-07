INSERT INTO card_transactions (transaction_reference, customer_id, transaction_date, amount)
SELECT 'DEMO-TX-001', id, '2026-01-05', 2800.00 FROM customers WHERE customer_reference = 'CW-1002';
INSERT INTO card_transactions (transaction_reference, customer_id, transaction_date, amount)
SELECT 'DEMO-TX-002', id, '2026-01-22', 2200.00 FROM customers WHERE customer_reference = 'CW-1002';
INSERT INTO card_transactions (transaction_reference, customer_id, transaction_date, amount)
SELECT 'DEMO-TX-003', id, '2026-01-10', 2500.00 FROM customers WHERE customer_reference = 'CW-1006';
INSERT INTO card_transactions (transaction_reference, customer_id, transaction_date, amount)
SELECT 'DEMO-TX-004', id, '2026-01-18', 700.00 FROM customers WHERE customer_reference = 'CW-1003';
