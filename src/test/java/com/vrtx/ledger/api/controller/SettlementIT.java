package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.api.dto.request.SettlementRequest;
import com.vrtx.ledger.api.dto.response.TransactionResponse;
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

public class SettlementIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account merchantAccount;
    private Account settlementAccount;
    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        merchantAccount = accountRepository.save(Account.builder()
                .accountNumber("MER-301")
                .accountName("Merchant Payer")
                .accountType(AccountType.MERCHANT)
                .currency("USD")
                .isActive(true)
                .build());

        settlementAccount = accountRepository.save(Account.builder()
                .accountNumber("SETTLE-301")
                .accountName("External Settlement Account")
                .accountType(AccountType.SETTLEMENT)
                .currency("USD")
                .isActive(true)
                .build());

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-301")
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
    void shouldProcessSettlementSuccessfully() {
        addInitialBalance(merchantAccount, new BigDecimal("1000.00"));

        SettlementRequest request = SettlementRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .merchantAccountId(merchantAccount.getId())
                .settlementAccountId(settlementAccount.getId())
                .amount(new BigDecimal("400.00"))
                .currency("USD")
                .description("Merchant settlement test")
                .build();

        TransactionResponse response = restTestClient
                .post()
                .uri("/transactions/settlement")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(response.getTotalAmount()).isEqualByComparingTo("400.00");
        assertThat(response.getEntries()).hasSize(2);

        // Verify entries
        TransactionResponse.EntryResponse debit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(merchantAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(debit.getEntryType()).isEqualTo("DEBIT");
        assertThat(debit.getAmount()).isEqualByComparingTo("400.00");

        TransactionResponse.EntryResponse credit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(settlementAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(credit.getEntryType()).isEqualTo("CREDIT");
        assertThat(credit.getAmount()).isEqualByComparingTo("400.00");
    }

    @Test
    void shouldReturn422ForInsufficientMerchantBalance() {
        SettlementRequest request = SettlementRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .merchantAccountId(merchantAccount.getId())
                .settlementAccountId(settlementAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();

        restTestClient
                .post()
                .uri("/transactions/settlement")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isEqualTo(422);
    }
}
