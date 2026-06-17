package com.vrtx.ledger.service;

import com.vrtx.ledger.BaseIT;
import com.vrtx.ledger.domain.idempotency.IdempotencyKey;
import com.vrtx.ledger.domain.idempotency.IdempotencyKeyRepository;
import com.vrtx.ledger.exception.DuplicateTransactionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class IdempotencyServiceIT extends BaseIT {

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @BeforeEach
    void setUp() {
        idempotencyKeyRepository.deleteAll();
    }

    @Test
    void shouldSaveAndRetrieveIdempotencyKey() {
        String key = "test-key-123";
        UUID txId = UUID.randomUUID();

        // 1. Initially check should not throw exception
        idempotencyService.checkIdempotency(key);

        // 2. Save key
        idempotencyService.saveIdempotencyKey(key, txId, 24);

        // 3. Verify in repository
        Optional<IdempotencyKey> keyOpt = idempotencyKeyRepository.findByKeyValue(key);
        assertThat(keyOpt).isPresent();
        assertThat(keyOpt.get().getTransactionId()).isEqualTo(txId);

        // 4. Checking again should throw DuplicateTransactionException
        assertThatThrownBy(() -> idempotencyService.checkIdempotency(key))
                .isInstanceOf(DuplicateTransactionException.class)
                .hasMessageContaining("Duplicate transaction detected for key: " + key);
    }

    @Test
    void shouldIgnoreNullOrBlankKeys() {
        // Checking null/blank should not throw exception
        idempotencyService.checkIdempotency(null);
        idempotencyService.checkIdempotency("");
        idempotencyService.checkIdempotency("   ");

        // Saving null/blank should not write to DB
        idempotencyService.saveIdempotencyKey(null, UUID.randomUUID(), 24);
        assertThat(idempotencyKeyRepository.count()).isEqualTo(0);
    }

    @Test
    void shouldAllowExpiredKeysToBeDeduplicated() {
        String key = "expired-key-123";
        UUID txId = UUID.randomUUID();

        // Save an expired key manually
        IdempotencyKey expired = IdempotencyKey.builder()
                .keyValue(key)
                .transactionId(txId)
                .expiresAt(OffsetDateTime.now().minusMinutes(5))
                .build();
        idempotencyKeyRepository.save(expired);

        // checkIdempotency should not throw on an expired key
        idempotencyService.checkIdempotency(key);

        // Cleanup expired
        long count = idempotencyKeyRepository.countExpired(OffsetDateTime.now());
        assertThat(count).isEqualTo(1);

        idempotencyKeyRepository.deleteAllExpired(OffsetDateTime.now());
        assertThat(idempotencyKeyRepository.findByKeyValue(key)).isEmpty();
    }
}
