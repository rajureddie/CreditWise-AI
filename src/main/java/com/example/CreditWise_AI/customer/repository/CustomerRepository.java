package com.example.CreditWise_AI.customer.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import com.example.CreditWise_AI.customer.model.Customer;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    boolean existsByCustomerReference(String reference);

    Optional<Customer> findByCustomerReference(String reference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findForUpdate(long id);

    @Query("select count(c) from Customer c where month(c.dateOfBirth) = :month")
    long countBirthdays(int month);

    @Query("select count(c) from Customer c where month(c.dateOfBirth) = :month and c.birthdayEmails = true")
    long countBirthdayRecipients(int month);

    @Query("""
            select c from Customer c where month(c.dateOfBirth) = :month
              and (:eligibleOnly = false or c.birthdayEmails = true)
            """)
    Page<Customer> findBirthdays(int month, boolean eligibleOnly, Pageable pageable);

    List<Customer> findByCustomerReferenceIn(Collection<String> references);

    @Query("select c.customerReference from Customer c where c.customerReference in :references")
    List<String> findExistingReferences(Collection<String> references);

    Page<Customer> findByNameContainingIgnoreCaseOrEmailContainingIgnoreCaseOrCustomerReferenceContainingIgnoreCase(
            String name, String email, String reference, Pageable pageable);
}
