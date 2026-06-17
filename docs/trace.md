# Transaction Tracing & Auditing Guide

This document details the architectural mechanisms, database schema design, and operational workflows that support transaction tracing, financial auditing, and ledger correctness within the VRTX Ledger System.

---

## 1. Traceability Architecture

The system guarantees auditability through three fundamental architectural principles:
1. **Immutable Log**: All ledger records are append-only. There are no `UPDATE` or `DELETE` statements allowed against the transaction or entry tables. Financial adjustments are logged via compensating entries.
2. **Deterministic Linking**: Reversals, refunds, or chargebacks are recorded as new transaction entities that explicitly link to their parent event using `linked_transaction_id`.
3. **Idempotency Deduplication**: Each transaction maps to a unique client-side `idempotency_key`, establishing a deterministic relationship between request intents and ledger state mutations.

```mermaid
graph TD
    classDef txClass fill:#2a7ade,stroke:#fff,stroke-width:2px,color:#fff;
    classDef entryClass fill:#f19066,stroke:#fff,stroke-width:1px,color:#fff;
    classDef acctClass fill:#78e08f,stroke:#fff,stroke-width:1px,color:#333;

    subgraph Transaction 1: PAYMENT [UUID: A100]
        TX1["Payment Transaction (Reference: REF-001)<br/>Idempotency Key: IDEM-PAY-999<br/>Status: REVERSED"]:::txClass
        E1["Debit Payer Account (USR-1)<br/>Amount: $100.00 USD"]:::entryClass
        E2["Credit Merchant Account (MER-1)<br/>Amount: $97.00 USD"]:::entryClass
        E3["Credit Fee Account (FEE-1)<br/>Amount: $3.00 USD"]:::entryClass
    end

    subgraph Transaction 2: REFUND [UUID: B200]
        TX2["Refund Transaction (Reference: REF-002)<br/>Idempotency Key: IDEM-REF-888<br/>Linked ID: A100 (Payment)<br/>Status: COMPLETED"]:::txClass
        E4["Debit Merchant Account (MER-1)<br/>Amount: $100.00 USD"]:::entryClass
        E5["Credit Customer Account (USR-1)<br/>Amount: $100.00 USD"]:::entryClass
    end

    TX1 -->|One-to-Many| E1
    TX1 -->|One-to-Many| E2
    TX1 -->|One-to-Many| E3

    TX2 -->|One-to-Many| E4
    TX2 -->|One-to-Many| E5

    TX2 -.->|Linked Transaction ID| TX1
```

---

## 2. Key Audit Fields in the Schema

To support query tracing, the database schema defines several key auditing fields:

### Transactions Table
- `transaction_reference`: A unique business-facing identifier (e.g. human-readable alphanumeric strings) used to query the transaction status across external systems.
- `idempotency_key`: Maps the ledger record to the client request signature.
- `linked_transaction_id`: A UUID reference linking adjustments (like `REFUND`) to the original root transaction (like `PAYMENT`).
- `created_at` & `completed_at`: Timestamps documenting when the transaction entered the pending queue and when it was completed.
- `metadata`: A `jsonb` column storing raw contextual payloads (device details, merchant terminals, terminal geolocations) for audit analysis.

### Transaction Entries Table
- `transaction_id`: Foreign key reference to the parent transaction header.
- `account_id`: Foreign key reference to the target wallet.
- `entry_type`: Identifies the direction of flow (`DEBIT` or `CREDIT`).
- `amount`: Exact numeric decimal representing the value transacted.
- `currency`: Verifies the currency pool.

---

## 3. Core Tracing Workflows

### Scenario A: Tracing a Customer Reversal (Refund Flow)
1. An operator receives an audit ticket for transaction reference `REF-001`.
2. The operator queries the database for transactions linking to this ID:
   ```sql
   SELECT id, transaction_type, status, total_amount, currency 
   FROM transactions 
   WHERE linked_transaction_id = 'A100-UUID-HERE';
   ```
3. The query returns the corresponding `REFUND` record, displaying the merchant balance deduction and customer wallet restoration details.

### Scenario B: Dynamic Balance Reconstruction (Statement Query)
The system calculates account balances dynamically, ensuring that the ledger history is the source of truth.
To compute the balance of account `USR-1`:
```sql
SELECT 
    (SELECT COALESCE(SUM(amount), 0) FROM transaction_entries WHERE account_id = 'USR-1' AND entry_type = 'CREDIT') -
    (SELECT COALESCE(SUM(amount), 0) FROM transaction_entries WHERE account_id = 'USR-1' AND entry_type = 'DEBIT') 
AS current_balance;
```

---

## 4. Reconciliation Integrity Auditing

To detect potential back-door database tampering (e.g., direct DB updates modifying entries bypassing application validators), the **Ledger Reconciliation Engine** runs four database checks:

1. **Transaction Symmetry Audit**:
   Checks that the sum of debits equals the sum of credits within every single transaction:
   ```sql
   SELECT transaction_id FROM transaction_entries
   GROUP BY transaction_id
   HAVING SUM(CASE WHEN entry_type = 'DEBIT' THEN amount ELSE 0 END) != 
          SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END);
   ```

2. **System-Wide Balancing Audit**:
   Verifies that total debits match total credits globally across all transactions, grouped by currency:
   ```sql
   SELECT currency,
          SUM(CASE WHEN entry_type = 'DEBIT' THEN amount ELSE 0 END) as total_debits,
          SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END) as total_credits
   FROM transaction_entries
   GROUP BY currency;
   ```

3. **Account Currency Alignment**:
   Detects entries using currencies that mismatch their accounts' native currencies:
   ```sql
   SELECT e.id FROM transaction_entries e
   JOIN accounts a ON e.account_id = a.id
   WHERE e.currency != a.currency;
   ```

4. **Transaction Currency Alignment**:
   Detects entries using currencies that mismatch their parent transactions' currency constraints:
   ```sql
   SELECT e.id FROM transaction_entries e
   JOIN transactions t ON e.transaction_id = t.id
   WHERE e.currency != t.currency;
   ```
