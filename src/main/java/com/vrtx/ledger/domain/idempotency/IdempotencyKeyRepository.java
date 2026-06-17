package com.vrtx.ledger.domain.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {

    Optional<IdempotencyKey> findByKeyValue(String keyValue);

    @Query("SELECT ik FROM IdempotencyKey ik WHERE ik.keyValue = :keyValue AND ik.expiresAt > :now")
    Optional<IdempotencyKey> findActiveByKeyValue(
            @Param("keyValue") String keyValue,
            @Param("now") OffsetDateTime now);

    @Query("SELECT ik FROM IdempotencyKey ik WHERE ik.keyValue = :keyValue AND ik.expiresAt <= :now")
    Optional<IdempotencyKey> findExpiredByKeyValue(
            @Param("keyValue") String keyValue,
            @Param("now") OffsetDateTime now);

    @Query("SELECT ik FROM IdempotencyKey ik WHERE ik.transactionId = :transactionId")
    Optional<IdempotencyKey> findByTransactionId(@Param("transactionId") UUID transactionId);

    @Query("SELECT ik FROM IdempotencyKey ik WHERE ik.expiresAt < :now")
    List<IdempotencyKey> findAllExpired(@Param("now") OffsetDateTime now);

    @Query("SELECT COUNT(ik) FROM IdempotencyKey ik WHERE ik.expiresAt < :now")
    long countExpired(@Param("now") OffsetDateTime now);

    @Modifying
    @Transactional
    @Query("DELETE FROM IdempotencyKey ik WHERE ik.expiresAt < :now")
    void deleteAllExpired(@Param("now") OffsetDateTime now);

    @Modifying
    @Transactional
    @Query("UPDATE IdempotencyKey ik SET ik.expiresAt = :newExpiry WHERE ik.keyValue = :keyValue")
    void updateExpiryByKeyValue(
            @Param("keyValue") String keyValue,
            @Param("newExpiry") OffsetDateTime newExpiry);

    boolean existsByKeyValue(String keyValue);

    @Query("SELECT ik.transactionId FROM IdempotencyKey ik WHERE ik.keyValue = :keyValue")
    Optional<UUID> findTransactionIdByKeyValue(@Param("keyValue") String keyValue);
}
