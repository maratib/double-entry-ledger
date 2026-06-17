package com.vrtx.ledger.service;

import com.vrtx.ledger.domain.idempotency.IdempotencyKey;
import com.vrtx.ledger.domain.idempotency.IdempotencyKeyRepository;
import com.vrtx.ledger.exception.DuplicateTransactionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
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
}
