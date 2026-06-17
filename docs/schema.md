# Database Schema Reference

This document maps out the database tables, indices, check constraints, relationships, and seed data definitions used in the VRTX Ledger System.

---

## 1. Entity-Relationship Diagram (ERD)

The ledger follows a traditional relational model with one-to-many cascading relationships mapping transactions to double-entry split lines, and accounts routing back to entries.

```mermaid
erDiagram
    accounts {
        uuid id PK
        varchar account_number UK
        varchar account_type
        uuid user_id
        varchar account_name
        varchar currency
        boolean is_active
        jsonb metadata
        timestamp_tz created_at
        timestamp_tz updated_at
        integer version
    }

    idempotency_keys {
        varchar key_value PK
        varchar status
        text response_body
        timestamp_tz created_at
        timestamp_tz expires_at
    }

    transactions {
        uuid id PK
        varchar transaction_reference UK
        varchar transaction_type
        varchar idempotency_key UK
        varchar status
        varchar description
        numeric total_amount
        varchar currency
        uuid linked_transaction_id FK
        jsonb metadata
        timestamp_tz created_at
        timestamp_tz completed_at
        integer version
    }

    transaction_entries {
        uuid id PK
        uuid transaction_id FK
        uuid account_id FK
        varchar entry_type
        numeric amount
        varchar currency
        varchar description
        timestamp_tz created_at
    }

    transactions ||--|{ transaction_entries : "has splits"
    accounts ||--|{ transaction_entries : "posted against"
```

---

## 2. Table Specifications

### 2.1. `accounts` Table
Stores virtual wallets, customer balance profiles, and system nodes.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY` (default: `uuid_generate_v4()`) | Global unique account ID. |
| `account_number` | `VARCHAR(50)` | `UNIQUE`, `NOT NULL` | Human-readable account number. |
| `account_type` | `VARCHAR(20)` | `NOT NULL`, `CHECK` | Restricts values to: `USER`, `MERCHANT`, `FEE`, `SETTLEMENT`, `SYSTEM`. |
| `user_id` | `UUID` | Optional | Mappings back to external user profiles. |
| `account_name` | `VARCHAR(255)` | `NOT NULL` | Description of the account holder. |
| `currency` | `VARCHAR(3)` | Default: `'USD'` | Native currency code (ISO 4217). |
| `is_active` | `BOOLEAN` | Default: `true` | Status flag. Inactive accounts reject transactions. |
| `metadata` | `JSONB` | Optional | Open context metadata properties. |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | Default: `CURRENT_TIMESTAMP` | Audit log creation time. |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | Default: `CURRENT_TIMESTAMP` | Last modified timestamp. |
| `version` | `INTEGER` | Default: `0` | Optimistic locking counter. |

**Indexes**:
- `idx_accounts_account_number` (B-Tree on `account_number`)
- `idx_accounts_user_id` (B-Tree on `user_id`)
- `idx_accounts_account_type` (B-Tree on `account_type`)
- `idx_accounts_is_active` (B-Tree on `is_active`)

---

### 2.2. `idempotency_keys` Table
Deduplication key table ensuring API calls are processed exactly once.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `key_value` | `VARCHAR(255)` | `PRIMARY KEY` | The incoming client-supplied key value. |
| `status` | `VARCHAR(20)` | `NOT NULL`, `CHECK` | Restricts values to: `IN_PROGRESS`, `COMPLETED`, `FAILED`. |
| `response_body` | `TEXT` | Optional | Serialized cached JSON response body. |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | Default: `CURRENT_TIMESTAMP` | Key registration timestamp. |
| `expires_at` | `TIMESTAMP WITH TIME ZONE` | `NOT NULL` | Purge limit (keys expire to prevent DB bloat). |

---

### 2.3. `transactions` Table
Stores ledger transaction records capturing client metadata and states.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY` (default: `uuid_generate_v4()`) | Global unique transaction ID. |
| `transaction_reference` | `VARCHAR(100)` | `UNIQUE`, `NOT NULL` | Unique business trace reference. |
| `transaction_type` | `VARCHAR(30)` | `NOT NULL`, `CHECK` | Restricts values to: `PAYMENT`, `REFUND`, `TRANSFER`, `SETTLEMENT`. |
| `idempotency_key` | `VARCHAR(255)` | `UNIQUE`, `NOT NULL` | De-duplication reference. |
| `status` | `VARCHAR(20)` | `NOT NULL`, `CHECK` | Restricts values to: `PENDING`, `COMPLETED`, `FAILED`, `REVERSED`. |
| `description` | `VARCHAR(500)` | Optional | Short transaction descriptor. |
| `total_amount` | `NUMERIC(19, 4)` | `NOT NULL` | Total nominal transaction value. |
| `currency` | `VARCHAR(3)` | `NOT NULL` | Transaction currency. |
| `linked_transaction_id` | `UUID` | Optional | Links refunds back to original checkouts. |
| `metadata` | `JSONB` | Optional | Extended JSON payloads for audits. |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | Default: `CURRENT_TIMESTAMP` | Initial transaction request timestamp. |
| `completed_at` | `TIMESTAMP WITH TIME ZONE` | Optional | Time when transaction state finalized. |
| `version` | `INTEGER` | Default: `0` | Optimistic locking counter. |

**Indexes**:
- `idx_transactions_reference` (B-Tree on `transaction_reference`)
- `idx_transactions_idempotency_key` (B-Tree on `idempotency_key`)
- `idx_transactions_linked_transaction_id` (B-Tree on `linked_transaction_id`)
- `idx_transactions_created_at` (B-Tree on `created_at`)

---

### 2.4. `transaction_entries` Table
Stores individual double-entry splits (debits and credits).

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY` (default: `uuid_generate_v4()`) | Global unique entry ID. |
| `transaction_id` | `UUID` | `NOT NULL`, `REFERENCES transactions(id) ON DELETE CASCADE` | Associated parent transaction. |
| `account_id` | `UUID` | `NOT NULL`, `REFERENCES accounts(id)` | Target account affected by this entry. |
| `entry_type` | `VARCHAR(10)` | `NOT NULL`, `CHECK` | Restricts values to: `DEBIT`, `CREDIT`. |
| `amount` | `NUMERIC(19, 4)` | `NOT NULL` | Value (must be positive, validations occur in engine). |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO code. Must align with account and transaction. |
| `description` | `VARCHAR(500)` | Optional | Specific split descriptor. |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | Default: `CURRENT_TIMESTAMP` | Creation timestamp. |

**Indexes**:
- `idx_transaction_entries_transaction_id` (B-Tree on `transaction_id`)
- `idx_transaction_entries_account_id` (B-Tree on `account_id`)
- `idx_transaction_entries_entry_type` (B-Tree on `entry_type`)
- `idx_transaction_entries_created_at` (B-Tree on `created_at`)

---

## 3. Core Database Seed Data

Default system wallets seeded during migration `V1__create_accounts_table.sql`:

- **System Vault Account**:
  - `account_number`: `'SYS-001'`
  - `account_type`: `'SYSTEM'`
  - `account_name`: `'System Account'`
  - `currency`: `'USD'`
- **Fee Collection Account**:
  - `account_number`: `'FEE-001'`
  - `account_type`: `'FEE'`
  - `account_name`: `'Fee Collection Account'`
  - `currency`: `'USD'`
- **Settlement Account**:
  - `account_number`: `'SETTLE-001'`
  - `account_type`: `'SETTLEMENT'`
  - `account_name`: `'Settlement Account'`
  - `currency`: `'USD'`
