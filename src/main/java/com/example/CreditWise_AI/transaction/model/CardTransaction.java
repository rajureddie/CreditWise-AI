package com.example.CreditWise_AI.transaction.model;

import com.example.CreditWise_AI.customer.model.Customer;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "card_transactions")
public class CardTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String transactionReference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @Column(nullable = false)
    private LocalDate transactionDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    protected CardTransaction() {}

    public CardTransaction(String transactionReference, Customer customer, LocalDate transactionDate, BigDecimal amount) {
        this.transactionReference = transactionReference;
        update(customer, transactionDate, amount);
    }

    public void update(Customer customer, LocalDate transactionDate, BigDecimal amount) {
        this.customer = customer;
        this.transactionDate = transactionDate;
        this.amount = amount;
    }

    public Long getId() { return id; }
    public String getTransactionReference() { return transactionReference; }
    public Customer getCustomer() { return customer; }
    public LocalDate getTransactionDate() { return transactionDate; }
    public BigDecimal getAmount() { return amount; }
}
