package com.example.CreditWise_AI.customer.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

@Entity
@Table(name = "customers")
public class Customer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_reference", nullable = false, length = 40)
    private String customerReference;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Column(name = "birthday_emails", nullable = false)
    private boolean birthdayEmails;

    @Column(name = "rewards_emails", nullable = false)
    private boolean rewardsEmails;

    protected Customer() {
    }

    public Customer(String customerReference, String name, String email, LocalDate dateOfBirth,
                    boolean birthdayEmails, boolean rewardsEmails) {
        this.customerReference = customerReference;
        update(name, email, dateOfBirth, birthdayEmails, rewardsEmails);
    }

    public void update(String name, String email, LocalDate dateOfBirth, boolean birthdayEmails,
                       boolean rewardsEmails) {
        this.name = name;
        this.email = email;
        this.dateOfBirth = dateOfBirth;
        this.birthdayEmails = birthdayEmails;
        this.rewardsEmails = rewardsEmails;
    }

    public Long getId() { return id; }
    public String getCustomerReference() { return customerReference; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public LocalDate getDateOfBirth() { return dateOfBirth; }
    public boolean isBirthdayEmails() { return birthdayEmails; }
    public boolean isRewardsEmails() { return rewardsEmails; }
}
