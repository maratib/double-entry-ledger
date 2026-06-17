package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.api.dto.response.ReconciliationResponse;
import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.account.AccountType;
import com.vrtx.ledger.domain.transaction.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class ReconciliationIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account userAccount;
    private Account merchantAccount;
    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        userAccount = accountRepository.save(Account.builder()
                .accountNumber("USR-901")
                .accountName("Auditee User")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        merchantAccount = accountRepository.save(Account.builder()
                .accountNumber("MER-901")
                .accountName("Auditee Merchant")
                .accountType(AccountType.MERCHANT)
                .currency("USD")
                .isActive(true)
                .build());

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-901")
                .accountName("System Vault")
                .accountType(AccountType.SYSTEM)
                .currency("USD")
                .isActive(true)
                .build());
    }

    private void addBalancedTransaction(Account from, Account to, BigDecimal amount) {
        Transaction tx = Transaction.builder()
                .transactionType(TransactionType.TRANSFER)
                .idempotencyKey(UUID.randomUUID().toString())
                .description("Balanced Transfer")
                .totalAmount(amount)
                .currency(from.getCurrency())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        TransactionEntry debit = TransactionEntry.builder()
                .account(from)
                .entryType(EntryType.DEBIT)
                .amount(amount)
                .currency(from.getCurrency())
                .description("Debit entry")
                .build();

        TransactionEntry credit = TransactionEntry.builder()
                .account(to)
                .entryType(EntryType.CREDIT)
                .amount(amount)
                .currency(to.getCurrency())
                .description("Credit entry")
                .build();

        tx.addEntry(debit);
        tx.addEntry(credit);

        transactionRepository.save(tx);
    }

    @Test
    void shouldReconcileSuccessfullyForBalancedLedger() {
        // Add a few balanced transactions
        addBalancedTransaction(systemAccount, userAccount, new BigDecimal("500.00"));
        addBalancedTransaction(userAccount, merchantAccount, new BigDecimal("150.00"));
        addBalancedTransaction(userAccount, merchantAccount, new BigDecimal("50.00"));

        ReconciliationResponse response = restTestClient
                .get()
                .uri("/transactions/reconcile")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(ReconciliationResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.isReconciled()).isTrue();
        assertThat(response.getTotalTransactionsChecked()).isEqualTo(3);
        assertThat(response.getTotalEntriesChecked()).isEqualTo(6);
        assertThat(response.getUnbalancedTransactionIds()).isEmpty();
        assertThat(response.getCurrencyMismatchEntryIds()).isEmpty();
        assertThat(response.getGlobalDiscrepancies()).isEmpty();
    }

    @Test
    void shouldFailReconciliationWhenTransactionIsUnbalanced() {
        // Add a balanced transaction
        addBalancedTransaction(systemAccount, userAccount, new BigDecimal("200.00"));

        // Add an UNBALANCED transaction manually (debit 100.00 but credit 90.00)
        Transaction unbalancedTx = Transaction.builder()
                .transactionType(TransactionType.TRANSFER)
                .idempotencyKey(UUID.randomUUID().toString())
                .description("Unbalanced Attack Transaction")
                .totalAmount(new BigDecimal("100.00"))
                .currency("USD")
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        TransactionEntry debit = TransactionEntry.builder()
                .account(userAccount)
                .entryType(EntryType.DEBIT)
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .description("Debit 100")
                .build();

        TransactionEntry credit = TransactionEntry.builder()
                .account(merchantAccount)
                .entryType(EntryType.CREDIT)
                .amount(new BigDecimal("90.00")) // Unbalanced: 100 != 90
                .currency("USD")
                .description("Credit 90")
                .build();

        unbalancedTx.addEntry(debit);
        unbalancedTx.addEntry(credit);

        Transaction savedUnbalanced = transactionRepository.save(unbalancedTx);

        ReconciliationResponse response = restTestClient
                .get()
                .uri("/transactions/reconcile")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(ReconciliationResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.isReconciled()).isFalse();
        assertThat(response.getUnbalancedTransactionIds()).contains(savedUnbalanced.getId());
        assertThat(response.getGlobalDiscrepancies()).hasSize(1);
        assertThat(response.getGlobalDiscrepancies().get(0).getCurrency()).isEqualTo("USD");
        assertThat(response.getGlobalDiscrepancies().get(0).getDifference()).isEqualByComparingTo("10.00");
    }

    @Test
    void shouldFailReconciliationWhenCurrencyMismatchExists() {
        // Add a balanced transaction with entry currency mismatching account currency
        Transaction mismatchTx = Transaction.builder()
                .transactionType(TransactionType.TRANSFER)
                .idempotencyKey(UUID.randomUUID().toString())
                .description("Currency Mismatch Entry")
                .totalAmount(new BigDecimal("100.00"))
                .currency("USD")
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        TransactionEntry debit = TransactionEntry.builder()
                .account(systemAccount) // Account is USD
                .entryType(EntryType.DEBIT)
                .amount(new BigDecimal("100.00"))
                .currency("EUR") // Mismatch: Entry currency EUR, Account currency USD
                .description("Debit EUR")
                .build();

        TransactionEntry credit = TransactionEntry.builder()
                .account(userAccount) // Account is USD
                .entryType(EntryType.CREDIT)
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .description("Credit USD")
                .build();

        mismatchTx.addEntry(debit);
        mismatchTx.addEntry(credit);

        transactionRepository.save(mismatchTx);

        ReconciliationResponse response = restTestClient
                .get()
                .uri("/transactions/reconcile")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(ReconciliationResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.isReconciled()).isFalse();
        assertThat(response.getCurrencyMismatchEntryIds()).hasSize(1);
        assertThat(response.getCurrencyMismatchEntryIds().get(0)).isEqualTo(debit.getId());
    }
}
