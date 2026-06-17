package com.vrtx.ledger.service;

import com.vrtx.ledger.api.dto.response.ReconciliationResponse;
import com.vrtx.ledger.domain.transaction.TransactionEntryRepository;
import com.vrtx.ledger.domain.transaction.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReconciliationService {

    private final TransactionRepository transactionRepository;
    private final TransactionEntryRepository transactionEntryRepository;

    @Transactional(readOnly = true)
    public ReconciliationResponse runSystemReconciliation() {
        log.info("Starting ledger reconciliation audit run...");

        long totalTransactionsChecked = transactionRepository.count();
        long totalEntriesChecked = transactionEntryRepository.count();

        // 1. Find unbalanced transactions
        List<UUID> unbalancedTransactionIds = transactionEntryRepository.findUnbalancedTransactionIds();
        if (!unbalancedTransactionIds.isEmpty()) {
            log.error("Audit failure: Found {} unbalanced transactions! IDs: {}", 
                    unbalancedTransactionIds.size(), unbalancedTransactionIds);
        }

        // 2. Find currency mismatches (between entries and accounts, or entries and transactions)
        List<UUID> currencyMismatchEntryIds = new ArrayList<>();
        List<UUID> accountCurrencyMismatch = transactionEntryRepository.findEntriesWithCurrencyMismatch();
        List<UUID> txCurrencyMismatch = transactionEntryRepository.findEntriesWithTransactionCurrencyMismatch();

        currencyMismatchEntryIds.addAll(accountCurrencyMismatch);
        currencyMismatchEntryIds.addAll(txCurrencyMismatch);

        // Deduplicate the list
        currencyMismatchEntryIds = currencyMismatchEntryIds.stream()
                .distinct()
                .collect(Collectors.toList());

        if (!currencyMismatchEntryIds.isEmpty()) {
            log.error("Audit failure: Found {} transaction entries with currency mismatch! IDs: {}", 
                    currencyMismatchEntryIds.size(), currencyMismatchEntryIds);
        }

        // 3. Find global balancing discrepancies per currency
        List<ReconciliationResponse.CurrencyDiscrepancy> globalDiscrepancies = new ArrayList<>();
        List<Object[]> globalResults = transactionEntryRepository.checkGlobalBalancingPerCurrency();

        for (Object[] row : globalResults) {
            String currency = (String) row[0];
            BigDecimal totalDebits = (BigDecimal) row[1];
            BigDecimal totalCredits = (BigDecimal) row[2];
            BigDecimal difference = totalDebits.subtract(totalCredits).abs();

            if (difference.compareTo(BigDecimal.ZERO) != 0) {
                log.error("Audit failure: Global discrepancy in currency {}! Debits: {}, Credits: {}, Diff: {}",
                        currency, totalDebits, totalCredits, difference);
                globalDiscrepancies.add(ReconciliationResponse.CurrencyDiscrepancy.builder()
                        .currency(currency)
                        .totalDebits(totalDebits)
                        .totalCredits(totalCredits)
                        .difference(difference)
                        .build());
            }
        }

        boolean reconciled = unbalancedTransactionIds.isEmpty() 
                && currencyMismatchEntryIds.isEmpty() 
                && globalDiscrepancies.isEmpty();

        if (reconciled) {
            log.info("Ledger reconciliation audit completed successfully. System is balanced. " +
                     "Checked {} transactions with {} entries.", totalTransactionsChecked, totalEntriesChecked);
        } else {
            log.warn("Ledger reconciliation audit finished with discrepancies! " +
                     "Unbalanced transactions: {}, Currency mismatches: {}, Currency discrepancies: {}", 
                     unbalancedTransactionIds.size(), currencyMismatchEntryIds.size(), globalDiscrepancies.size());
        }

        return ReconciliationResponse.builder()
                .reconciled(reconciled)
                .totalTransactionsChecked(totalTransactionsChecked)
                .totalEntriesChecked(totalEntriesChecked)
                .unbalancedTransactionIds(unbalancedTransactionIds)
                .currencyMismatchEntryIds(currencyMismatchEntryIds)
                .globalDiscrepancies(globalDiscrepancies)
                .build();
    }
}
