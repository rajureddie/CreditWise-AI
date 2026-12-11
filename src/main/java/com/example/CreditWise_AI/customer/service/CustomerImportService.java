package com.example.CreditWise_AI.customer.service;

import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.customer.service.CustomerService.DuplicateCustomerException;
import com.example.CreditWise_AI.imports.CsvUpload;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongPredicate;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class CustomerImportService {
    public static final String TEMPLATE = "customer_reference,name,email,date_of_birth,birthday_emails,rewards_emails\r\n";
    private static final Set<String> REQUIRED = Set.of("customer_reference", "name", "email", "date_of_birth");
    private static final Set<String> OPTIONAL = Set.of("birthday_emails", "rewards_emails");

    private final CustomerService customerService;
    private final CustomerRepository repository;
    private final Validator validator;

    public CustomerImportService(CustomerService customerService, CustomerRepository repository, Validator validator) {
        this.customerService = customerService;
        this.repository = repository;
        this.validator = validator;
    }

    public ImportResult process(MultipartFile file, boolean confirm) {
        return process(file, confirm, row -> true);
    }

    public ImportResult process(InputStreamSource file, boolean confirm, LongPredicate approved) {
        List<ParsedRow> parsedRows = CsvUpload.read(file, REQUIRED, OPTIONAL).stream().map(this::parse).toList();
        List<String> references = parsedRows.stream().filter(row -> row.customer() != null)
                .map(row -> row.customer().normalizedReference()).distinct().toList();
        var existingReferences = new HashSet<>(references.isEmpty() ? List.of() :
                repository.findExistingReferences(references));
        var seenReferences = new HashSet<String>();
        var rows = new ArrayList<ImportRow>(parsedRows.size());

        for (ParsedRow parsed : parsedRows) {
            rows.add(evaluate(parsed, existingReferences, seenReferences, confirm, approved));
        }

        int ready = count(rows, Status.READY);
        int added = count(rows, Status.ADDED);
        int duplicates = count(rows, Status.DUPLICATE);
        return new ImportResult(rows.size(), ready, added, duplicates, count(rows, Status.INVALID), rows);
    }

    private ImportRow evaluate(ParsedRow row, Set<String> existing, Set<String> seen, boolean confirm, LongPredicate approved) {
        if (row.customer() == null) {
            return row.result(Status.INVALID, row.issue());
        }
        String reference = row.customer().normalizedReference();
        if (existing.contains(reference)) {
            return row.result(Status.DUPLICATE, "Customer reference already exists.");
        }
        if (seen.contains(reference)) {
            return row.result(Status.DUPLICATE, "Customer reference appears earlier in this file.");
        }
        if (confirm && !approved.test(row.row())) {
            return row.result(Status.SKIPPED, "This row was not ready when you reviewed the file.");
        }
        seen.add(reference);
        if (!confirm) {
            return row.result(Status.READY, "");
        }
        try {
            customerService.create(row.customer());
            return row.result(Status.ADDED, "");
        } catch (DuplicateCustomerException exception) {
            return row.result(Status.DUPLICATE, "Customer reference already exists.");
        }
    }

    private ParsedRow parse(CsvUpload.Row record) {
        long number = record.number();
        String reference = record.field("customer_reference");
        String name = record.field("name");
        if (!record.hasExpectedColumnCount()) {
            return new ParsedRow(number, reference, name, null, "Row has a different number of columns than the header.");
        }

        var issues = new ArrayList<String>();
        String rawDate = record.field("date_of_birth");
        LocalDate birthDate = null;
        try {
            if (!rawDate.isEmpty()) {
                birthDate = LocalDate.parse(rawDate);
            }
        } catch (DateTimeParseException exception) {
            issues.add("Use YYYY-MM-DD for date of birth.");
        }
        var details = new CustomerDetails(name, record.field("email"), birthDate,
                preference(record.field("birthday_emails"), "birthday_emails", issues),
                preference(record.field("rewards_emails"), "rewards_emails", issues));
        var customer = new NewCustomer(reference, details);
        validator.validate(customer).stream()
                .filter(violation -> !(violation.getPropertyPath().toString().equals("details.dateOfBirth")
                        && !rawDate.isEmpty() && violation.getInvalidValue() == null))
                .map(ConstraintViolation::getMessage).sorted().forEach(issues::add);
        return issues.isEmpty() ? new ParsedRow(number, customer.normalizedReference(), name, customer, "") :
                new ParsedRow(number, reference, name, null, String.join(" ", issues));
    }

    private boolean preference(String value, String column, List<String> issues) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false", "" -> false;
            default -> {
                issues.add("Use true or false for " + column + ".");
                yield false;
            }
        };
    }

    private int count(List<ImportRow> rows, Status status) {
        return (int) rows.stream().filter(row -> row.status() == status).count();
    }

    public enum Status { READY, ADDED, DUPLICATE, INVALID, SKIPPED }

    private record ParsedRow(long row, String customerReference, String name, NewCustomer customer, String issue) {
        ImportRow result(Status status, String reason) {
            return new ImportRow(row, customerReference, name, status, reason);
        }
    }

    public record ImportRow(long row, String customerReference, String name, Status status, String reason) {}

    public record ImportResult(int total, int ready, int added, int duplicates, int invalid, List<ImportRow> rows) {}
}
