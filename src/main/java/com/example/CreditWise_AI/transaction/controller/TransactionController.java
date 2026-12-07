package com.example.CreditWise_AI.transaction.controller;

import com.example.CreditWise_AI.transaction.model.CardTransaction;
import com.example.CreditWise_AI.transaction.model.NewTransaction;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository.TransactionRow;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final TransactionRepository transactions;
    private final TransactionService imports;

    public TransactionController(TransactionRepository transactions, TransactionService imports) {
        this.transactions = transactions;
        this.imports = imports;
    }

    @GetMapping
    public TransactionPage search(@RequestParam(defaultValue = "") @Size(max = 120) String q,
                                  @RequestParam(defaultValue = "0") @Min(0) int page,
                                  @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        var results = transactions.search(q.strip(), PageRequest.of(page, size)).map(TransactionView::from);
        return new TransactionPage(results.getContent(), results.getNumber(), results.getTotalElements(), results.getTotalPages());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionView create(@RequestBody NewTransaction input) {
        return TransactionView.from(imports.create(input));
    }

    @GetMapping(value = "/imports/template", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> template() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=transactions-template.csv")
                .body(TransactionService.TEMPLATE);
    }

    @PostMapping(value = "/imports/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TransactionService.Result preview(@RequestParam("file") MultipartFile file) {
        return imports.importFile(file, false);
    }

    @PostMapping(value = "/imports/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TransactionService.Result confirm(@RequestParam("file") MultipartFile file) {
        return imports.importFile(file, true);
    }

    public record TransactionPage(List<TransactionView> transactions, int page, long total, int pages) {}

    public record TransactionView(long id, String transactionReference, String customerReference, String customerName,
                                  LocalDate transactionDate, BigDecimal amount) {
        static TransactionView from(TransactionRow transaction) {
            return new TransactionView(transaction.getId(), transaction.getTransactionReference(),
                    transaction.getCustomerReference(), transaction.getCustomerName(), transaction.getTransactionDate(),
                    transaction.getAmount());
        }

        static TransactionView from(CardTransaction transaction) {
            var customer = transaction.getCustomer();
            return new TransactionView(transaction.getId(), transaction.getTransactionReference(),
                    customer.getCustomerReference(), customer.getName(), transaction.getTransactionDate(),
                    transaction.getAmount());
        }
    }
}
