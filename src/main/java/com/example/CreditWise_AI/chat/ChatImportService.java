package com.example.CreditWise_AI.chat;

import com.example.CreditWise_AI.chat.ChatActionService.ActionResult;
import com.example.CreditWise_AI.chat.ChatActionService.Field;
import com.example.CreditWise_AI.chat.ChatActionService.Pending;
import com.example.CreditWise_AI.customer.service.CustomerImportService;
import com.example.CreditWise_AI.transaction.service.TransactionService;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamSource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class ChatImportService {
    private final CustomerImportService customers;
    private final TransactionService transactions;

    ChatImportService(CustomerImportService customers, TransactionService transactions) {
        this.customers = customers;
        this.transactions = transactions;
    }

    Preview preview(String resource, MultipartFile file) {
        if (!"customers".equals(resource) && !"transactions".equals(resource)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Choose a customer or transaction CSV.");
        }
        var report = report(resource, file.getOriginalFilename(), read(resource, file, false, row -> true));
        if (report.ready() == 0) return new Preview(report, null);

        ByteArrayResource copy;
        try {
            copy = new ByteArrayResource(file.getBytes());
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This CSV could not be read. Select it again.");
        }
        var approved = report.rows().stream().filter(row -> "READY".equals(row.status())).map(ImportRow::row)
                .collect(Collectors.toUnmodifiableSet());
        var review = new Pending("Import " + resource, "Ready rows will be checked again before CreditWise adds them.",
                List.of(new Field("File", report.fileName()), new Field("Ready to add", Integer.toString(report.ready()))),
                List.of(), selected -> {
                    var result = report(resource, report.fileName(), read(resource, copy, true, approved::contains));
                    return new ActionResult("Import complete. Added %d of %d rows. %d skipped."
                            .formatted(result.added(), result.total(), result.total() - result.added()), result);
                }, Instant.now());
        return new Preview(report, review);
    }

    private List<ImportRow> read(String resource, InputStreamSource file, boolean confirm, LongPredicate approved) {
        if ("customers".equals(resource)) {
            return customers.process(file, confirm, approved).rows().stream().map(row ->
                    new ImportRow(row.row(), row.customerReference(), row.status().name(), row.reason())).toList();
        }
        return transactions.importFile(file, confirm, approved).rows().stream().map(row ->
                new ImportRow(row.row(), row.transactionReference(), row.status().name(), row.reason())).toList();
    }

    private ImportReport report(String resource, String filename, List<ImportRow> rows) {
        String name = filename == null || filename.isBlank() ? "Import.csv" : filename.replaceFirst("^.*[/\\\\]", "");
        return new ImportReport(resource, name, rows.size(), count(rows, "READY"), count(rows, "ADDED"),
                count(rows, "DUPLICATE"), count(rows, "INVALID"), count(rows, "SKIPPED"), rows);
    }

    private int count(List<ImportRow> rows, String status) {
        return (int) rows.stream().filter(row -> status.equals(row.status())).count();
    }

    record Preview(ImportReport report, Pending action) {}
    public record ImportRow(long row, String reference, String status, String reason) {}
    public record ImportReport(String resource, String fileName, int total, int ready, int added, int duplicates,
                               int invalid, int skipped, List<ImportRow> rows) {}
}
