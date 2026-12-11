package com.example.CreditWise_AI.customer.service;

import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.model.CustomerDetails;
import com.example.CreditWise_AI.customer.model.CustomerView;
import com.example.CreditWise_AI.customer.model.NewCustomer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CustomerService {
    private final CustomerRepository repository;

    public CustomerService(CustomerRepository repository) {
        this.repository = repository;
    }

    public Page<CustomerView> search(String query, int page, int size) {
        var pageable = PageRequest.of(page, size, Sort.by("name", "id"));
        String term = query.strip();
        Page<Customer> customers = term.isEmpty() ? repository.findAll(pageable) : repository
                .findByNameContainingIgnoreCaseOrEmailContainingIgnoreCaseOrCustomerReferenceContainingIgnoreCase(
                        term, term, term, pageable);
        return customers.map(CustomerView::from);
    }

    public CustomerView create(NewCustomer input) {
        String reference = input.normalizedReference();
        CustomerDetails details = input.details();
        try {
            return CustomerView.from(repository.saveAndFlush(new Customer(reference, details.name(), details.email(),
                    details.dateOfBirth(), details.birthdayEmails(), details.rewardsEmails())));
        } catch (DataIntegrityViolationException exception) {
            if (repository.existsByCustomerReference(reference)) {
                throw new DuplicateCustomerException();
            }
            throw exception;
        }
    }

    @Transactional
    public CustomerView update(long id, CustomerDetails details) {
        return applyUpdate(forUpdate(id), details);
    }

    @Transactional
    public CustomerView confirmUpdate(CustomerView reviewed, CustomerDetails details) {
        Customer customer = forUpdate(reviewed.id());
        if (!CustomerView.from(customer).equals(reviewed)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This customer changed after review. Ask Chat to prepare the edit again.");
        }
        return applyUpdate(customer, details);
    }

    private Customer forUpdate(long id) {
        return repository.findForUpdate(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found."));
    }

    private CustomerView applyUpdate(Customer customer, CustomerDetails details) {
        customer.update(details.name(), details.email(), details.dateOfBirth(), details.birthdayEmails(),
                details.rewardsEmails());
        return CustomerView.from(customer);
    }

    public static class DuplicateCustomerException extends ResponseStatusException {
        public DuplicateCustomerException() {
            super(HttpStatus.CONFLICT, "This customer reference already exists.");
        }
    }
}
