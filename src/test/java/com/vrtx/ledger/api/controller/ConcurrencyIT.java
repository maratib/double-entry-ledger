package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.BaseIT;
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
import org.springframework.test.web.servlet.client.ExchangeResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class ConcurrencyIT extends BaseIT {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    private Account systemAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        systemAccount = accountRepository.save(Account.builder()
                .accountNumber("SYS-CONC")
                .accountName("System Concurrency Account")
                .accountType(AccountType.SYSTEM)
                .currency("USD")
                .isActive(true)
                .build());
    }

    private Account createAccount(String number, String name, BigDecimal initialBalance) {
        Account account = accountRepository.save(Account.builder()
                .accountNumber(number)
                .accountName(name)
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build());

        if (initialBalance.compareTo(BigDecimal.ZERO) > 0) {
            Transaction fundingTx = Transaction.builder()
                    .transactionType(TransactionType.TRANSFER)
                    .idempotencyKey(UUID.randomUUID().toString())
                    .description("Funding deposit")
                    .totalAmount(initialBalance)
                    .currency("USD")
                    .status(TransactionStatus.COMPLETED)
                    .completedAt(OffsetDateTime.now())
                    .build();

            TransactionEntry fundingDebit = TransactionEntry.builder()
                    .account(systemAccount)
                    .entryType(EntryType.DEBIT)
                    .amount(initialBalance)
                    .currency("USD")
                    .description("Funding source debit")
                    .build();

            TransactionEntry fundingCredit = TransactionEntry.builder()
                    .account(account)
                    .entryType(EntryType.CREDIT)
                    .amount(initialBalance)
                    .currency("USD")
                    .description("Funding deposit credit")
                    .build();

            fundingTx.addEntry(fundingDebit);
            fundingTx.addEntry(fundingCredit);

            transactionRepository.save(fundingTx);
        }
        return account;
    }

    @Test
    void shouldPreventDeadlocksOnOpposingTransfers() throws InterruptedException {
        // Create two accounts with $1000 each
        Account accountA = createAccount("ACC-A", "Account A", new BigDecimal("1000.00"));
        Account accountB = createAccount("ACC-B", "Account B", new BigDecimal("1000.00"));

        int numThreads = 10;
        int numRequests = 100;
        ExecutorService executorService = Executors.newFixedThreadPool(numThreads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(numRequests);

        AtomicInteger successCounter = new AtomicInteger(0);
        AtomicInteger failureCounter = new AtomicInteger(0);

        for (int i = 0; i < numRequests; i++) {
            final boolean direction = (i % 2 == 0);
            executorService.submit(() -> {
                try {
                    startLatch.await(); // wait for all threads to start together
                    
                    TransferRequest request = TransferRequest.builder()
                            .idempotencyKey(UUID.randomUUID().toString())
                            .sourceAccountId(direction ? accountA.getId() : accountB.getId())
                            .destinationAccountId(direction ? accountB.getId() : accountA.getId())
                            .amount(new BigDecimal("10.00"))
                            .currency("USD")
                            .description("Transfer " + (direction ? "A->B" : "B->A"))
                            .build();

                    ExchangeResult result = restTestClient.post()
                            .uri("/transactions/transfer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(request)
                            .exchange()
                            .returnResult();

                    int statusValue = result.getStatus().value();
                    if (statusValue == HttpStatus.CREATED.value()) {
                        successCounter.incrementAndGet();
                    } else {
                        failureCounter.incrementAndGet();
                    }
                } catch (Exception e) {
                    failureCounter.incrementAndGet();
                } finally {
                    endLatch.countDown();
                }
            });
        }

        startLatch.countDown(); // trigger parallel execution
        boolean completed = endLatch.await(30, TimeUnit.SECONDS);
        executorService.shutdown();

        assertThat(completed).isTrue().as("Concurrently running transfers deadlocked and timed out!");

        // Verify total sum of balances is still exactly $2000.00
        BigDecimal balanceA = getAccountBalance(accountA.getId());
        BigDecimal balanceB = getAccountBalance(accountB.getId());
        BigDecimal totalBalance = balanceA.add(balanceB);

        assertThat(totalBalance).isEqualByComparingTo("2000.00");
        assertThat(successCounter.get()).isEqualTo(numRequests);
    }

    @Test
    void shouldHandleConcurrentDuplicateRequestsGracefully() throws InterruptedException {
        Account accountC = createAccount("ACC-C", "Account C", new BigDecimal("1000.00"));
        Account accountD = createAccount("ACC-D", "Account D", new BigDecimal("1000.00"));

        int numRequests = 8;
        ExecutorService executorService = Executors.newFixedThreadPool(numRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(numRequests);

        String sharedIdempotencyKey = "idem-concurrency-test-" + UUID.randomUUID();

        AtomicInteger successCounter = new AtomicInteger(0);
        AtomicInteger conflictCounter = new AtomicInteger(0);
        AtomicInteger otherErrorCounter = new AtomicInteger(0);

        for (int i = 0; i < numRequests; i++) {
            executorService.submit(() -> {
                try {
                    startLatch.await();

                    TransferRequest request = TransferRequest.builder()
                            .idempotencyKey(sharedIdempotencyKey)
                            .sourceAccountId(accountC.getId())
                            .destinationAccountId(accountD.getId())
                            .amount(new BigDecimal("100.00"))
                            .currency("USD")
                            .description("Idempotent Transfer")
                            .build();

                    ExchangeResult result = restTestClient.post()
                            .uri("/transactions/transfer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(request)
                            .exchange()
                            .returnResult();

                    int status = result.getStatus().value();
                    if (status == HttpStatus.CREATED.value()) {
                        successCounter.incrementAndGet();
                    } else if (status == HttpStatus.CONFLICT.value()) {
                        conflictCounter.incrementAndGet();
                    } else {
                        otherErrorCounter.incrementAndGet();
                    }
                } catch (Exception e) {
                    otherErrorCounter.incrementAndGet();
                } finally {
                    endLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = endLatch.await(15, TimeUnit.SECONDS);
        executorService.shutdown();

        assertThat(completed).isTrue().as("Idempotency test requests timed out!");

        // Total successful inserts/replays must be non-zero, but only ONE unique transaction should be created.
        assertThat(otherErrorCounter.get()).isEqualTo(0).as("No request should fail with 500 or connection errors.");

        long uniqueTxCount = transactionRepository.findByIdempotencyKey(sharedIdempotencyKey).stream().count();
        assertThat(uniqueTxCount).isEqualTo(1).as("Exactly one transaction must be written to the database.");

        // Balance changes check
        BigDecimal balanceC = getAccountBalance(accountC.getId());
        BigDecimal balanceD = getAccountBalance(accountD.getId());

        assertThat(balanceC).isEqualByComparingTo("900.00");
        assertThat(balanceD).isEqualByComparingTo("1100.00");
    }

    private BigDecimal getAccountBalance(UUID accountId) {
        BigDecimal credits = transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.CREDIT);
        BigDecimal debits = transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.DEBIT);
        return credits.subtract(debits);
    }
}
