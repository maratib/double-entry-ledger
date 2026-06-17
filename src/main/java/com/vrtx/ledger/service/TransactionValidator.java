package com.vrtx.ledger.service;

import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.transaction.EntryType;
import com.vrtx.ledger.domain.transaction.Transaction;
import com.vrtx.ledger.domain.transaction.TransactionEntry;
import com.vrtx.ledger.exception.TransactionValidationException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
public class TransactionValidator {

    public void validateTransactionBalance(Transaction transaction) {
        BigDecimal totalDebits = BigDecimal.ZERO;
        BigDecimal totalCredits = BigDecimal.ZERO;

        for (TransactionEntry entry : transaction.getEntries()) {
            if (entry.getAmount() == null || entry.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new TransactionValidationException("Entry amount must be greater than zero");
            }
            if (entry.getEntryType() == EntryType.DEBIT) {
                totalDebits = totalDebits.add(entry.getAmount());
            } else if (entry.getEntryType() == EntryType.CREDIT) {
                totalCredits = totalCredits.add(entry.getAmount());
            }
        }

        if (totalDebits.compareTo(totalCredits) != 0) {
            throw new TransactionValidationException(
                String.format("Transaction unbalanced. Total Debits: %s, Total Credits: %s", 
                    totalDebits, totalCredits)
            );
        }
    }

    public void validateAccountActiveAndCurrency(Account account, String transactionCurrency) {
        if (account == null) {
            throw new TransactionValidationException("Account cannot be null");
        }
        if (!account.getIsActive()) {
            throw new TransactionValidationException("Account is inactive: " + account.getAccountNumber());
        }
        if (!account.getCurrency().equalsIgnoreCase(transactionCurrency)) {
            throw new TransactionValidationException(
                String.format("Currency mismatch. Account currency: %s, Transaction currency: %s", 
                    account.getCurrency(), transactionCurrency)
            );
        }
    }
}
