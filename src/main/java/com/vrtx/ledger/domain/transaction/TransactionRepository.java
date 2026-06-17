package com.vrtx.ledger.domain.transaction;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByTransactionReference(String transactionReference);

    Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

    @Query("SELECT t FROM Transaction t WHERE t.linkedTransactionId = :transactionId")
    Optional<Transaction> findByLinkedTransactionId(@Param("transactionId") UUID transactionId);

    @Query("SELECT t FROM Transaction t WHERE t.linkedTransactionId = :transactionId AND t.transactionType = :type")
    Optional<Transaction> findByLinkedTransactionIdAndType(
            @Param("transactionId") UUID transactionId,
            @Param("type") TransactionType type);

    @Query("SELECT DISTINCT t FROM Transaction t " +
            "JOIN t.entries e " +
            "WHERE e.account.id = :accountId " +
            "ORDER BY t.createdAt DESC")
    Page<Transaction> findTransactionsByAccountId(@Param("accountId") UUID accountId, Pageable pageable);

    @Query("SELECT DISTINCT t FROM Transaction t " +
            "JOIN t.entries e " +
            "WHERE e.account.id = :accountId " +
            "AND t.createdAt BETWEEN :startDate AND :endDate " +
            "ORDER BY t.createdAt DESC")
    Page<Transaction> findTransactionsByAccountIdAndDateRange(
            @Param("accountId") UUID accountId,
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate,
            Pageable pageable);

    @Query("SELECT COALESCE(SUM(e.amount), 0) " +
            "FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType")
    BigDecimal calculateTotalByAccountAndEntryType(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType);

    @Query("SELECT COALESCE(SUM(e.amount), 0) " +
            "FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType " +
            "AND e.createdAt < :cutoffDate")
    BigDecimal calculateTotalByAccountAndEntryTypeBeforeDate(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType,
            @Param("cutoffDate") OffsetDateTime cutoffDate);

    @Query("SELECT COALESCE(SUM(e.amount), 0) " +
            "FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType " +
            "AND e.createdAt BETWEEN :startDate AND :endDate")
    BigDecimal calculateTotalByAccountAndEntryTypeBetweenDates(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType,
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate);

    @Query("SELECT e FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "ORDER BY e.createdAt DESC")
    Page<TransactionEntry> findEntriesByAccountId(
            @Param("accountId") UUID accountId,
            Pageable pageable);

    @Query("SELECT e FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType " +
            "ORDER BY e.createdAt DESC")
    Page<TransactionEntry> findEntriesByAccountIdAndEntryType(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType,
            Pageable pageable);

    @Query("SELECT t FROM Transaction t " +
            "WHERE t.status = :status " +
            "AND t.createdAt < :cutoffTime " +
            "ORDER BY t.createdAt ASC")
    Page<Transaction> findPendingTransactionsOlderThan(
            @Param("status") TransactionStatus status,
            @Param("cutoffTime") OffsetDateTime cutoffTime,
            Pageable pageable);

    @Query("SELECT COUNT(t) FROM Transaction t " +
            "WHERE t.status = :status AND t.createdAt < :cutoffTime")
    long countPendingTransactionsOlderThan(
            @Param("status") TransactionStatus status,
            @Param("cutoffTime") OffsetDateTime cutoffTime);

    @Query("SELECT t FROM Transaction t " +
            "WHERE t.createdAt BETWEEN :startDate AND :endDate " +
            "AND t.status = :status " +
            "ORDER BY t.createdAt ASC")
    Page<Transaction> findTransactionsByDateRangeAndStatus(
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate,
            @Param("status") TransactionStatus status,
            Pageable pageable);

    @Query("SELECT t FROM Transaction t " +
            "WHERE t.createdAt BETWEEN :startDate AND :endDate " +
            "ORDER BY t.createdAt ASC")
    Page<Transaction> findTransactionsByDateRange(
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate,
            Pageable pageable);

    @Query("SELECT t FROM Transaction t " +
            "WHERE t.transactionType = :type " +
            "AND t.createdAt BETWEEN :startDate AND :endDate")
    Page<Transaction> findTransactionsByTypeAndDateRange(
            @Param("type") TransactionType type,
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate,
            Pageable pageable);

    @Query("SELECT t.transactionType, COUNT(t), SUM(t.totalAmount) " +
            "FROM Transaction t " +
            "WHERE t.createdAt BETWEEN :startDate AND :endDate " +
            "AND t.status = 'COMPLETED' " +
            "GROUP BY t.transactionType")
    List<Object[]> getTransactionSummaryByType(
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate);

    @Query("SELECT DATE(t.createdAt), COUNT(t), SUM(t.totalAmount) " +
            "FROM Transaction t " +
            "WHERE t.createdAt BETWEEN :startDate AND :endDate " +
            "AND t.status = 'COMPLETED' " +
            "GROUP BY DATE(t.createdAt) " +
            "ORDER BY DATE(t.createdAt) DESC")
    List<Object[]> getDailyTransactionSummary(
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate);
}
