package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.api.dto.request.PaymentRequest;
import com.vrtx.ledger.api.dto.request.RefundRequest;
import com.vrtx.ledger.api.dto.request.TransferRequest;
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

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class RefundAndTransferIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account userAccount;
    private Account merchantAccount;
    private Account feeAccount;
    private Account targetAccount;
    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        userAccount = accountRepository.save(Account.builder()
                .accountNumber("USR-201")
                .accountName("Payer Account")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        merchantAccount = accountRepository.save(Account.builder()
                .accountNumber("MER-201")
                .accountName("Merchant Account")
                .accountType(AccountType.MERCHANT)
                .currency("USD")
                .isActive(true)
                .build());

        feeAccount = accountRepository.save(Account.builder()
                .accountNumber("FEE-201")
                .accountName("Fee Wallet")
                .accountType(AccountType.FEE)
                .currency("USD")
                .isActive(true)
                .build());

        targetAccount = accountRepository.save(Account.builder()
                .accountNumber("USR-202")
                .accountName("Target Wallet")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-201")
                .accountName("System Account")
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
    void shouldProcessTransferSuccessfully() {
        addInitialBalance(userAccount, new BigDecimal("300.00"));

        TransferRequest request = TransferRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .sourceAccountId(userAccount.getId())
                .destinationAccountId(targetAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .description("Wallet transfer test")
                .build();

        TransactionResponse response = restTestClient
                .post()
                .uri("/transactions/transfer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(response.getTotalAmount()).isEqualByComparingTo("100.00");
        assertThat(response.getEntries()).hasSize(2);

        // Verify entries
        TransactionResponse.EntryResponse debit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(userAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(debit.getEntryType()).isEqualTo("DEBIT");

        TransactionResponse.EntryResponse credit = response.getEntries().stream()
                .filter(e -> e.getAccountId().equals(targetAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(credit.getEntryType()).isEqualTo("CREDIT");
    }

    @Test
    void shouldReturn422ForInsufficientTransferBalance() {
        TransferRequest request = TransferRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .sourceAccountId(userAccount.getId())
                .destinationAccountId(targetAccount.getId())
                .amount(new BigDecimal("10.00"))
                .currency("USD")
                .build();

        restTestClient
                .post()
                .uri("/transactions/transfer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isEqualTo(422);
    }

    @Test
    void shouldProcessRefundSuccessfully() {
        // Fund user account first
        addInitialBalance(userAccount, new BigDecimal("200.00"));

        // Make payment transaction
        PaymentRequest paymentReq = PaymentRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .payerAccountId(userAccount.getId())
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .feeAmount(new BigDecimal("3.00"))
                .feeAccountId(feeAccount.getId())
                .description("Customer payment")
                .build();

        TransactionResponse paymentResponse = restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(paymentReq)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(paymentResponse).isNotNull();
        UUID originalTxId = paymentResponse.getTransactionId();

        // Perform refund request for 50.00
        RefundRequest refundReq = RefundRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .originalTransactionId(originalTxId)
                .merchantAccountId(merchantAccount.getId())
                .customerAccountId(userAccount.getId())
                .amount(new BigDecimal("50.00"))
                .currency("USD")
                .description("Refund customer payment")
                .build();

        TransactionResponse refundResponse = restTestClient
                .post()
                .uri("/transactions/refund")
                .contentType(MediaType.APPLICATION_JSON)
                .body(refundReq)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(refundResponse).isNotNull();
        assertThat(refundResponse.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(refundResponse.getTotalAmount()).isEqualByComparingTo("50.00");
        assertThat(refundResponse.getEntries()).hasSize(2);

        // Merchant is debited (merchant balance after payment was 97.00, now debited 50.00, remaining should be 47.00)
        TransactionResponse.EntryResponse merchantDebit = refundResponse.getEntries().stream()
                .filter(e -> e.getAccountId().equals(merchantAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(merchantDebit.getEntryType()).isEqualTo("DEBIT");
        assertThat(merchantDebit.getAmount()).isEqualByComparingTo("50.00");

        // Customer is credited
        TransactionResponse.EntryResponse customerCredit = refundResponse.getEntries().stream()
                .filter(e -> e.getAccountId().equals(userAccount.getId()))
                .findFirst().orElseThrow();
        assertThat(customerCredit.getEntryType()).isEqualTo("CREDIT");
        assertThat(customerCredit.getAmount()).isEqualByComparingTo("50.00");

        // Original transaction status should be updated to REVERSED
        Transaction originalTx = transactionRepository.findById(originalTxId).orElseThrow();
        assertThat(originalTx.getStatus()).isEqualTo(TransactionStatus.REVERSED);
    }

    @Test
    void shouldReplayRefundResponseForDuplicateIdempotencyKey() {
        addInitialBalance(userAccount, new BigDecimal("200.00"));

        PaymentRequest paymentReq = PaymentRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .payerAccountId(userAccount.getId())
                .merchantAccountId(merchantAccount.getId())
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();

        TransactionResponse paymentResponse = restTestClient
                .post()
                .uri("/transactions/payment")
                .contentType(MediaType.APPLICATION_JSON)
                .body(paymentReq)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        UUID originalTxId = paymentResponse.getTransactionId();

        String refundIdemKey = UUID.randomUUID().toString();
        RefundRequest refundReq = RefundRequest.builder()
                .idempotencyKey(refundIdemKey)
                .originalTransactionId(originalTxId)
                .merchantAccountId(merchantAccount.getId())
                .customerAccountId(userAccount.getId())
                .amount(new BigDecimal("50.00"))
                .currency("USD")
                .build();

        // First refund works
        TransactionResponse firstRefund = restTestClient
                .post()
                .uri("/transactions/refund")
                .contentType(MediaType.APPLICATION_JSON)
                .body(refundReq)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        // Second refund with same idempotency key replays the original response (201 Created)
        TransactionResponse secondRefund = restTestClient
                .post()
                .uri("/transactions/refund")
                .contentType(MediaType.APPLICATION_JSON)
                .body(refundReq)
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TransactionResponse.class)
                .getResponseBody();

        assertThat(secondRefund.getTransactionId()).isEqualTo(firstRefund.getTransactionId());

        // A separate refund request with a different idempotency key returns 400 Bad Request
        RefundRequest differentRefundReq = RefundRequest.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .originalTransactionId(originalTxId)
                .merchantAccountId(merchantAccount.getId())
                .customerAccountId(userAccount.getId())
                .amount(new BigDecimal("50.00"))
                .currency("USD")
                .build();

        restTestClient
                .post()
                .uri("/transactions/refund")
                .contentType(MediaType.APPLICATION_JSON)
                .body(differentRefundReq)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
