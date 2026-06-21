package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.api.dto.request.PaymentRequest;
import com.vrtx.ledger.api.dto.response.TransactionResponse;
import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.account.AccountType;
import com.vrtx.ledger.domain.transaction.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.ExchangeResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class PaymentControllerIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account userAccount;
    private Account merchantAccount;
    private Account feeAccount;
    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        // Save fresh test accounts
        userAccount = accountRepository.save(Account.builder()
                .accountNumber("USR-101")
                .accountName("John Payer")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        merchantAccount = accountRepository.save(Account.builder()
                .accountNumber("MER-101")
                .accountName("Retail Merchant")
                .accountType(AccountType.MERCHANT)
                .currency("USD")
                .isActive(true)
                .build());

        feeAccount = accountRepository.save(Account.builder()
                .accountNumber("FEE-101")
                .accountName("System Fee Account")
                .accountType(AccountType.FEE)
                .currency("USD")
                .isActive(true)
                .build());

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-101")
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
    void shouldProcessPaymentWithFeeSuccessfully() {
        // Fund the user account with 500.00
        addInitialBalance(userAccount, new BigDecimal("500.00"));

        PaymentRequest request = PaymentRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .payerAccountId(userAccount.getId())
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .feeAmount(new BigDecimal("3.00"))
                .feeAccountId(feeAccount.getId())
                .description("Test payment transaction")
                .metadata("{\"channel\":\"web\"}")
                .build();

        TransactionResponse response = restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.getTransactionId()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(response.getTotalAmount()).isEqualByComparingTo("100.00");
        assertThat(response.getEntries()).hasSize(3);

        // Verify entries details
        TransactionResponse.EntryResponse debit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(userAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(debit.getEntryType()).isEqualTo("DEBIT");
        assertThat(debit.getAmount()).isEqualByComparingTo("100.00");

        TransactionResponse.EntryResponse merchantCredit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(merchantAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(merchantCredit.getEntryType()).isEqualTo("CREDIT");
        // Merchant gets amount - fee (100.00 - 3.00 = 97.00)
        assertThat(merchantCredit.getAmount()).isEqualByComparingTo("97.00");

        TransactionResponse.EntryResponse feeCredit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(feeAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(feeCredit.getEntryType()).isEqualTo("CREDIT");
        assertThat(feeCredit.getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    void shouldReplayResponseForDuplicateIdempotencyKey() {
        addInitialBalance(userAccount, new BigDecimal("200.00"));
        String idemKey = UUID.randomUUID().toString();

        PaymentRequest request = PaymentRequest.builder()
                .idempotencyKey(idemKey)
                .payerAccountId(userAccount.getId())
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("50.00"))
                .currency("USD")
                .build();

        // First request succeeds
        TransactionResponse firstResponse = restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(firstResponse).isNotNull();

        // Second request with same key replays the original response (201 Created)
        TransactionResponse secondResponse = restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(secondResponse).isNotNull();
        assertThat(secondResponse.getTransactionId()).isEqualTo(firstResponse.getTransactionId());
    }

    @Test
    void shouldReturn422ForInsufficientBalance() {
        PaymentRequest request = PaymentRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .payerAccountId(userAccount.getId())
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();

        restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isEqualTo(422);
    }

    @Test
    void shouldReturn404ForMissingPayerAccount() {
        PaymentRequest request = PaymentRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .payerAccountId(UUID.randomUUID()) // non-existent
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("10.00"))
                .currency("USD")
                .build();

        restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isNotFound();
    }
}
