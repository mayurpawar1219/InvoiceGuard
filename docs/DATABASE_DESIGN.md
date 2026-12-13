# Database Design — InvoiceGuard

**Document Version:** 1.0 (Phase 3)  
**Database Engine:** MySQL 8 (`InnoDB`, `utf8mb4` / `utf8mb4_0900_unicode_ci`, binary collation `utf8mb4_0900_bin` on normalized lookup keys)  
**Migration Tool:** Flyway (`V1__init_schema.sql`) with Hibernate `ddl-auto: validate`

---

## 1. Entity Relationship Diagram

Only the four core domain tables are modeled (`invoices`, `invoice_items`, `verification_issues`, `audit_logs`):

```
┌──────────────────────────────────────────────────────────┐
│                        invoices                          │
├──────────────────────────────────────────────────────────┤
│ PK  id                         BIGINT AUTO_INCREMENT     │
│     vendor_name                VARCHAR(255) NULL         │
│     normalized_vendor_name     VARCHAR(255) BIN NULL     │
│     invoice_number             VARCHAR(100) NULL         │
│     normalized_invoice_number  VARCHAR(100) BIN NULL     │
│     invoice_date               DATE NULL                 │
│     due_date                   DATE NULL                 │
│     currency                   CHAR(3) NULL              │
│     subtotal                   DECIMAL(19, 2) NULL       │
│     tax_amount                 DECIMAL(19, 2) NULL       │
│     grand_total                DECIMAL(19, 2) NULL       │
│     verification_status        VARCHAR(40) NOT NULL      │
│     review_status              VARCHAR(40) NOT NULL      │
│     original_file_name         VARCHAR(255) NOT NULL     │
│     stored_file_path           VARCHAR(512) NOT NULL     │
│     content_type               VARCHAR(100) NOT NULL     │
│     file_size_bytes            BIGINT NOT NULL           │
│     file_sha256                CHAR(64) NOT NULL         │
│     archived                   BOOLEAN NOT NULL          │
│     archived_at                DATETIME(6) NULL          │
│ UQ  active_file_sha256 (GEN)   CHAR(64) NULL             │
│     version                    BIGINT NOT NULL           │
│     created_at                 DATETIME(6) NOT NULL      │
│     updated_at                 DATETIME(6) NOT NULL      │
└───────┬───────────────────────┬───────────────────────┬──┘
        │ 1                     │ 1                     │ 1
        │ (ON DELETE RESTRICT)  │ (ON DELETE RESTRICT)  │ (ON DELETE RESTRICT)
        ▼ 0..*                  ▼ 0..*                  ▼ 0..*
┌────────────────────┐  ┌──────────────────────┐  ┌─────────────────────────┐
│   invoice_items    │  │ verification_issues  │  │       audit_logs        │
├────────────────────┤  ├──────────────────────┤  ├─────────────────────────┤
│ PK id              │  │ PK id                │  │ PK id                   │
│ FK invoice_id      │  │ FK invoice_id        │  │ FK invoice_id           │
│    line_number     │  │    field_name        │  │    action               │
│    description     │  │    issue_type        │  │    previous_value       │
│    quantity        │  │    severity          │  │    new_value            │
│    unit_price      │  │    message           │  │    performed_by         │
│    line_total      │  │    blocks_approval   │  │    occurred_at          │
└────────────────────┘  │    resolved          │  └─────────────────────────┘
                        │    created_at        │
                        │    resolved_at       │
                        └──────────────────────┘
```

---

## 2. Schema & Constraint Details

### 2.1 `invoices`
- **File identity & metadata:** `original_file_name`, `stored_file_path` (UUID path relative to configured root outside webroot), `content_type`, `file_size_bytes` (`CHECK (file_size_bytes > 0)`), and `file_sha256` (`CHAR(64)`).
- **Pre-extraction nullability:** `vendor_name`, `normalized_vendor_name`, `invoice_number`, `normalized_invoice_number`, `invoice_date`, `due_date`, `currency`, `subtotal`, `tax_amount`, and `grand_total` are all `NULL` upon upload (`PENDING_EXTRACTION`). No fabricated defaults are stored.
- **Active-only `SHA-256` uniqueness:** MySQL 8 does not support partial unique indexes (`WHERE archived = 0`). Instead, `invoices` defines a stored nullable generated column:
  ```sql
  active_file_sha256 CHAR(64)
      GENERATED ALWAYS AS (CASE WHEN archived = 0 THEN file_sha256 ELSE NULL END) STORED,
  CONSTRAINT uq_invoices_active_sha256 UNIQUE (active_file_sha256)
  ```
  - Active rows (`archived = 0`) populate `active_file_sha256` with `file_sha256`, causing concurrent or repeated identical uploads to fail atomically inside MySQL (`409 Conflict` after rollback).
  - Archived rows (`archived = 1`) evaluate `active_file_sha256` to `NULL`. Because MySQL 8 permits multiple `NULL` values in a `UNIQUE` index, archiving releases the lock and allows future re-uploads.
- **Non-unique normalized lookup index:** `idx_invoices_normalized_vendor_number (normalized_vendor_name, normalized_invoice_number, archived)` supports fast lookup of potential duplicates without rejecting re-scans, credit notes, or supplier revisions that share a normalized `(vendor, invoiceNumber)` with differing `file_sha256`.
- **Queue index:** `idx_invoices_active_queue (archived, verification_status, review_status, created_at)` covers paginated active queue listing and filtering.
- **Optimistic locking:** `version BIGINT NOT NULL DEFAULT 0` mapped with `@Version`.

### 2.2 `invoice_items`
- `line_number INT NOT NULL` (`CHECK (line_number > 0)`) preserves invoice line ordering (`idx_invoice_items_invoice_line (invoice_id, line_number)`).
- `description VARCHAR(500) NULL` is nullable to preserve partially extracted line items when a line description is unreadable or incomplete.
- `quantity` and `unit_price` use `DECIMAL(19, 4)`; `line_total` uses `DECIMAL(19, 2)`.

### 2.3 `verification_issues`
- `blocks_approval BOOLEAN NOT NULL` has **no database default**; every issue must explicitly define whether it blocks transition to `ReviewStatus.APPROVED` via the entity constructor.
- `VerificationIssueRepository.existsByInvoiceIdAndResolvedFalseAndBlocksApprovalTrue(invoiceId)` enforces approval safety: an invoice cannot transition to `APPROVED` while any unresolved blocking issue exists. Authorized overrides/resolutions must supply a written justification and append an `AuditLog` entry (`ISSUE_RESOLVED` or `OVERRIDE_APPROVED`).
- Indexed by `idx_verification_issues_invoice_resolved (invoice_id, resolved, blocks_approval)`.

### 2.4 `audit_logs`
- Strictly **append-only** in application code:
  - `AuditLog` entity exposes no setters or mutation methods after creation.
  - `AuditLogRepository` extends Spring Data `Repository<AuditLog, Long>` (not `JpaRepository`), declaring only `save(AuditLog)` and `findByInvoiceIdOrderByOccurredAtAsc(Long invoiceId)` so `delete*` methods do not exist at compile time.
  - All child foreign keys enforce `ON DELETE RESTRICT`.
- Event timestamp column is `occurred_at DATETIME(6) NOT NULL`, indexed by `idx_audit_logs_invoice_occurred (invoice_id, occurred_at)`.

---

## 3. Deterministic Normalization & Binary Collation (`utf8mb4_0900_bin`)

Both `normalized_vendor_name` and `normalized_invoice_number` use MySQL 8's binary collation **`utf8mb4_0900_bin`** instead of default accent/case-insensitive `utf8mb4_0900_ai_ci`, ensuring byte-exact equality aligned with Java normalization.

- **Conservative Vendor Name Normalization (Java):**
  1. Return `null` if input is `null` or blank.
  2. Apply Unicode `Normalizer.Form.NFKC`.
  3. Trim leading and trailing whitespace and collapse internal whitespace runs (`\s+`) to a single ASCII space.
  4. Convert to uppercase using `Locale.ROOT`.
  5. Strip only clearly irrelevant outer boundary punctuation (such as trailing commas/periods or enclosing quotes/semicolons), while **preserving meaningful internal punctuation** (`&`, `-`, `/`, `'`, and internal periods in abbreviations such as `"A.B.C. SUPPLIES & CO"`).
- **Conservative Invoice Number Normalization (Java):**
  1. Return `null` if input is `null` or blank.
  2. Apply Unicode `Normalizer.Form.NFKC`.
  3. Trim leading/trailing whitespace, collapse internal whitespace runs to a single space, and convert to uppercase using `Locale.ROOT`.
  4. Strip outer irrelevant boundary punctuation (`#`, `:`, `;`, `.`), while preserving internal separators and revision/variant suffixes (`-REV1`, `-V2`, `A`) so `INV-100` and `INV-100-REV1` remain distinct.

---

## 4. Monetary Precision, Currency & Limitations

- **Mapping:** Monetary totals (`subtotal`, `tax_amount`, `grand_total`, `line_total`) map `BigDecimal` to `DECIMAL(19, 2)`; `quantity` and `unit_price` map `BigDecimal` to `DECIMAL(19, 4)`. No `float` or `double` types are used.
- **Currency (`CHAR(3) NULL`):** Preserves `NULL` when pre-extraction or when missing/uncertain upon extraction; never silently assigns a default currency unless an explicit configuration policy allows it.
- **Documented 2-Decimal Limitation:** Storing totals as `DECIMAL(19, 2)` assumes standard 2-decimal ISO-4217 minor-unit currencies (such as `GBP`, `USD`, `EUR`). Currencies with 0 minor units (e.g., `JPY`, `KRW`) or 3 minor units (e.g., `KWD`, `BHD`, `JOD`) require currency-aware scale validation (`java.util.Currency.getDefaultFractionDigits()`) and widening total columns (e.g., `DECIMAL(19, 4)`) in a future Flyway migration (`V2__...`) before supporting non-2-decimal currencies.

---

## 5. UTC Timestamp Mapping (`Instant` ↔ `DATETIME(6)`)

- All timestamp fields (`createdAt`, `updatedAt`, `archivedAt`, `resolvedAt`, `occurredAt`) use `java.time.Instant`.
- `spring.jpa.properties.hibernate.jdbc.time_zone: UTC` and JDBC `serverTimezone=UTC` ensure Hibernate reads/writes `Instant` strictly in UTC against MySQL `DATETIME(6)`.
- Entity columns specify `columnDefinition = "DATETIME(6)"`, verified under `spring.jpa.hibernate.ddl-auto=validate` against MySQL 8.

---

## 6. JPA Ownership & Fetch Strategy

- Unidirectional `@ManyToOne(fetch = FetchType.LAZY, optional = false)` from `InvoiceItem`, `VerificationIssue`, and `AuditLog` to `Invoice`.
- No bidirectional `@OneToMany` collections on `Invoice`.
- With `spring.jpa.open-in-view: false`, services execute targeted repository queries (`findByInvoiceIdOrderByLineNumberAsc`, `findByInvoiceIdOrderByCreatedAtAsc`, `findByInvoiceIdOrderByOccurredAtAsc`) within `@Transactional(readOnly = true)` and map directly to immutable DTOs, avoiding N+1 queries and `MultipleBagFetchException`.
