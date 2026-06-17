package com.vrtx.ledger.service;

import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.transaction.*;
import com.vrtx.ledger.exception.TransactionValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private TransactionEntryRepository transactionEntryRepository;

    @Mock
    private AccountRepository accountRepository;

    @Spy
    private TransactionValidator transactionValidator = new TransactionValidator();

    @InjectMocks
    private TransactionService transactionService;

    private UUID accountId;
    private Account activeAccount;
    private Account inactiveAccount;

    @BeforeEach
    void setUp() {
        accountId = UUID.randomUUID();
        activeAccount = Account.builder()
                .id(accountId)
                .accountNumber("ACC-1")
                .isActive(true)
                .currency("USD")
                .build();

        inactiveAccount = Account.builder()
                .id(UUID.randomUUID())
                .accountNumber("ACC-2")
                .isActive(false)
                .currency("USD")
                .build();
    }

    @Test
    void shouldCalculateBalanceSuccessfully() {
        when(transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.CREDIT))
                .thenReturn(new BigDecimal("150.00"));
        when(transactionRepository.calculateTotalByAccountAndEntryType(accountId, EntryType.DEBIT))
                .thenReturn(new BigDecimal("50.00"));

        BigDecimal balance = transactionService.calculateBalance(accountId);
        assertThat(balance).isEqualByComparingTo("100.00");
    }

    @Test
    void shouldValidateBalancedTransactionSuccessfully() {
        Transaction transaction = Transaction.builder()
                .totalAmount(new BigDecimal("100.00"))
                .currency("USD")
                .idempotencyKey("idem-1")
                .build();

        TransactionEntry entry1 = TransactionEntry.builder()
                .amount(new BigDecimal("100.00"))
                .entryType(EntryType.DEBIT)
                .build();

        TransactionEntry entry2 = TransactionEntry.builder()
                .amount(new BigDecimal("100.00"))
                .entryType(EntryType.CREDIT)
                .build();

        transaction.addEntry(entry1);
        transaction.addEntry(entry2);

        transactionService.validateTransaction(transaction);
    }

    @Test
    void shouldThrowExceptionForUnbalancedTransaction() {
        Transaction transaction = Transaction.builder()
                .totalAmount(new BigDecimal("100.00"))
                .currency("USD")
                .idempotencyKey("idem-1")
                .build();

        TransactionEntry entry1 = TransactionEntry.builder()
                .amount(new BigDecimal("100.00"))
                .entryType(EntryType.DEBIT)
                .build();

        TransactionEntry entry2 = TransactionEntry.builder()
                .amount(new BigDecimal("99.00"))
                .entryType(EntryType.CREDIT)
                .build();

        transaction.addEntry(entry1);
        transaction.addEntry(entry2);

        assertThatThrownBy(() -> transactionService.validateTransaction(transaction))
                .isInstanceOf(TransactionValidationException.class)
                .hasMessageContaining("Transaction unbalanced");
    }

    @Test
    void shouldThrowExceptionForNegativeEntryAmount() {
        Transaction transaction = Transaction.builder()
                .totalAmount(new BigDecimal("100.00"))
                .currency("USD")
                .idempotencyKey("idem-1")
                .build();

        TransactionEntry entry1 = TransactionEntry.builder()
                .amount(new BigDecimal("-100.00"))
                .entryType(EntryType.DEBIT)
                .build();

        TransactionEntry entry2 = TransactionEntry.builder()
                .amount(new BigDecimal("-100.00"))
                .entryType(EntryType.CREDIT)
                .build();

        transaction.addEntry(entry1);
        transaction.addEntry(entry2);

        assertThatThrownBy(() -> transactionService.validateTransaction(transaction))
                .isInstanceOf(TransactionValidationException.class)
                .hasMessageContaining("Entry amount must be greater than zero");
    }

    @Test
    void shouldValidateActiveAccountSuccessfully() {
        transactionService.validateAccountActiveAndCurrency(activeAccount, "USD");
        transactionService.validateAccountActiveAndCurrency(activeAccount, "usd");
    }

    @Test
    void shouldThrowExceptionForInactiveAccount() {
        assertThatThrownBy(() -> transactionService.validateAccountActiveAndCurrency(inactiveAccount, "USD"))
                .isInstanceOf(TransactionValidationException.class)
                .hasMessageContaining("Account is inactive");
    }

    @Test
    void shouldThrowExceptionForCurrencyMismatch() {
        assertThatThrownBy(() -> transactionService.validateAccountActiveAndCurrency(activeAccount, "EUR"))
                .isInstanceOf(TransactionValidationException.class)
                .hasMessageContaining("Currency mismatch");
    }
}
