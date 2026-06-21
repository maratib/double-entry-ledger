package com.vrtx.ledger.service;

import com.vrtx.ledger.domain.idempotency.IdempotencyKey;
import com.vrtx.ledger.domain.idempotency.IdempotencyKeyRepository;
import com.vrtx.ledger.exception.DuplicateTransactionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class IdempotencyService {

    private final IdempotencyKeyRepository idempotencyKeyRepository;

    @Transactional(readOnly = true)
    public void checkIdempotency(String keyValue) {
        log.info("Checking idempotency for key: {}", keyValue);
        if (keyValue == null || keyValue.isBlank()) {
            return;
        }
        idempotencyKeyRepository.findActiveByKeyValue(keyValue, OffsetDateTime.now())
                .ifPresent(key -> {
                    log.warn("Duplicate request detected for key: {}", keyValue);
                    throw new DuplicateTransactionException(
                            "Duplicate transaction detected for key: " + keyValue
                    );
                });
    }

    @Transactional
    public void saveIdempotencyKey(String keyValue, UUID transactionId, int expiryHours) {
        log.info("Saving idempotency key: {} for transaction: {}", keyValue, transactionId);
        if (keyValue == null || keyValue.isBlank()) {
            return;
        }
        IdempotencyKey idempotencyKey = IdempotencyKey.builder()
                .keyValue(keyValue)
                .transactionId(transactionId)
                .expiresAt(OffsetDateTime.now().plusHours(expiryHours))
                .build();
        idempotencyKeyRepository.save(idempotencyKey);
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyKey> checkActiveKey(String keyValue) {
        if (keyValue == null || keyValue.isBlank()) {
            return Optional.empty();
        }
        return idempotencyKeyRepository.findActiveByKeyValue(keyValue, OffsetDateTime.now());
    }

    @Transactional
    public void checkOrReserve(String keyValue, int expiryHours) {
        log.info("Checking or reserving idempotency key inside transaction: {}", keyValue);
        if (keyValue == null || keyValue.isBlank()) {
            return;
        }

        // 1. Look up existing key
        Optional<IdempotencyKey> existingOpt = idempotencyKeyRepository.findByKeyValue(keyValue);
        if (existingOpt.isPresent()) {
            IdempotencyKey existing = existingOpt.get();
            if (existing.getExpiresAt().isBefore(OffsetDateTime.now())) {
                // Key has expired, delete it and let the request proceed
                log.info("Deleting expired idempotency key: {}", keyValue);
                idempotencyKeyRepository.delete(existing);
                idempotencyKeyRepository.flush();
            } else {
                // Key is active
                if (existing.getTransactionId() != null) {
                    log.info("Duplicate request detected for completed transaction inside transaction. Key: {}, TxID: {}", keyValue, existing.getTransactionId());
                    // Since it is completed, throw duplicate so the caller gets constraint-like behavior or replays
                    throw new DuplicateTransactionException("Duplicate transaction detected for key: " + keyValue);
                } else {
                    log.warn("Duplicate request detected for in-progress transaction inside transaction. Key: {}", keyValue);
                    throw new DuplicateTransactionException(
                            "Transaction is already in progress for key: " + keyValue
                    );
                }
            }
        }

        // 2. Try to insert new key as in-progress (transactionId = null)
        IdempotencyKey newKey = IdempotencyKey.builder()
                .keyValue(keyValue)
                .transactionId(null)
                .expiresAt(OffsetDateTime.now().plusHours(expiryHours))
                .build();

        idempotencyKeyRepository.saveAndFlush(newKey);
        log.info("Reserved idempotency key: {}", keyValue);
    }

    @Transactional
    public void updateTransactionId(String keyValue, UUID transactionId) {
        log.info("Updating idempotency key: {} with transaction ID: {}", keyValue, transactionId);
        if (keyValue == null || keyValue.isBlank()) {
            return;
        }
        idempotencyKeyRepository.findByKeyValue(keyValue)
                .ifPresent(key -> {
                    key.setTransactionId(transactionId);
                    idempotencyKeyRepository.save(key);
                });
    }

    @Transactional
    public void releaseKey(String keyValue) {
        log.info("Releasing idempotency key: {}", keyValue);
        if (keyValue == null || keyValue.isBlank()) {
            return;
        }
        idempotencyKeyRepository.findByKeyValue(keyValue)
                .ifPresent(key -> {
                    if (key.getTransactionId() == null) {
                        idempotencyKeyRepository.delete(key);
                        idempotencyKeyRepository.flush();
                    }
                });
    }
}
