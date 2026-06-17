package com.vrtx.ledger.domain.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByAccountNumber(String accountNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdWithLock(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.accountNumber = :accountNumber")
    Optional<Account> findByAccountNumberWithLock(@Param("accountNumber") String accountNumber);

    boolean existsByAccountNumber(String accountNumber);

    @Query("SELECT a FROM Account a WHERE a.userId = :userId AND a.isActive = true")
    Optional<Account> findByUserId(@Param("userId") UUID userId);

    @Query("SELECT a FROM Account a WHERE a.accountType = :accountType AND a.isActive = true")
    List<Account> findActiveAccountsByType(@Param("accountType") AccountType accountType);

    @Query("SELECT a FROM Account a WHERE a.accountType IN :accountTypes AND a.isActive = true")
    List<Account> findActiveAccountsByTypes(@Param("accountTypes") List<AccountType> accountTypes);

    @Query("SELECT COUNT(a) > 0 FROM Account a WHERE a.id = :id AND a.isActive = true")
    boolean isAccountActive(@Param("id") UUID id);
}
