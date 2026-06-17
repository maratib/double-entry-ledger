# Project Plan - VRTX Ledger System

This document serves as the developer's guide and execution plan to understand the architecture, double-entry design patterns, implementation task list, and testing coverage of the VRTX Ledger System.

---

## 1. Project Overview

The VRTX Ledger System is an enterprise-grade, double-entry financial ledger service built with Spring Boot 4.1.0 and Java 21, running on PostgreSQL 18. The system enforces absolute consistency, concurrency safety, and audit capability across all operations.

### Double-Entry Accounting Architecture

In this system, balances are computed dynamically from immutable records (transaction lines). The system ensures that:
- Every ledger transaction consists of at least one debit entry and one credit entry.
- The total sum of debits must match the total sum of credits for a transaction (`Credits = Debits`).
- There are no direct updates or deletes against transaction lines (append-only ledger).

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant API as TransactionController
    participant Service as TransactionService
    participant DB as PostgreSQL (ACID)

    Client->>API: POST /transactions/payment (idempotencyKey, amount, fee)
    activate API
    API->>Service: processPayment(request)
    activate Service

    Service->>DB: Check & Insert Idempotency Key (IN_PROGRESS)
    alt Key Duplicate
        DB-->>Service: Unique Constraint Violation (HTTP 409)
        Service-->>API: DuplicateTransactionException
        API-->>Client: HTTP 409 Conflict
    end

    Service->>DB: Lock Payer & Merchant Accounts (SELECT FOR UPDATE)
    Service->>DB: Calculate Payer Balance (Credits - Debits)
    
    alt Balance Insufficient
        Service-->>API: InsufficientBalanceException
        API-->>Client: HTTP 422 Unprocessable Content
    else Balance OK
        Service->>Service: Construct Debit Entry (Payer)
        Service->>Service: Construct Credit Entry (Merchant)
        Service->>Service: Construct Credit Entry (Fee collection)
        Service->>Service: Validate Sum(Debits) == Sum(Credits)
        Service->>DB: Insert Transaction & Cascade Insert entries
        Service->>DB: Update Idempotency status (COMPLETED)
        Service-->>API: TransactionResponse
        API-->>Client: HTTP 201 Created (Transaction details)
    end
    deactivate Service
    deactivate API
```

---

## 2. Major Functional Requirements

- **Accounts Domain**: Models five distinct account types (`USER`, `MERCHANT`, `FEE`, `SETTLEMENT`, `SYSTEM`) representing customer funds, merchant revenues, processing fees, payouts, and initial funding nodes.
- **Atomic Operations & Double-Entry Mapping**: Cascading relationships ensure that a transaction header is only committed if all of its double-entry splits are successfully persisted.
- **Concurrency Safety**: Row-level pessimistic write locking (`SELECT FOR UPDATE`) locks the accounts records for the duration of the JPA transaction, preventing concurrent overdraft issues.
- **Idempotency Protections**: Prevents double-processing of duplicate API calls by checking idempotency keys inside database transactions.
- **Historical Query Capabilities**: Exposes paginated endpoints for searching ledger records chronologically, including aggregate totals.
- **Continuous Audit Engine**: Reconciliation service checking database records dynamically to detect manual tampering or currency mismatches.

---

## 3. Milestones & Task List

All milestones have been fully completed:

- [x] **Task 1: Test Harness & Base Error Handler**
  - Integrated Testcontainers for PostgreSQL 18.
  - Setup random port testing and configured `RestTestClient` inside `BaseIT`.
  - Built unified validation error mappings using `@RestControllerAdvice`.
- [x] **Task 2: Idempotency Protection System**
  - Schema migration for `idempotency_keys` table.
  - Developed `IdempotencyService` blocking concurrent duplicates.
- [x] **Task 3: Ledger Core Entities & Schema**
  - Schema migrations for transactions and double-entry lines.
  - Created `Transaction`, `TransactionEntry`, and Repository aggregates.
- [x] **Task 4: Transaction Processing Service (Core Engine)**
  - Core validation engine asserting `sum(debits) == sum(credits)`.
  - Implemented dynamic balance lookup (`Credits - Debits`) using exact decimal precision (`BigDecimal`).
- [x] **Task 5: Card Payment Endpoint**
  - Exposed `POST /transactions/payment`.
  - Implemented pessimistic write locks and split payment routines.
- [x] **Task 6: Refund and Transfer Endpoints**
  - Exposed `POST /transactions/refund` with linked audit mappings.
  - Exposed `POST /transactions/transfer` with status constraints.
- [x] **Task 7: Merchant Settlement Endpoint**
  - Exposed `POST /transactions/settlement` to support merchant payouts.
- [x] **Task 8: Account Ledger Query Endpoint**
  - Exposed paginated statements under `GET /accounts/{id}/ledger`.
- [x] **Task 9: Ledger Reconciliation Engine**
  - Exposed `GET /transactions/reconcile` doing DB-level audits checking for unbalanced rows and currency mismatches.

---

## 4. Test Case Coverage

The codebase maintains complete test coverage across all transaction flows and edge cases:

### Core Exceptions & Controller Handling (`ErrorHandlingControllerIT`)
1. **Validation Failures**: Verifies field constraints (e.g. name cannot be blank) return HTTP 400 with validation details.
2. **Runtime Exceptions**: Verifies generic failures are caught, hidden from response scopes, and map to HTTP 500.

### Idempotency Logic (`IdempotencyServiceIT`)
3. **Key Creation**: Verifies active keys are saved and retrieved successfully.
4. **Duplicate Rejection**: Verifies identical active keys are rejected with HTTP 409 Conflict.
5. **Key Expiry**: Verifies keys that pass their expiration limits are ignored and treated as new requests.

### Data Mappings (`TransactionRepositoryIT`)
6. **Entity Cascading**: Verifies saving a parent transaction automatically persists its entries.
7. **Constraints**: Verifies database constraints block duplicate references.

### Card Payments (`PaymentControllerIT`)
8. **Successful Split Payment**: Verifies standard payment transfers balance from payer to merchant and fees.
9. **Insufficient Balance**: Verifies overdraft payments are blocked with HTTP 422.
10. **Inactive Accounts**: Verifies transactions fail when participants are inactive.
11. **Currency Mismatch**: Verifies system blocks transfers between accounts with mismatched currencies.
12. **Idempotency Check**: Verifies retrying a completed transaction returns the cached response directly.

### Refunds & Transfers (`RefundAndTransferIT`)
13. **Successful Refund**: Verifies funds return to the customer, links original transaction ID, and transitions status to `REVERSED`.
14. **Missing Transaction Refund**: Verifies refunds against missing payment references are rejected.
15. **Duplicate Refund Rejection**: Verifies that a transaction cannot be refunded multiple times.
16. **Successful P2P Transfer**: Verifies balance moves correctly between peer accounts.
17. **Transfer Overdraft Blocking**: Verifies peer transfers cannot overdraw.
18. **Transfer Currency Check**: Verifies peer transfers require matching currencies.

### Merchant Payouts (`SettlementIT`)
19. **Successful Settlement**: Verifies payouts transfer funds from merchant to settlement accounts.
20. **Settlement Overdraft Blocking**: Verifies merchants cannot settle more than their available balance.
21. **Settlement Target Type Check**: Verifies settlements only target accounts of type `SETTLEMENT`.

### Ledger Statements (`AccountControllerIT`)
22. **Paginated Ledger Query**: Verifies statement returns chronological logs with calculated balances, total debits, and total credits.
23. **Missing Account Query**: Verifies statement queries on non-existent accounts return HTTP 404.

### Reconciliation Auditing (`ReconciliationIT`)
24. **Healthy System**: Verifies balanced database records reconcile successfully.
25. **Unbalanced Transaction Detection**: Verifies that direct database updates making debits != credits flag reconciliation failures and identify the offending transaction.
26. **Currency Mismatches Detection**: Verifies that entries containing currencies mismatching their accounts are flagged.
