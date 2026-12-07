package com.example.CreditWise_AI.customer.model;

import java.time.LocalDate;

public record CustomerView(long id, String customerReference, String name, String email, LocalDate dateOfBirth,
                           boolean birthdayEmails, boolean rewardsEmails) {
    public static CustomerView from(Customer customer) {
        return new CustomerView(customer.getId(), customer.getCustomerReference(), customer.getName(),
                customer.getEmail(), customer.getDateOfBirth(), customer.isBirthdayEmails(), customer.isRewardsEmails());
    }
}
