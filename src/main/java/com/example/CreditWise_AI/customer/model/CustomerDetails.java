package com.example.CreditWise_AI.customer.model;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record CustomerDetails(
        @NotBlank(message = "Enter a name.")
        @Size(max = 120, message = "Use at most 120 characters for the name.") String name,
        @NotBlank(message = "Enter an email address.")
        @Email(message = "Enter a valid email address.")
        @Size(max = 254, message = "Use at most 254 characters for the email.") String email,
        @NotNull(message = "Enter a date of birth.")
        @PastOrPresent(message = "Date of birth cannot be in the future.") LocalDate dateOfBirth,
        Boolean birthdayEmails,
        Boolean rewardsEmails) {
    public CustomerDetails {
        name = name == null ? null : name.strip();
        email = email == null ? null : email.strip();
        birthdayEmails = Boolean.TRUE.equals(birthdayEmails);
        rewardsEmails = Boolean.TRUE.equals(rewardsEmails);
    }

    @AssertTrue(message = "Date of birth must be in the year 1000 or later.")
    public boolean isBirthDateSupported() {
        return dateOfBirth == null || dateOfBirth.getYear() >= 1000;
    }
}
