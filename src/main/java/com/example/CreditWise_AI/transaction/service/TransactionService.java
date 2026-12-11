package com.example.CreditWise_AI.transaction.service;

import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.imports.CsvUpload;
import com.example.CreditWise_AI.transaction.model.CardTransaction;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import org.springframework.core.io.InputStreamSource;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransactionService {
    public static final String TEMPLATE = "transaction_reference,customer_reference,transaction_date,amount\r\n";
    private static final Set<String> COLUMNS = Set.of("transaction_reference", "customer_reference", "transaction_date", "amount");
    private static final Pattern REFERENCE = Pattern.compile(NewCustomer.REFERENCE_PATTERN);
    private static final Pattern MONEY = Pattern.compile("-?\\d{1,12}(\\.\\d{1,2})?");

    private final TransactionRepository transactions;
    private final CustomerRepository customers;

    public TransactionService(TransactionRepository transactions, CustomerRepository customers) {
        this.transactions = transactions;
        this.customers = customers;
    }

    public CardTransaction create(NewTransaction input) {
        Parsed entry = validated(input);
        return save(entry, findCustomer(entry.customerReference()));
    }

    public Details reviewCreation(NewTransaction input) {
        Parsed entry = validated(input);
        findCustomer(entry.customerReference());
        if (transactions.existsByTransactionReference(entry.reference())) {
            throw new DuplicateTransactionException();
        }
        return details(entry);
    }

    @Transactional(readOnly = true)
    public Change reviewUpdate(NewTransaction input) {
        String reference = clean(input.transactionReference()).toUpperCase(Locale.ROOT);
        if (!REFERENCE.matcher(reference).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the existing transaction reference.");
        }
        Details before = details(transactions.findByTransactionReference(reference)
                .orElseThrow(TransactionService::transactionNotFound));
        Parsed entry = validated(new NewTransaction(
                input.customerReference() == null ? before.customerReference() : input.customerReference(), reference,
                input.transactionDate() == null ? before.date().toString() : input.transactionDate(),
                input.amount() == null ? before.amount().toPlainString() : input.amount()));
        findCustomer(entry.customerReference());
        Details after = details(entry);
        if (before.equals(after)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a new amount, date, or customer reference.");
        }
        return new Change(before, after);
    }

    @Transactional
    public void update(Change change) {
        CardTransaction transaction = transactions.findForUpdate(change.before().reference())
                .orElseThrow(TransactionService::transactionNotFound);
        if (!details(transaction).equals(change.before())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The transaction changed. Ask Chat to review it again.");
        }
        Details after = change.after();
        transaction.update(findCustomer(after.customerReference()), after.date(), after.amount());
    }

    private Parsed validated(NewTransaction input) {
        Parsed entry = parse(0, input);
        if (!entry.reason().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, entry.reason());
        }
        return entry;
    }

    private Customer findCustomer(String reference) {
        return customers.findByCustomerReference(reference)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Customer reference was not found."));
    }

    private static ResponseStatusException transactionNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction reference was not found.");
    }

    private Details details(CardTransaction transaction) {
        return new Details(transaction.getTransactionReference(), transaction.getCustomer().getCustomerReference(),
                transaction.getTransactionDate(), transaction.getAmount().setScale(2));
    }

    private Details details(Parsed entry) {
        return new Details(entry.reference(), entry.customerReference(), entry.date(), entry.amount().setScale(2));
    }

    public Result importFile(MultipartFile file, boolean confirm) {
        return importFile(file, confirm, row -> true);
    }

    public Result importFile(InputStreamSource file, boolean confirm, LongPredicate approved) {
        var parsed = CsvUpload.read(file, COLUMNS, Set.of()).stream().map(this::parse).toList();
        var valid = parsed.stream().filter(row -> row.reason().isEmpty()).toList();
        var customerReferences = valid.stream().map(Parsed::customerReference).distinct().toList();
        var transactionReferences = valid.stream().map(Parsed::reference).distinct().toList();
        Map<String, Customer> matched = customerReferences.isEmpty() ? Map.of() :
                customers.findByCustomerReferenceIn(customerReferences).stream()
                        .collect(Collectors.toMap(Customer::getCustomerReference, Function.identity()));
        var existing = transactionReferences.isEmpty() ? Set.<String>of() :
                new HashSet<>(transactions.findExistingReferences(transactionReferences));
        var seen = new HashSet<String>();
        var rows = new ArrayList<Row>(parsed.size());
        for (Parsed entry : parsed) {
            rows.add(evaluate(entry, matched, existing, seen, confirm, approved));
        }
        int ready = count(rows, Status.READY);
        int added = count(rows, Status.ADDED);
        int duplicates = count(rows, Status.DUPLICATE);
        return new Result(rows.size(), ready, added, duplicates, count(rows, Status.INVALID), rows);
    }

    private Row evaluate(Parsed entry, Map<String, Customer> matched, Set<String> existing, Set<String> seen, boolean confirm, LongPredicate approved) {
        if (!entry.reason().isEmpty()) {
            return entry.result(Status.INVALID, entry.reason());
        }
        Customer customer = matched.get(entry.customerReference());
        if (customer == null) {
            return entry.result(Status.INVALID, "Customer reference was not found.");
        }
        if (existing.contains(entry.reference())) {
            return entry.result(Status.DUPLICATE, "Transaction reference already exists.");
        }
        if (seen.contains(entry.reference())) {
            return entry.result(Status.DUPLICATE, "Transaction reference appears earlier in this file.");
        }
        if (confirm && !approved.test(entry.number())) {
            return entry.result(Status.SKIPPED, "This row was not ready when you reviewed the file.");
        }
        seen.add(entry.reference());
        if (!confirm) {
            return entry.result(Status.READY, "");
        }
        try {
            save(entry, customer);
            return entry.result(Status.ADDED, "");
        } catch (DuplicateTransactionException exception) {
            return entry.result(Status.DUPLICATE, exception.getReason());
        }
    }

    private CardTransaction save(Parsed entry, Customer customer) {
        try {
            return transactions.saveAndFlush(new CardTransaction(entry.reference(), customer, entry.date(), entry.amount()));
        } catch (DataIntegrityViolationException exception) {
            if (transactions.existsByTransactionReference(entry.reference())) {
                throw new DuplicateTransactionException();
            }
            throw exception;
        }
    }

    private Parsed parse(CsvUpload.Row row) {
        String reference = row.field("transaction_reference").toUpperCase(Locale.ROOT);
        String customer = row.field("customer_reference").toUpperCase(Locale.ROOT);
        if (!row.hasExpectedColumnCount()) {
            return new Parsed(row.number(), reference, customer, null, null, "Row has a different number of columns than the header.");
        }
        return parse(row.number(), new NewTransaction(customer, reference, row.field("transaction_date"), row.field("amount")));
    }

    private Parsed parse(long row, NewTransaction input) {
        String reference = clean(input.transactionReference()).toUpperCase(Locale.ROOT);
        String customer = clean(input.customerReference()).toUpperCase(Locale.ROOT);
        var issues = new ArrayList<String>();
        if (!REFERENCE.matcher(reference).matches()) {
            issues.add("Enter a valid transaction reference of up to 40 characters.");
        }
        if (!REFERENCE.matcher(customer).matches()) {
            issues.add("Enter a valid customer reference.");
        }
        LocalDate date = date(clean(input.transactionDate()));
        if (date == null) {
            issues.add("Enter a transaction date in YYYY-MM-DD format.");
        }
        String amount = clean(input.amount());
        BigDecimal value = null;
        if (MONEY.matcher(amount).matches()) {
            value = new BigDecimal(amount);
        } else {
            issues.add("Enter an INR amount up to 12 digits with at most 2 decimal places.");
        }
        return new Parsed(row, reference, customer, date, value, String.join(" ", issues));
    }

    private String clean(String input) {
        return input == null ? "" : input.strip();
    }

    private LocalDate date(String text) {
        if (text.length() != 10) {
            return null;
        }
        try {
            LocalDate parsed = LocalDate.parse(text);
            return parsed.getYear() >= 1000 ? parsed : null;
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    private int count(List<Row> rows, Status status) {
        return (int) rows.stream().filter(row -> row.status() == status).count();
    }

    public enum Status { READY, ADDED, DUPLICATE, INVALID, SKIPPED }

    private static class DuplicateTransactionException extends ResponseStatusException {
        DuplicateTransactionException() {
            super(HttpStatus.CONFLICT, "Transaction reference already exists.");
        }
    }

    private record Parsed(long number, String reference, String customerReference, LocalDate date, BigDecimal amount,
                          String reason) {
        Row result(Status status, String detail) {
            return new Row(number, reference, customerReference, status, detail);
        }
    }

    public record Row(long row, String transactionReference, String customerReference, Status status, String reason) {}

    public record Result(int total, int ready, int added, int duplicates, int invalid, List<Row> rows) {}

    public record Details(String reference, String customerReference, LocalDate date, BigDecimal amount) {
        public NewTransaction input() {
            return new NewTransaction(customerReference, reference, date.toString(), amount.toPlainString());
        }
    }

    public record Change(Details before, Details after) {}
}
