package com.example.CreditWise_AI.customer.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;

public record NewCustomer(
        @NotBlank(message = "Enter a customer reference.")
        @Pattern(regexp = NewCustomer.REFERENCE_PATTERN,
                message = "Use up to 40 letters, digits, dots, underscores or hyphens, starting with a letter or digit.")
        String customerReference,
        @NotNull @Valid CustomerDetails details) {
    public static final String REFERENCE_PATTERN = "[A-Za-z0-9][A-Za-z0-9._-]{0,39}";
    public NewCustomer {
        customerReference = customerReference == null ? null : customerReference.strip();
    }

    public String normalizedReference() {
        return customerReference.toUpperCase(Locale.ROOT);
    }
}
