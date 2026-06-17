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
import java.util.UUID;

@Repository
public interface TransactionEntryRepository extends JpaRepository<TransactionEntry, UUID> {

    @Query("SELECT e FROM TransactionEntry e WHERE e.transaction.id = :transactionId")
    List<TransactionEntry> findByTransactionId(@Param("transactionId") UUID transactionId);

    @Query("SELECT e FROM TransactionEntry e WHERE e.account.id = :accountId")
    Page<TransactionEntry> findByAccountId(@Param("accountId") UUID accountId, Pageable pageable);

    @Query("SELECT e FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType")
    Page<TransactionEntry> findByAccountIdAndEntryType(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType,
            Pageable pageable);

    @Query("SELECT e FROM TransactionEntry e " +
            "WHERE e.transaction.id = :transactionId " +
            "AND e.entryType = :entryType")
    List<TransactionEntry> findByTransactionIdAndEntryType(
            @Param("transactionId") UUID transactionId,
            @Param("entryType") EntryType entryType);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId")
    BigDecimal sumAllAmountsByAccountId(@Param("accountId") UUID accountId);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType")
    BigDecimal sumAmountsByAccountIdAndEntryType(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM TransactionEntry e " +
            "WHERE e.account.id = :accountId " +
            "AND e.entryType = :entryType " +
            "AND e.createdAt BETWEEN :startDate AND :endDate")
    BigDecimal sumAmountsByAccountIdAndEntryTypeBetweenDates(
            @Param("accountId") UUID accountId,
            @Param("entryType") EntryType entryType,
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate);

    @Query("SELECT e.account.id, e.entryType, SUM(e.amount) " +
            "FROM TransactionEntry e " +
            "WHERE e.transaction.id IN :transactionIds " +
            "GROUP BY e.account.id, e.entryType")
    List<Object[]> groupByAccountAndEntryTypeForTransactions(
            @Param("transactionIds") List<UUID> transactionIds);

    @Query("SELECT e FROM TransactionEntry e " +
            "WHERE e.createdAt BETWEEN :startDate AND :endDate " +
            "ORDER BY e.createdAt ASC")
    Page<TransactionEntry> findByCreatedDateBetween(
            @Param("startDate") OffsetDateTime startDate,
            @Param("endDate") OffsetDateTime endDate,
            Pageable pageable);

    @Query("SELECT e.transaction.id FROM TransactionEntry e " +
            "GROUP BY e.transaction.id " +
            "HAVING SUM(CASE WHEN e.entryType = com.vrtx.ledger.domain.transaction.EntryType.DEBIT THEN e.amount ELSE 0 END) != " +
            "       SUM(CASE WHEN e.entryType = com.vrtx.ledger.domain.transaction.EntryType.CREDIT THEN e.amount ELSE 0 END)")
    List<UUID> findUnbalancedTransactionIds();

    @Query("SELECT e.currency, " +
            "SUM(CASE WHEN e.entryType = com.vrtx.ledger.domain.transaction.EntryType.DEBIT THEN e.amount ELSE 0 END), " +
            "SUM(CASE WHEN e.entryType = com.vrtx.ledger.domain.transaction.EntryType.CREDIT THEN e.amount ELSE 0 END) " +
            "FROM TransactionEntry e " +
            "GROUP BY e.currency")
    List<Object[]> checkGlobalBalancingPerCurrency();

    @Query("SELECT e.id FROM TransactionEntry e WHERE e.currency != e.account.currency")
    List<UUID> findEntriesWithCurrencyMismatch();

    @Query("SELECT e.id FROM TransactionEntry e WHERE e.currency != e.transaction.currency")
    List<UUID> findEntriesWithTransactionCurrencyMismatch();
}
