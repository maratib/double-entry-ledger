package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.api.dto.response.LedgerResponse;
import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.account.AccountType;
import com.vrtx.ledger.domain.transaction.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class AccountControllerIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account userAccount;
    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        userAccount = accountRepository.save(Account.builder()
                .accountNumber("USR-401")
                .accountName("Jane Doe Ledger")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-401")
                .accountName("Funding Source")
                .accountType(AccountType.SYSTEM)
                .currency("USD")
                .isActive(true)
                .build());
    }

    private void addInitialBalance(Account account, BigDecimal amount) {
        Transaction fundingTx = Transaction.builder()
                .transactionType(TransactionType.TRANSFER)
                .idempotencyKey(UUID.randomUUID().toString())
                .description("Funding deposit")
                .totalAmount(amount)
                .currency(account.getCurrency())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        TransactionEntry fundingDebit = TransactionEntry.builder()
                .account(systemAccount)
                .entryType(EntryType.DEBIT)
                .amount(amount)
                .currency(account.getCurrency())
                .description("Funding source debit")
                .build();

        TransactionEntry fundingCredit = TransactionEntry.builder()
                .account(account)
                .entryType(EntryType.CREDIT)
                .amount(amount)
                .currency(account.getCurrency())
                .description("Funding deposit credit")
                .build();

        fundingTx.addEntry(fundingDebit);
        fundingTx.addEntry(fundingCredit);

        transactionRepository.save(fundingTx);
    }

    @Test
    void shouldGetAccountLedgerSuccessfully() {
        // Fund user account 3 times with 100.00 each
        addInitialBalance(userAccount, new BigDecimal("100.00"));
        addInitialBalance(userAccount, new BigDecimal("100.00"));
        addInitialBalance(userAccount, new BigDecimal("100.00"));

        LedgerResponse response = restTestClient
                .get()
                .uri("/accounts/" + userAccount.getId() + "/ledger?page=0&size=10")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(LedgerResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.getAccountId()).isEqualTo(userAccount.getId());
        assertThat(response.getAccountNumber()).isEqualTo("USR-401");
        assertThat(response.getBalance()).isEqualByComparingTo("300.00");
        assertThat(response.getTotalCredits()).isEqualByComparingTo("300.00");
        assertThat(response.getTotalDebits()).isEqualByComparingTo("0.00");
        assertThat(response.getTransactions()).hasSize(3);

        for (LedgerResponse.LedgerEntry entry : response.getTransactions()) {
            assertThat(entry.getEntryType()).isEqualTo("CREDIT");
            assertThat(entry.getAmount()).isEqualByComparingTo("100.00");
            assertThat(entry.getCurrency()).isEqualTo("USD");
            assertThat(entry.getTimestamp()).isNotNull();
        }
    }

    @Test
    void shouldReturn404ForNonExistentAccountLedger() {
        restTestClient
                .get()
                .uri("/accounts/" + UUID.randomUUID() + "/ledger")
                .exchange()
                .expectStatus()
                .isNotFound();
    }
}
