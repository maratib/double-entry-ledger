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
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final TransactionEntryRepository transactionEntryRepository;
    private final AccountRepository accountRepository;
    private final TransactionValidator transactionValidator;
    private final IdempotencyService idempotencyService;
    private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    private final java.util.concurrent.ConcurrentHashMap<String, Object> activeKeys = new java.util.concurrent.ConcurrentHashMap<>();

    public TransactionService(
            TransactionRepository transactionRepository,
            TransactionEntryRepository transactionEntryRepository,
            AccountRepository accountRepository,
            TransactionValidator transactionValidator,
            IdempotencyService idempotencyService,
            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.transactionRepository = transactionRepository;
        this.transactionEntryRepository = transactionEntryRepository;
        this.accountRepository = accountRepository;
        this.transactionValidator = transactionValidator;
        this.idempotencyService = idempotencyService;
        this.transactionTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    public Optional<Transaction> findCompletedTransactionByIdempotencyKey(String idempotencyKey) {
        return transactionRepository.findByIdempotencyKey(idempotencyKey);
    }

    @FunctionalInterface
    public interface TransactionFlow<REQ> {
        Transaction execute(Map<UUID, Account> lockedAccounts, REQ request);
    }

    private <REQ> TransactionResponse executeWithLocks(
            List<UUID> accountIds,
            REQ request,
            TransactionFlow<REQ> flow) {

        List<UUID> sortedIds = accountIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .collect(Collectors.toList());

        Map<UUID, Account> lockedAccounts = new LinkedHashMap<>();
        for (UUID id : sortedIds) {
            Account account = accountRepository.findByIdWithLock(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + id));
            lockedAccounts.put(id, account);
        }

        Transaction transaction = flow.execute(lockedAccounts, request);

        transactionValidator.validateTransactionBalance(transaction);

        Transaction savedTransaction = transactionRepository.save(transaction);

        return mapToResponse(savedTransaction);
    }

    private <REQ> TransactionResponse executeTransactionFlow(
            String idempotencyKey,
            List<UUID> accountIds,
            REQ request,
            TransactionFlow<REQ> flow) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return transactionTemplate.execute(status -> executeWithLocks(accountIds, request, flow));
        }

        Object lock = activeKeys.computeIfAbsent(idempotencyKey, k -> new Object());
        synchronized (lock) {
            try {
                // 1. Check if completed or in-progress first (read-only lookup)
                Optional<com.vrtx.ledger.domain.idempotency.IdempotencyKey> existingKeyOpt = idempotencyService.checkActiveKey(idempotencyKey);
                if (existingKeyOpt.isPresent()) {
                    com.vrtx.ledger.domain.idempotency.IdempotencyKey key = existingKeyOpt.get();
                    if (key.getTransactionId() != null) {
                        Transaction existingTx = transactionRepository.findById(key.getTransactionId())
                                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found for ID: " + key.getTransactionId()));
                        return mapToResponse(existingTx);
                    } else {
                        throw new DuplicateTransactionException("Transaction is already in progress for key: " + idempotencyKey);
                    }
                }

                // 2. Start transaction and execute logic
                return transactionTemplate.execute(status -> {
                    idempotencyService.checkOrReserve(idempotencyKey, 24);

                    TransactionResponse response = executeWithLocks(accountIds, request, flow);

                    idempotencyService.updateTransactionId(idempotencyKey, response.getTransactionId());

                    return response;
                });
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                log.info("Conflict detected on idempotency key: {}", idempotencyKey);
                // The transactionTemplate transaction has already failed and rolled back.
                // We use findCompletedTransactionByIdempotencyKey to read from the database using a separate connection.
                Optional<Transaction> completedTx = findCompletedTransactionByIdempotencyKey(idempotencyKey);
                if (completedTx.isPresent()) {
                    return mapToResponse(completedTx.get());
                } else {
                    throw new DuplicateTransactionException("Transaction is already in progress for key: " + idempotencyKey);
                }
            } finally {
                activeKeys.remove(idempotencyKey);
            }
        }
    }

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

    public TransactionResponse processPayment(PaymentRequest request) {
        log.info("Processing payment with idempotency key: {}", request.getIdempotencyKey());

        List<UUID> accountIds = new ArrayList<>();
        accountIds.add(request.getPayerAccountId());
        accountIds.add(request.getMerchantAccountId());
        if (request.getFeeAmount() != null && request.getFeeAmount().compareTo(BigDecimal.ZERO) > 0) {
            accountIds.add(request.getFeeAccountId());
        }

        return executeTransactionFlow(
                request.getIdempotencyKey(),
                accountIds,
                request,
                (lockedAccounts, req) -> {
                    Account payerAccount = lockedAccounts.get(req.getPayerAccountId());
                    Account merchantAccount = lockedAccounts.get(req.getMerchantAccountId());

                    transactionValidator.validateAccountActiveAndCurrency(payerAccount, req.getCurrency());
                    transactionValidator.validateAccountActiveAndCurrency(merchantAccount, req.getCurrency());

                    BigDecimal feeAmount = req.getFeeAmount() != null ? req.getFeeAmount() : BigDecimal.ZERO;
                    Account feeAccount = null;
                    if (feeAmount.compareTo(BigDecimal.ZERO) > 0) {
                        if (req.getFeeAccountId() == null) {
                            throw new TransactionValidationException("Fee account required when fee amount is specified");
                        }
                        feeAccount = lockedAccounts.get(req.getFeeAccountId());
                        transactionValidator.validateAccountActiveAndCurrency(feeAccount, req.getCurrency());
                    }

                    if (feeAmount.compareTo(BigDecimal.ZERO) < 0) {
                        throw new TransactionValidationException("Fee amount cannot be negative");
                    }

                    BigDecimal merchantAmount = req.getAmount().subtract(feeAmount);
                    if (merchantAmount.compareTo(BigDecimal.ZERO) < 0) {
                        throw new TransactionValidationException("Amount must be greater than or equal to fee amount");
                    }

                    BigDecimal payerBalance = calculateBalance(payerAccount.getId());
                    if (payerBalance.compareTo(req.getAmount()) < 0) {
                        throw new InsufficientBalanceException(
                                String.format("Insufficient balance. Available: %s, Required: %s",
                                        payerBalance, req.getAmount())
                        );
                    }

                    Transaction transaction = Transaction.builder()
                            .transactionType(TransactionType.PAYMENT)
                            .idempotencyKey(req.getIdempotencyKey())
                            .description(req.getDescription())
                            .totalAmount(req.getAmount())
                            .currency(req.getCurrency())
                            .metadata(req.getMetadata())
                            .status(TransactionStatus.COMPLETED)
                            .completedAt(OffsetDateTime.now())
                            .build();

                    TransactionEntry debitEntry = TransactionEntry.builder()
                            .account(payerAccount)
                            .entryType(EntryType.DEBIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Payment of " + req.getAmount() + " " + req.getCurrency())
                            .build();
                    transaction.addEntry(debitEntry);

                    TransactionEntry merchantCredit = TransactionEntry.builder()
                            .account(merchantAccount)
                            .entryType(EntryType.CREDIT)
                            .amount(merchantAmount)
                            .currency(req.getCurrency())
                            .description("Payment received of " + merchantAmount + " " + req.getCurrency())
                            .build();
                    transaction.addEntry(merchantCredit);

                    if (feeAmount.compareTo(BigDecimal.ZERO) > 0 && feeAccount != null) {
                        TransactionEntry feeEntry = TransactionEntry.builder()
                                .account(feeAccount)
                                .entryType(EntryType.CREDIT)
                                .amount(feeAmount)
                                .currency(req.getCurrency())
                                .description("Fee collected of " + feeAmount + " " + req.getCurrency())
                                .build();
                        transaction.addEntry(feeEntry);
                    }

                    return transaction;
                }
        );
    }

    public TransactionResponse processRefund(RefundRequest request) {
        log.info("Processing refund with idempotency key: {}", request.getIdempotencyKey());

        List<UUID> accountIds = Arrays.asList(request.getMerchantAccountId(), request.getCustomerAccountId());

        return executeTransactionFlow(
                request.getIdempotencyKey(),
                accountIds,
                request,
                (lockedAccounts, req) -> {
                    Transaction originalTransaction = transactionRepository.findById(req.getOriginalTransactionId())
                            .orElseThrow(() -> new ResourceNotFoundException("Original transaction not found: " + req.getOriginalTransactionId()));

                    if (originalTransaction.getStatus() != TransactionStatus.COMPLETED) {
                        throw new TransactionValidationException("Only completed transactions can be refunded");
                    }

                    transactionRepository.findByLinkedTransactionId(req.getOriginalTransactionId())
                            .ifPresent(t -> {
                                throw new DuplicateTransactionException("Transaction already refunded. Refund Transaction ID: " + t.getId());
                            });

                    Account merchantAccount = lockedAccounts.get(req.getMerchantAccountId());
                    Account customerAccount = lockedAccounts.get(req.getCustomerAccountId());

                    transactionValidator.validateAccountActiveAndCurrency(merchantAccount, req.getCurrency());
                    transactionValidator.validateAccountActiveAndCurrency(customerAccount, req.getCurrency());

                    BigDecimal merchantBalance = calculateBalance(merchantAccount.getId());
                    if (merchantBalance.compareTo(req.getAmount()) < 0) {
                        throw new InsufficientBalanceException(
                                String.format("Merchant has insufficient balance for refund. Available: %s, Required: %s",
                                        merchantBalance, req.getAmount())
                        );
                    }

                    Transaction refundTransaction = Transaction.builder()
                            .transactionType(TransactionType.REFUND)
                            .idempotencyKey(req.getIdempotencyKey())
                            .description(req.getDescription())
                            .totalAmount(req.getAmount())
                            .currency(req.getCurrency())
                            .linkedTransactionId(req.getOriginalTransactionId())
                            .metadata(req.getMetadata())
                            .status(TransactionStatus.COMPLETED)
                            .completedAt(OffsetDateTime.now())
                            .build();

                    TransactionEntry debitEntry = TransactionEntry.builder()
                            .account(merchantAccount)
                            .entryType(EntryType.DEBIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Refund to customer")
                            .build();
                    refundTransaction.addEntry(debitEntry);

                    TransactionEntry creditEntry = TransactionEntry.builder()
                            .account(customerAccount)
                            .entryType(EntryType.CREDIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Refund from merchant")
                            .build();
                    refundTransaction.addEntry(creditEntry);

                    originalTransaction.setStatus(TransactionStatus.REVERSED);
                    transactionRepository.save(originalTransaction);

                    return refundTransaction;
                }
        );
    }

    public TransactionResponse processTransfer(TransferRequest request) {
        log.info("Processing transfer with idempotency key: {}", request.getIdempotencyKey());

        List<UUID> accountIds = Arrays.asList(request.getSourceAccountId(), request.getDestinationAccountId());

        return executeTransactionFlow(
                request.getIdempotencyKey(),
                accountIds,
                request,
                (lockedAccounts, req) -> {
                    Account sourceAccount = lockedAccounts.get(req.getSourceAccountId());
                    Account destinationAccount = lockedAccounts.get(req.getDestinationAccountId());

                    transactionValidator.validateAccountActiveAndCurrency(sourceAccount, req.getCurrency());
                    transactionValidator.validateAccountActiveAndCurrency(destinationAccount, req.getCurrency());

                    BigDecimal sourceBalance = calculateBalance(sourceAccount.getId());
                    if (sourceBalance.compareTo(req.getAmount()) < 0) {
                        throw new InsufficientBalanceException(
                                String.format("Insufficient balance for transfer. Available: %s, Required: %s",
                                        sourceBalance, req.getAmount())
                        );
                    }

                    Transaction transaction = Transaction.builder()
                            .transactionType(TransactionType.TRANSFER)
                            .idempotencyKey(req.getIdempotencyKey())
                            .description(req.getDescription())
                            .totalAmount(req.getAmount())
                            .currency(req.getCurrency())
                            .metadata(req.getMetadata())
                            .status(TransactionStatus.COMPLETED)
                            .completedAt(OffsetDateTime.now())
                            .build();

                    TransactionEntry debitEntry = TransactionEntry.builder()
                            .account(sourceAccount)
                            .entryType(EntryType.DEBIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Transfer to " + destinationAccount.getAccountName())
                            .build();
                    transaction.addEntry(debitEntry);

                    TransactionEntry creditEntry = TransactionEntry.builder()
                            .account(destinationAccount)
                            .entryType(EntryType.CREDIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Transfer from " + sourceAccount.getAccountName())
                            .build();
                    transaction.addEntry(creditEntry);

                    return transaction;
                }
        );
    }

    public TransactionResponse processSettlement(SettlementRequest request) {
        log.info("Processing settlement with idempotency key: {}", request.getIdempotencyKey());

        List<UUID> accountIds = Arrays.asList(request.getMerchantAccountId(), request.getSettlementAccountId());

        return executeTransactionFlow(
                request.getIdempotencyKey(),
                accountIds,
                request,
                (lockedAccounts, req) -> {
                    Account merchantAccount = lockedAccounts.get(req.getMerchantAccountId());
                    Account settlementAccount = lockedAccounts.get(req.getSettlementAccountId());

                    transactionValidator.validateAccountActiveAndCurrency(merchantAccount, req.getCurrency());
                    transactionValidator.validateAccountActiveAndCurrency(settlementAccount, req.getCurrency());

                    BigDecimal merchantBalance = calculateBalance(merchantAccount.getId());
                    if (merchantBalance.compareTo(req.getAmount()) < 0) {
                        throw new InsufficientBalanceException(
                                String.format("Merchant has insufficient balance for settlement. Available: %s, Required: %s",
                                        merchantBalance, req.getAmount())
                        );
                    }

                    Transaction transaction = Transaction.builder()
                            .transactionType(TransactionType.SETTLEMENT)
                            .idempotencyKey(req.getIdempotencyKey())
                            .description(req.getDescription())
                            .totalAmount(req.getAmount())
                            .currency(req.getCurrency())
                            .metadata(req.getMetadata())
                            .status(TransactionStatus.COMPLETED)
                            .completedAt(OffsetDateTime.now())
                            .build();

                    TransactionEntry debitEntry = TransactionEntry.builder()
                            .account(merchantAccount)
                            .entryType(EntryType.DEBIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Settlement to settlement account")
                            .build();
                    transaction.addEntry(debitEntry);

                    TransactionEntry creditEntry = TransactionEntry.builder()
                            .account(settlementAccount)
                            .entryType(EntryType.CREDIT)
                            .amount(req.getAmount())
                            .currency(req.getCurrency())
                            .description("Settlement from merchant")
                            .build();
                    transaction.addEntry(creditEntry);

                    return transaction;
                }
        );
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
