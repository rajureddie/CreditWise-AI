package com.example.CreditWise_AI.customer.controller;

import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.CustomerView;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.service.CustomerImportService;
import com.example.CreditWise_AI.customer.service.CustomerImportService.ImportResult;
import com.example.CreditWise_AI.customer.service.CustomerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {
    private final CustomerService customers;
    private final CustomerImportService imports;

    public CustomerController(CustomerService customers, CustomerImportService imports) {
        this.customers = customers;
        this.imports = imports;
    }

    @GetMapping
    public CustomerPage search(@RequestParam(defaultValue = "") @Size(max = 254) String q,
                               @RequestParam(defaultValue = "0") @Min(0) int page,
                               @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        var result = customers.search(q, page, size);
        return new CustomerPage(result.getContent(), result.getNumber(), result.getTotalElements(), result.getTotalPages());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CustomerView add(@Valid @RequestBody NewCustomer customer) {
        return customers.create(customer);
    }

    @PutMapping("/{id}")
    public CustomerView edit(@PathVariable long id, @Valid @RequestBody CustomerDetails details) {
        return customers.update(id, details);
    }

    @GetMapping(value = "/imports/template", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> template() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=customers-template.csv")
                .body(CustomerImportService.TEMPLATE);
    }

    @PostMapping(value = "/imports/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResult preview(@RequestParam("file") MultipartFile file) {
        return imports.process(file, false);
    }

    @PostMapping(value = "/imports/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResult confirm(@RequestParam("file") MultipartFile file) {
        return imports.process(file, true);
    }

    public record CustomerPage(List<CustomerView> customers, int page, long total, int pages) {}
}
