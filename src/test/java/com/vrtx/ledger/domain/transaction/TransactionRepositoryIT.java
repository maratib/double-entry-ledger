package com.vrtx.ledger.domain.transaction;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.account.AccountType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TransactionRepositoryIT extends BaseIT {

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEntryRepository transactionEntryRepository;

    @Autowired
    private AccountRepository accountRepository;

    private Account userAccount;
    private Account merchantAccount;

    @BeforeEach
    void setUp() {
        transactionEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();

        // Save fresh test accounts
        userAccount = Account.builder()
                .accountNumber("USR-100")
                .accountName("User Test Wallet")
                .accountType(AccountType.USER)
                .currency("USD")
                .isActive(true)
                .build();

        merchantAccount = Account.builder()
                .accountNumber("MER-100")
                .accountName("Merchant Test Wallet")
                .accountType(AccountType.MERCHANT)
                .currency("USD")
                .isActive(true)
                .build();

        userAccount = accountRepository.save(userAccount);
        merchantAccount = accountRepository.save(merchantAccount);
    }

    @Test
    void shouldCascadeSaveTransactionAndEntries() {
        UUID linkedId = UUID.randomUUID();
        Transaction transaction = Transaction.builder()
                .transactionType(TransactionType.PAYMENT)
                .idempotencyKey("idem-payment-1")
                .transactionReference("ref-payment-1")
                .status(TransactionStatus.COMPLETED)
                .totalAmount(new BigDecimal("100.0000"))
                .currency("USD")
                .description("Test Payment")
                .linkedTransactionId(linkedId)
                .completedAt(OffsetDateTime.now())
                .build();

        TransactionEntry debitEntry = TransactionEntry.builder()
                .account(userAccount)
                .entryType(EntryType.DEBIT)
                .amount(new BigDecimal("100.0000"))
                .currency("USD")
                .description("Debit user wallet")
                .build();

        TransactionEntry creditEntry = TransactionEntry.builder()
                .account(merchantAccount)
                .entryType(EntryType.CREDIT)
                .amount(new BigDecimal("100.0000"))
                .currency("USD")
                .description("Credit merchant wallet")
                .build();

        transaction.addEntry(debitEntry);
        transaction.addEntry(creditEntry);

        // Save
        Transaction saved = transactionRepository.save(transaction);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getEntries()).hasSize(2);

        // Verify entries cascade saved
        assertThat(transactionEntryRepository.count()).isEqualTo(2);

        // Verify basic lookup queries
        Optional<Transaction> refOpt = transactionRepository.findByTransactionReference("ref-payment-1");
        assertThat(refOpt).isPresent();
        assertThat(refOpt.get().getIdempotencyKey()).isEqualTo("idem-payment-1");

        Optional<Transaction> idemOpt = transactionRepository.findByIdempotencyKey("idem-payment-1");
        assertThat(idemOpt).isPresent();

        Optional<Transaction> linkedOpt = transactionRepository.findByLinkedTransactionId(linkedId);
        assertThat(linkedOpt).isPresent();

        // Verify balance calculations logic
        BigDecimal userDebits = transactionRepository.calculateTotalByAccountAndEntryType(userAccount.getId(), EntryType.DEBIT);
        BigDecimal userCredits = transactionRepository.calculateTotalByAccountAndEntryType(userAccount.getId(), EntryType.CREDIT);
        BigDecimal merchantDebits = transactionRepository.calculateTotalByAccountAndEntryType(merchantAccount.getId(), EntryType.DEBIT);
        BigDecimal merchantCredits = transactionRepository.calculateTotalByAccountAndEntryType(merchantAccount.getId(), EntryType.CREDIT);

        assertThat(userDebits).isEqualByComparingTo("100.0000");
        assertThat(userCredits).isEqualByComparingTo("0.0000");
        assertThat(merchantDebits).isEqualByComparingTo("0.0000");
        assertThat(merchantCredits).isEqualByComparingTo("100.0000");
    }

    @Test
    void shouldEnforceUniqueKeyConstraints() {
        Transaction tx1 = Transaction.builder()
                .transactionType(TransactionType.PAYMENT)
                .idempotencyKey("idem-duplicate-check")
                .transactionReference("ref-tx-1")
                .totalAmount(BigDecimal.TEN)
                .currency("USD")
                .build();

        Transaction tx2 = Transaction.builder()
                .transactionType(TransactionType.PAYMENT)
                .idempotencyKey("idem-duplicate-check") // Duplicate idempotency key
                .transactionReference("ref-tx-2")
                .totalAmount(BigDecimal.TEN)
                .currency("USD")
                .build();

        transactionRepository.save(tx1);

        assertThatThrownBy(() -> transactionRepository.saveAndFlush(tx2))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
