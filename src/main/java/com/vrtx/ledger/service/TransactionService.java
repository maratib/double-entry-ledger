package com.vrtx.ledger.service;

import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.transaction.EntryType;
import com.vrtx.ledger.domain.transaction.Transaction;
import com.vrtx.ledger.domain.transaction.TransactionRepository;
import com.vrtx.ledger.domain.transaction.TransactionEntryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final TransactionEntryRepository transactionEntryRepository;
    private final AccountRepository accountRepository;
    private final TransactionValidator transactionValidator;

    @Transactional(readOnly = true)
    public BigDecimal calculateBalance(UUID accountId) {
        BigDecimal credits = transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.CREDIT);
        BigDecimal debits = transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.DEBIT);
        return credits.subtract(debits);
    }

    @Transactional(readOnly = true)
    public BigDecimal calculateTotalCredits(UUID accountId) {
        return transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.CREDIT);
    }

    @Transactional(readOnly = true)
    public BigDecimal calculateTotalDebits(UUID accountId) {
        return transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.DEBIT);
    }

    public void validateTransaction(Transaction transaction) {
        transactionValidator.validateTransactionBalance(transaction);
    }

    public void validateAccountActiveAndCurrency(Account account, String currency) {
        transactionValidator.validateAccountActiveAndCurrency(account, currency);
    }
}
