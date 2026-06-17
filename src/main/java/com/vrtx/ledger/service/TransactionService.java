package com.vrtx.ledger.service;

import com.vrtx.ledger.api.dto.request.PaymentRequest;
import com.vrtx.ledger.api.dto.request.RefundRequest;
import com.vrtx.ledger.api.dto.request.SettlementRequest;
import com.vrtx.ledger.api.dto.request.TransferRequest;
import com.vrtx.ledger.api.dto.response.LedgerResponse;
import com.vrtx.ledger.api.dto.response.TransactionResponse;
import com.vrtx.ledger.domain.account.Account;
import com.vrtx.ledger.domain.account.AccountRepository;
import com.vrtx.ledger.domain.transaction.*;
import com.vrtx.ledger.exception.DuplicateTransactionException;
import com.vrtx.ledger.exception.InsufficientBalanceException;
import com.vrtx.ledger.exception.ResourceNotFoundException;
import com.vrtx.ledger.exception.TransactionValidationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final TransactionEntryRepository transactionEntryRepository;
    private final AccountRepository accountRepository;
    private final TransactionValidator transactionValidator;
    private final IdempotencyService idempotencyService;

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

    @Transactional
    public TransactionResponse processPayment(PaymentRequest request) {
        log.info("Processing payment with idempotency key: {}", request.getIdempotencyKey());

        // 1. Check idempotency
        idempotencyService.checkIdempotency(request.getIdempotencyKey());

        // 2. Lock and retrieve payer and merchant accounts
        Account payerAccount = accountRepository.findByIdWithLock(request.getPayerAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Payer account not found: " + request.getPayerAccountId()));
        Account merchantAccount = accountRepository.findByIdWithLock(request.getMerchantAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Merchant account not found: " + request.getMerchantAccountId()));

        // 3. Validate accounts are active and currency matches
        transactionValidator.validateAccountActiveAndCurrency(payerAccount, request.getCurrency());
        transactionValidator.validateAccountActiveAndCurrency(merchantAccount, request.getCurrency());

        // 4. Calculate fee if provided
        BigDecimal feeAmount = request.getFeeAmount() != null ? request.getFeeAmount() : BigDecimal.ZERO;
        Account feeAccount = null;
        if (feeAmount.compareTo(BigDecimal.ZERO) > 0) {
            if (request.getFeeAccountId() == null) {
                throw new TransactionValidationException("Fee account required when fee amount is specified");
            }
            feeAccount = accountRepository.findByIdWithLock(request.getFeeAccountId())
                    .orElseThrow(() -> new ResourceNotFoundException("Fee account not found: " + request.getFeeAccountId()));
            transactionValidator.validateAccountActiveAndCurrency(feeAccount, request.getCurrency());
        }

        // Validate fee amount is not negative
        if (feeAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new TransactionValidationException("Fee amount cannot be negative");
        }

        BigDecimal merchantAmount = request.getAmount().subtract(feeAmount);
        if (merchantAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new TransactionValidationException("Amount must be greater than or equal to fee amount");
        }

        // 5. Check payer balance
        BigDecimal payerBalance = calculateBalance(payerAccount.getId());
        if (payerBalance.compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    String.format("Insufficient balance. Available: %s, Required: %s",
                            payerBalance, request.getAmount())
            );
        }

        // 6. Create payment transaction
        Transaction transaction = Transaction.builder()
                .transactionType(TransactionType.PAYMENT)
                .idempotencyKey(request.getIdempotencyKey())
                .description(request.getDescription())
                .totalAmount(request.getAmount())
                .currency(request.getCurrency())
                .metadata(request.getMetadata())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        // 7. Add double entries
        // Debit: Payer account
        TransactionEntry debitEntry = TransactionEntry.builder()
                .account(payerAccount)
                .entryType(EntryType.DEBIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Payment of " + request.getAmount() + " " + request.getCurrency())
                .build();
        transaction.addEntry(debitEntry);

        // Credit: Merchant account (amount minus fee)
        TransactionEntry merchantCredit = TransactionEntry.builder()
                .account(merchantAccount)
                .entryType(EntryType.CREDIT)
                .amount(merchantAmount)
                .currency(request.getCurrency())
                .description("Payment received of " + merchantAmount + " " + request.getCurrency())
                .build();
        transaction.addEntry(merchantCredit);

        // Credit: Fee account if applicable
        if (feeAmount.compareTo(BigDecimal.ZERO) > 0 && feeAccount != null) {
            TransactionEntry feeEntry = TransactionEntry.builder()
                    .account(feeAccount)
                    .entryType(EntryType.CREDIT)
                    .amount(feeAmount)
                    .currency(request.getCurrency())
                    .description("Fee collected of " + feeAmount + " " + request.getCurrency())
                    .build();
            transaction.addEntry(feeEntry);
        }

        // 8. Validate double-entry balance
        transactionValidator.validateTransactionBalance(transaction);

        // 9. Save transaction
        Transaction savedTransaction = transactionRepository.save(transaction);

        // 10. Save idempotency key
        idempotencyService.saveIdempotencyKey(request.getIdempotencyKey(), savedTransaction.getId(), 24);

        log.info("Payment processed successfully. Transaction ID: {}", savedTransaction.getId());
        return mapToResponse(savedTransaction);
    }

    @Transactional
    public TransactionResponse processRefund(RefundRequest request) {
        log.info("Processing refund with idempotency key: {}", request.getIdempotencyKey());

        // 1. Check idempotency
        idempotencyService.checkIdempotency(request.getIdempotencyKey());

        // 2. Find original transaction
        Transaction originalTransaction = transactionRepository.findById(request.getOriginalTransactionId())
                .orElseThrow(() -> new ResourceNotFoundException("Original transaction not found: " + request.getOriginalTransactionId()));

        // 3. Validate original transaction status
        if (originalTransaction.getStatus() != TransactionStatus.COMPLETED) {
            throw new TransactionValidationException("Only completed transactions can be refunded");
        }

        // 4. Check if already refunded
        transactionRepository.findByLinkedTransactionId(request.getOriginalTransactionId())
                .ifPresent(t -> {
                    throw new DuplicateTransactionException("Transaction already refunded. Refund Transaction ID: " + t.getId());
                });

        // 5. Lock and load accounts
        Account merchantAccount = accountRepository.findByIdWithLock(request.getMerchantAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Merchant account not found: " + request.getMerchantAccountId()));
        Account customerAccount = accountRepository.findByIdWithLock(request.getCustomerAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Customer account not found: " + request.getCustomerAccountId()));

        // 6. Validate accounts
        transactionValidator.validateAccountActiveAndCurrency(merchantAccount, request.getCurrency());
        transactionValidator.validateAccountActiveAndCurrency(customerAccount, request.getCurrency());

        // 7. Check merchant balance for refund
        BigDecimal merchantBalance = calculateBalance(merchantAccount.getId());
        if (merchantBalance.compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    String.format("Merchant has insufficient balance for refund. Available: %s, Required: %s",
                            merchantBalance, request.getAmount())
            );
        }

        // 8. Create refund transaction
        Transaction refundTransaction = Transaction.builder()
                .transactionType(TransactionType.REFUND)
                .idempotencyKey(request.getIdempotencyKey())
                .description(request.getDescription())
                .totalAmount(request.getAmount())
                .currency(request.getCurrency())
                .linkedTransactionId(request.getOriginalTransactionId())
                .metadata(request.getMetadata())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        // 9. Add entries (Debit Merchant, Credit Customer)
        TransactionEntry debitEntry = TransactionEntry.builder()
                .account(merchantAccount)
                .entryType(EntryType.DEBIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Refund to customer")
                .build();
        refundTransaction.addEntry(debitEntry);

        TransactionEntry creditEntry = TransactionEntry.builder()
                .account(customerAccount)
                .entryType(EntryType.CREDIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Refund from merchant")
                .build();
        refundTransaction.addEntry(creditEntry);

        // 10. Validate double-entry balance
        transactionValidator.validateTransactionBalance(refundTransaction);

        // 11. Save refund
        Transaction savedRefund = transactionRepository.save(refundTransaction);

        // 12. Update original transaction status to REVERSED
        originalTransaction.setStatus(TransactionStatus.REVERSED);
        transactionRepository.save(originalTransaction);

        // 13. Save idempotency key
        idempotencyService.saveIdempotencyKey(request.getIdempotencyKey(), savedRefund.getId(), 24);

        log.info("Refund processed successfully. Transaction ID: {}", savedRefund.getId());
        return mapToResponse(savedRefund);
    }

    @Transactional
    public TransactionResponse processTransfer(TransferRequest request) {
        log.info("Processing transfer with idempotency key: {}", request.getIdempotencyKey());

        // 1. Check idempotency
        idempotencyService.checkIdempotency(request.getIdempotencyKey());

        // 2. Lock and load accounts
        Account sourceAccount = accountRepository.findByIdWithLock(request.getSourceAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Source account not found: " + request.getSourceAccountId()));
        Account destinationAccount = accountRepository.findByIdWithLock(request.getDestinationAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Destination account not found: " + request.getDestinationAccountId()));

        // 3. Validate accounts
        transactionValidator.validateAccountActiveAndCurrency(sourceAccount, request.getCurrency());
        transactionValidator.validateAccountActiveAndCurrency(destinationAccount, request.getCurrency());

        // 4. Check source balance
        BigDecimal sourceBalance = calculateBalance(sourceAccount.getId());
        if (sourceBalance.compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    String.format("Insufficient balance for transfer. Available: %s, Required: %s",
                            sourceBalance, request.getAmount())
            );
        }

        // 5. Create transfer transaction
        Transaction transaction = Transaction.builder()
                .transactionType(TransactionType.TRANSFER)
                .idempotencyKey(request.getIdempotencyKey())
                .description(request.getDescription())
                .totalAmount(request.getAmount())
                .currency(request.getCurrency())
                .metadata(request.getMetadata())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        // 6. Add entries (Debit Source, Credit Destination)
        TransactionEntry debitEntry = TransactionEntry.builder()
                .account(sourceAccount)
                .entryType(EntryType.DEBIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Transfer to " + destinationAccount.getAccountName())
                .build();
        transaction.addEntry(debitEntry);

        TransactionEntry creditEntry = TransactionEntry.builder()
                .account(destinationAccount)
                .entryType(EntryType.CREDIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Transfer from " + sourceAccount.getAccountName())
                .build();
        transaction.addEntry(creditEntry);

        // 7. Validate double-entry balance
        transactionValidator.validateTransactionBalance(transaction);

        // 8. Save transaction
        Transaction savedTransaction = transactionRepository.save(transaction);

        // 9. Save idempotency key
        idempotencyService.saveIdempotencyKey(request.getIdempotencyKey(), savedTransaction.getId(), 24);

        log.info("Transfer processed successfully. Transaction ID: {}", savedTransaction.getId());
        return mapToResponse(savedTransaction);
    }

    @Transactional
    public TransactionResponse processSettlement(SettlementRequest request) {
        log.info("Processing settlement with idempotency key: {}", request.getIdempotencyKey());

        // 1. Check idempotency
        idempotencyService.checkIdempotency(request.getIdempotencyKey());

        // 2. Lock and load accounts
        Account merchantAccount = accountRepository.findByIdWithLock(request.getMerchantAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Merchant account not found: " + request.getMerchantAccountId()));
        Account settlementAccount = accountRepository.findByIdWithLock(request.getSettlementAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Settlement account not found: " + request.getSettlementAccountId()));

        // 3. Validate accounts
        transactionValidator.validateAccountActiveAndCurrency(merchantAccount, request.getCurrency());
        transactionValidator.validateAccountActiveAndCurrency(settlementAccount, request.getCurrency());

        // 4. Check merchant balance
        BigDecimal merchantBalance = calculateBalance(merchantAccount.getId());
        if (merchantBalance.compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    String.format("Merchant has insufficient balance for settlement. Available: %s, Required: %s",
                            merchantBalance, request.getAmount())
            );
        }

        // 5. Create settlement transaction
        Transaction transaction = Transaction.builder()
                .transactionType(TransactionType.SETTLEMENT)
                .idempotencyKey(request.getIdempotencyKey())
                .description(request.getDescription())
                .totalAmount(request.getAmount())
                .currency(request.getCurrency())
                .metadata(request.getMetadata())
                .status(TransactionStatus.COMPLETED)
                .completedAt(OffsetDateTime.now())
                .build();

        // 6. Add entries (Debit Merchant, Credit Settlement)
        TransactionEntry debitEntry = TransactionEntry.builder()
                .account(merchantAccount)
                .entryType(EntryType.DEBIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Settlement to settlement account")
                .build();
        transaction.addEntry(debitEntry);

        TransactionEntry creditEntry = TransactionEntry.builder()
                .account(settlementAccount)
                .entryType(EntryType.CREDIT)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .description("Settlement from merchant")
                .build();
        transaction.addEntry(creditEntry);

        // 7. Validate double-entry balance
        transactionValidator.validateTransactionBalance(transaction);

        // 8. Save transaction
        Transaction savedTransaction = transactionRepository.save(transaction);

        // 9. Save idempotency key
        idempotencyService.saveIdempotencyKey(request.getIdempotencyKey(), savedTransaction.getId(), 24);

        log.info("Settlement processed successfully. Transaction ID: {}", savedTransaction.getId());
        return mapToResponse(savedTransaction);
    }

    @Transactional(readOnly = true)
    public LedgerResponse getAccountLedger(UUID accountId, int page, int size) {
        log.info("Fetching ledger for account: {}", accountId);

        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + accountId));

        Pageable pageable = PageRequest.of(page, size);
        Page<Transaction> transactionPage = transactionRepository.findTransactionsByAccountId(accountId, pageable);

        // Calculate balance
        BigDecimal balance = calculateBalance(accountId);
        BigDecimal totalDebits = calculateTotalDebits(accountId);
        BigDecimal totalCredits = calculateTotalCredits(accountId);

        List<LedgerResponse.LedgerEntry> entries = transactionPage.getContent().stream()
                .flatMap(t -> t.getEntries().stream()
                        .filter(e -> e.getAccount().getId().equals(accountId))
                        .map(e -> LedgerResponse.LedgerEntry.builder()
                                .transactionId(t.getId())
                                .transactionReference(t.getTransactionReference())
                                .transactionType(t.getTransactionType().name())
                                .entryType(e.getEntryType().name())
                                .amount(e.getAmount())
                                .currency(e.getCurrency())
                                .description(e.getDescription())
                                .timestamp(e.getCreatedAt())
                                .build()))
                .collect(Collectors.toList());

        return LedgerResponse.builder()
                .accountId(account.getId())
                .accountNumber(account.getAccountNumber())
                .accountName(account.getAccountName())
                .balance(balance)
                .totalDebits(totalDebits)
                .totalCredits(totalCredits)
                .currency(account.getCurrency())
                .transactions(entries)
                .page(page)
                .size(size)
                .totalElements(transactionPage.getTotalElements())
                .totalPages(transactionPage.getTotalPages())
                .build();
    }

    public void validateTransaction(Transaction transaction) {
        transactionValidator.validateTransactionBalance(transaction);
    }

    public void validateAccountActiveAndCurrency(Account account, String currency) {
        transactionValidator.validateAccountActiveAndCurrency(account, currency);
    }

    private TransactionResponse mapToResponse(Transaction transaction) {
        List<TransactionResponse.EntryResponse> entries = transaction.getEntries().stream()
                .map(e -> TransactionResponse.EntryResponse.builder()
                        .accountId(e.getAccount().getId())
                        .accountName(e.getAccount().getAccountName())
                        .entryType(e.getEntryType().name())
                        .amount(e.getAmount())
                        .currency(e.getCurrency())
                        .description(e.getDescription())
                        .build())
                .collect(Collectors.toList());

        return TransactionResponse.builder()
                .transactionId(transaction.getId())
                .transactionReference(transaction.getTransactionReference())
                .transactionType(transaction.getTransactionType().name())
                .status(transaction.getStatus())
                .description(transaction.getDescription())
                .totalAmount(transaction.getTotalAmount())
                .currency(transaction.getCurrency())
                .entries(entries)
                .createdAt(transaction.getCreatedAt())
                .completedAt(transaction.getCompletedAt())
                .build();
    }
}
