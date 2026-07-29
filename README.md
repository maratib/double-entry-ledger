# Double Entry Ledger System - Spring Boot

An enterprise-grade double-entry financial ledger service built with Spring Boot 4.1.0, Java 21, and PostgreSQL 18. 

It enforces 
- absolute consistency, 
- concurrency safety, 
- dynamic balance calculations, 
- and continuous reconciliation auditing.

---

## 1. Project Architecture

The system models money movements as immutable double-entry transaction splits, ensuring:
- **Credits = Debits**: Every transaction has matching debit and credit entry lines.
- **Append-Only Immutability**: Balances are calculated dynamically by aggregating entry lines; no update or delete mutations are run on ledger records.
- **Concurrency Protection**: Row-level pessimistic write locks (`SELECT FOR UPDATE`) protect account balances during writes.

---

## 2. Key Deliverables

### Deliverable 1: PostgreSQL Schema
Integrated PostgreSQL 18 with Flyway schema migration tracking. Mappings and relations are detailed in [schema.md](docs/schema.md):
- **`accounts`**: Stores virtual wallets with currency definitions and active status checks.
- **`idempotency_keys`**: Manages API de-duplication locks and cached responses.
- **`transactions`**: Header table documenting references, types, global transaction status, and linked reversals.
- **`transaction_entries`**: Split lines recording debits/credits against wallets.

### Deliverable 2: Spring Boot REST APIs
Exposes RESTful endpoints, supporting strict HTTP status returns (e.g., HTTP 201 for writes, HTTP 409 for duplicate conflicts, and HTTP 422 for overdraft validation limits):
- `POST /transactions/payment` - Deducts payer, credits merchant, and collects processor fee.
- `POST /transactions/refund` - Reverses payment, updates original checkout status, and links audit trails.
- `POST /transactions/transfer` - Moves funds between peer wallets.
- `POST /transactions/settlement` - Transfers merchant balances to settlement accounts.
- `GET /accounts/{id}/ledger` - Returns paginated, chronological statements.
- `GET /transactions/reconcile` - Triggers database-level checks for unbalanced logs.

### Deliverable 3: Transaction Logic
- **Dynamic Balances**: Account balances are derived mathematically: `Credits - Debits`.
- **Exact Decimal Scale**: Double types are rejected in favor of `BigDecimal` scaled to 4 decimals using Banker's Rounding (`RoundingMode.HALF_EVEN`).
- **Atomic Splits**: Cascade-saves ensure a transaction is rejected if any of its entries fail validation rules.

### Deliverable 4: Edge Case Handling
- **Double-Swipes**: Covered by database-backed idempotency key constraints.
- **Concurrent Debits**: Resolved by row-level database lock serialization.
- **Database Tampering**: Detected by the reconciliation engine auditing debits vs credits globally and transaction-level currency mappings.

---

## 3. Local Development & Testing

### Prerequisites
- Java 21 SDK
- Docker (for Testcontainers)

### Run Unit and Integration Tests
Unit tests verify mock service calculations, while integration tests run real PostgreSQL containers:
```bash
# Run unit tests
./mvnw clean test

# Run integration tests explicitly
./mvnw test "-Dtest=*IT"
```

---

## 4. Documentation References

For in-depth explanations, refer to:
- **[plan.md](docs/plan.md)**: Architecture, sequence diagrams, completed milestones, and test suite list.
- **[trace.md](docs/trace.md)**: Auditing patterns, linked reversals, and reconciliation validation queries.
- **[schema.md](docs/schema.md)**: Database specifications, ERD, columns, and index maps.
- **[POSTMAN COLLECTION](docs/vrtx_ledger.postman_collection.json)**: Importable Postman collection containing pre-configured request configurations for all endpoints.

## 5. Created by

**Maratib Ali Khan**

- [LinkedIn Profile](https://www.linkedin.com/in/maratibali)
- [Blog](https://maratib.github.io)

