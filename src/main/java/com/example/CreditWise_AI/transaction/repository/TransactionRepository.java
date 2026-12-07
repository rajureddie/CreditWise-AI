package com.example.CreditWise_AI.transaction.repository;

import com.example.CreditWise_AI.transaction.model.CardTransaction;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface TransactionRepository extends JpaRepository<CardTransaction, Long> {
    boolean existsByTransactionReference(String reference);

    Optional<CardTransaction> findByTransactionReference(String reference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from CardTransaction t where t.transactionReference = :reference")
    Optional<CardTransaction> findForUpdate(String reference);

    @Query("select t.transactionReference from CardTransaction t where t.transactionReference in :references")
    List<String> findExistingReferences(Collection<String> references);

    @Query(value = """
            select t.id as id, t.transactionReference as transactionReference,
                   t.customer.customerReference as customerReference, t.customer.name as customerName,
                   t.transactionDate as transactionDate, t.amount as amount
            from CardTransaction t
            where locate(lower(:query), lower(t.transactionReference)) > 0
               or locate(lower(:query), lower(t.customer.customerReference)) > 0
               or locate(lower(:query), lower(t.customer.name)) > 0
            order by t.transactionDate desc, t.id desc
            """, countQuery = """
            select count(t) from CardTransaction t
            where locate(lower(:query), lower(t.transactionReference)) > 0
               or locate(lower(:query), lower(t.customer.customerReference)) > 0
               or locate(lower(:query), lower(t.customer.name)) > 0
            """)
    Page<TransactionRow> search(String query, Pageable pageable);

    @Query("""
            select t.customer.id as customerId, sum(t.amount) as total
            from CardTransaction t
            where t.transactionDate >= :start and t.transactionDate < :end
            group by t.customer.id
            """)
    List<SpendingTotal> spendingBetween(LocalDate start, LocalDate end);

    interface TransactionRow {
        long getId();
        String getTransactionReference();
        String getCustomerReference();
        String getCustomerName();
        LocalDate getTransactionDate();
        BigDecimal getAmount();
    }

    interface SpendingTotal {
        long getCustomerId();
        BigDecimal getTotal();
    }
}
