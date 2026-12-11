package com.example.CreditWise_AI.campaign.service;

import com.example.CreditWise_AI.customer.model.Customer;
import com.example.CreditWise_AI.customer.repository.CustomerRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository;
import com.example.CreditWise_AI.transaction.repository.TransactionRepository.SpendingTotal;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CampaignPreviewService {
    public static final BigDecimal VOUCHER_MINIMUM_NET_SPENDING = new BigDecimal("5000.00");
    private static final BigDecimal MID_MINIMUM = new BigDecimal("1000.00");

    private final CustomerRepository customers;
    private final TransactionRepository transactions;

    public CampaignPreviewService(CustomerRepository customers, TransactionRepository transactions) {
        this.customers = customers;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(YearMonth campaignMonth) {
        YearMonth spendingMonth = campaignMonth.minusMonths(1);
        Map<Long, BigDecimal> totals = transactions.spendingBetween(spendingMonth.atDay(1), campaignMonth.atDay(1))
                .stream().collect(Collectors.toMap(SpendingTotal::getCustomerId, SpendingTotal::getTotal));
        List<CustomerPreview> rows = customers.findAll(Sort.by("name", "id")).stream()
                .map(customer -> describe(customer, totals.getOrDefault(customer.getId(), BigDecimal.ZERO), campaignMonth))
                .toList();
        long low = rows.stream().filter(row -> row.tier() == Tier.LOW).count();
        long mid = rows.stream().filter(row -> row.tier() == Tier.MID).count();
        long high = rows.size() - low - mid;
        long birthdayMatches = rows.stream().filter(CustomerPreview::birthdayMatch).count();
        long birthdayEmails = rows.stream().filter(CustomerPreview::birthdayEmailEligible).count();
        return new Preview(campaignMonth.toString(), spendingMonth.toString(), rows.size(), low, mid, high,
                birthdayMatches, birthdayEmails, high, rows);
    }

    private CustomerPreview describe(Customer customer, BigDecimal spending, YearMonth campaignMonth) {
        boolean birthday = customer.getDateOfBirth().getMonth() == campaignMonth.getMonth();
        Tier tier = tier(spending);
        return new CustomerPreview(customer.getCustomerReference(), customer.getName(), spending, tier, birthday,
                birthday && customer.isBirthdayEmails(), tier == Tier.HIGH, tier == Tier.HIGH && customer.isRewardsEmails());
    }

    private Tier tier(BigDecimal spending) {
        if (spending.compareTo(VOUCHER_MINIMUM_NET_SPENDING) >= 0) {
            return Tier.HIGH;
        }
        return spending.compareTo(MID_MINIMUM) >= 0 ? Tier.MID : Tier.LOW;
    }

    public enum Tier { LOW, MID, HIGH }

    public record CustomerPreview(String customerReference, String name, BigDecimal spending, Tier tier,
                                  boolean birthdayMatch, boolean birthdayEmailEligible, boolean rewardCandidate,
                                  boolean rewardEmailEnabled) {}

    public record Preview(String campaignMonth, String spendingMonth, long total, long low, long mid, long high,
                          long birthdayMatches, long birthdayEmails, long rewardCandidates, List<CustomerPreview> customers) {}
}
