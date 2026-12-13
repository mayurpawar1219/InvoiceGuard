# Requirements Specification — InvoiceGuard

**Project:** InvoiceGuard (AI-Powered Invoice Extraction & Verification System)  
**Document Version:** 1.0 (Phase 1 Deliverable)  
**Scope:** Full system requirements (Phases 1–13 vision) with explicit boundary markers for Phases 1–4 foundation.

---

## 1. Business Problem & Core Architecture Principle

### 1.1 Business Problem
A city council processes hundreds of supplier invoices every week arriving in PDF and scanned image formats. Manual data entry into payment systems causes:
- Transposition and data-entry errors (wrong amounts, dates, or vendor names).
- Duplicate payments when the same invoice is submitted twice or renamed.
- Unnoticed arithmetic or tax calculation discrepancies on supplier bills.
- Missing mandatory fields slipping through review.
- Weak visibility into suspicious, corrupted, or incomplete invoices.

### 1.2 Governing Engineering Principle
InvoiceGuard enforces a strict trust boundary across four stages:

1. **AI extracts information** — Structured fields are proposed from raw PDF/image documents (Phase 5+).
2. **Java independently verifies information** — Deterministic backend rules validate arithmetic, required fields, dates, and duplicates using `BigDecimal` and database constraints.
3. **Humans resolve uncertainty** — Accounts clerks inspect highlighted issues, view the original document side-by-side, and correct or confirm data.
4. **The system maintains an audit trail** — Every upload, state transition, human correction, and archival action is logged immutably.

**Hard Safety Constraints:**
- The system **must never** automatically initiate or schedule financial payments.
- The system **must never** treat AI confidence scores as proof of financial correctness.

---

## 2. Functional Requirements

| ID | Requirement | Description | Target Phase |
| :--- | :--- | :--- | :--- |
| **FR-01** | Invoice document upload | Accept PDF, JPG, and PNG invoice uploads via REST API and web UI, validating file content and size. | **Phase 4** (API) / Later (UI) |
| **FR-02** | Secure document storage & retrieval | Persist uploaded files outside the public webroot using safe generated identifiers and stream them safely back to reviewers. | **Phase 4** |
| **FR-03** | Vendor extraction | Extract supplier/vendor name and compute a normalized vendor identifier. | Phase 5+ |
| **FR-04** | Invoice number extraction | Extract invoice number and compute a normalized invoice identifier. | Phase 5+ |
| **FR-05** | Date extraction | Extract invoice issue date and payment due date. | Phase 5+ |
| **FR-06** | Line-item extraction | Extract line item descriptions, quantities, unit prices, and line totals. | Phase 5+ |
| **FR-07** | Financial summary extraction | Extract currency, subtotal, tax amount, and grand total. | Phase 5+ |
| **FR-08** | Independent financial verification | Verify `quantity * unitPrice = lineTotal`, `sum(lineTotals) = subtotal`, and `subtotal + taxAmount = grandTotal` in Java using `BigDecimal`. | Phase 6+ |
| **FR-09** | Duplicate invoice detection | Reject exact binary duplicates (`SHA-256`) with `409 Conflict` via concurrency-safe active-record DB constraint; save differing-file matches on normalized `(vendor, invoiceNumber)` and flag `POTENTIAL_DUPLICATE`; distinguish credit notes and legitimate revisions. | **Phase 3–4** (active SHA-256 uniqueness & indexes) / Phase 6+ (matching rules) |
| **FR-10** | Missing & uncertain field detection | Flag missing mandatory data (e.g., invoice number, invoice date, grand total) or uncertain extractions as structured `VerificationIssue` records. | Phase 6+ |
| **FR-11** | Human review & correction | Allow clerks to review flagged issues, inspect original documents, and submit verified corrections. | Later Phase |
| **FR-12** | Append-only audit history | Record a strictly append-only audit trail (`AuditLog`) for uploads, extractions, edits, verification outcomes, and archival actions; never update or delete audit entries. | **Phase 3–4** (Upload/Archive) / Later (Edits) |
| **FR-13** | Clear verification outcomes | Expose paginated invoice lists, detailed invoice views, and verification issue breakdowns with unambiguous outcome statuses. | **Phase 4** (Endpoints) / Later (UI) |

---

## 3. Non-Functional Requirements

| Category | Requirement | Engineering Implementation Strategy |
| :--- | :--- | :--- |
| **Accuracy & Data Integrity** | Zero floating-point rounding drift in financial values; strict referential integrity. | `BigDecimal` everywhere in Java; `DECIMAL(19, 4)` / `DECIMAL(19, 2)` in MySQL 8; explicit `RoundingMode.HALF_UP`; foreign keys and optimistic locking (`@Version`). |
| **Maintainability** | Clear modular boundaries without overengineering. | Modular monolith with thin controllers, service-layer business rules, constructor injection, immutable DTO records, and isolated packages (`invoice`, `verification`, `duplicate`). |
| **Performance** | Fast listing and retrieval even as invoice volume grows. | Database pagination (`Pageable`), targeted indexes on status/dates/normalized keys, lazy child associations, and avoidance of N+1 queries. |
| **Secure Document Handling** | Prevent path traversal, spoofed file extensions, and public file exposure; document scanning gaps. | Magic-byte + MIME + extension validation; UUID storage names; canonical path containment checks; storage outside webroot; `X-Content-Type-Options: nosniff`. Known Phase 1–4 limitation: no malware/ClamAV scanning or PDF active-content sanitization yet (mandatory before production). |
| **Input Validation** | Reject malformed inputs before persistence or processing. | Bean Validation (`jakarta.validation`), multipart size limits, explicit file validator, and strict query parameter bounds. |
| **Consistent Error Responses** | Uniform, machine-readable and human-readable errors without leaking internals. | `@RestControllerAdvice` returning `{timestamp, status, errorCode, message, path}` JSON; never exposing stack traces, SQL, or credentials. |
| **Database Transaction Safety** | Prevent partial writes and race conditions on concurrent uploads. | `@Transactional` boundaries around DB writes, compensating file cleanup if DB persistence fails, and active-only `SHA-256` unique index (via MySQL 8 nullable generated column) for concurrency safety. |
| **Traceability** | Every state change must be explainable and tamper-resistant after the fact. | Structured SLF4J logging + strictly append-only `audit_logs` table (no application update/delete operations) + typed `verification_issues` linked to specific fields and rules. |
| **Readable Code** | Production-minded Java 21 codebase suitable for peer review. | Meaningful naming, small single-purpose services, zero empty placeholder classes, and documented architectural decisions. |

---

## 4. Verification Outcomes & Business Rules

### 4.1 Verification Outcome Taxonomy (`VerificationStatus`)
The system **must not** treat every anomaly as fraud. Every invoice carries an explicit verification outcome distinguishing the root cause:

| Status | Meaning | Example Trigger |
| :--- | :--- | :--- |
| `PENDING_EXTRACTION` | Document uploaded and safely stored; structured extraction has not yet run. | Initial state after `POST /api/v1/invoices/upload` in Phase 4. |
| `VALID` | Extraction complete and all deterministic financial, completeness, and duplicate checks passed. | `sum(lines) == subtotal`, `subtotal + tax == grandTotal`, required fields present, no duplicate. |
| `VALIDATION_FAILED` | Confirmed deterministic rule or arithmetic failure. | `subtotal + taxAmount != grandTotal` beyond rounding tolerance, negative quantity without credit-note context, or `dueDate < invoiceDate`. |
| `CONFIRMED_DUPLICATE` | A duplicate confirmed by human review (or exact binary duplicate rejected on upload with `409 Conflict`). | Clerk confirms a `POTENTIAL_DUPLICATE` invoice is a duplicate bill; exact binary resubmissions are rejected upfront with `409 Conflict`. |
| `POTENTIAL_DUPLICATE` | Saved as a separate invoice because normalized `(vendor, invoiceNumber)` matches an existing active invoice with differing file bytes, or requires comparison against a prior revision/credit note. | Re-scanned copy of the same invoice, or `INV-100` vs. `INV-100-REV1` saved for clerk confirmation. |
| `UNCERTAIN_EXTRACTION` | Document quality or extraction ambiguity prevents confident reading of a field. | Blurred scan, unreadable line item, or conflicting numbers on page. |
| `MISSING_INFORMATION` | One or more mandatory business fields could not be found in the invoice. | Missing invoice number, missing invoice date, or missing grand total. |

### 4.2 Human Review Lifecycle (`ReviewStatus`)
Automated verification (`VerificationStatus`) is decoupled from human decision-making (`ReviewStatus`):
- `PENDING_REVIEW` — Initial state after upload, awaiting extraction/verification or initial clerk triage.
- `REQUIRES_ATTENTION` — System detected an issue (`VALIDATION_FAILED`, `POTENTIAL_DUPLICATE`, `UNCERTAIN_EXTRACTION`, `MISSING_INFORMATION`) requiring clerk action.
- `APPROVED` — Clerk verified data and resolved all blocking verification issues (with justification and audit trail for any authorized override); ready for manual/ERP entry (never auto-paid).
- `REJECTED` — Clerk rejected the invoice (e.g., confirmed duplicate -> `CONFIRMED_DUPLICATE`, invalid supplier bill).

### 4.3 Core Business Rules
1. **BR-01 (No Fabricated Data):** Before AI extraction runs, extracted fields (`vendorName`, `invoiceNumber`, `subtotal`, etc.) remain `null`. The system never fabricates defaults for missing extracted values.
2. **BR-02 (Multi-Tier Duplicate, Uniqueness & Document-Type Distinction):**
   - **Exact Content Duplicate (`SHA-256` -> `409 Conflict`):** Computed on upload for all documents. Active-record uniqueness is enforced in MySQL 8 using a stored nullable generated column (`active_file_sha256`, populated when `archived = 0` and `NULL` when `archived = 1`) with a `UNIQUE` index—avoiding unsupported MySQL partial index syntax. Concurrent or repeated identical binary submissions are rejected atomically with `409 Conflict` and never persist a second active row.
   - **Normalized Identity (`normalizedVendorName` + `normalizedInvoiceNumber` -> Saved & Flagged):** Uses a **non-unique** composite index (no unique constraint) so matching normalized keys with different file bytes are **saved as a separate invoice** and flagged `POTENTIAL_DUPLICATE` for human review, while identical invoice numbers from different vendors remain distinct.
   - **Credit Notes & Legitimate Revisions:** Conservative normalization preserves revision tokens (`-REV1`, `-V2`) and credit-note context must be distinguished so credit notes or legitimate supplier revisions are saved and routed for human verification rather than silently blocked as duplicates.
3. **BR-03 (Configurable Currency, Tax & Financial Precision):**
   - All monetary and quantity calculations use `BigDecimal` (no `float`/`double`).
   - Currency is stored explicitly per invoice (`CHAR(3)` ISO-4217) and remains `NULL` until extracted. Missing or uncertain currency **must not** be silently replaced with a default currency; the unknown (`NULL`) state is preserved and flagged for human review unless an explicitly approved configuration policy enables a fallback (disabled by default).
   - Currency scale, rounding mode (default scale `2`, `RoundingMode.HALF_UP`; quantities/unit prices scale `4`), rounding tolerance, and tax validation rules are **configurable** rather than hardcoded to a single tax rate or universal formula.
4. **BR-04 (Controlled Archival):** Invoices with existing audit history or pending/unresolved review cannot be permanently deleted via API. Deletion requests archive the record (`archived = true`, `archived_at` set, causing `active_file_sha256` to become `NULL` so re-upload is possible if needed) and append an `ARCHIVED` audit log entry.
5. **BR-05 (Append-Only Audit Logs):** `AuditLog` entries are strictly append-only at the application and repository layer. No service, controller, or scheduled task may update or delete existing `AuditLog` rows.
6. **BR-06 (Approval Safety):** An invoice **cannot** transition to `ReviewStatus.APPROVED` while any blocking `VerificationIssue` (`resolved = false`) remains unresolved. Any authorized override or issue resolution must record a non-empty justification and append an `AuditLog` entry.
7. **BR-07 (No Entity Exposure):** API controllers accept and return immutable DTOs (`record` types), never JPA entities.
8. **BR-08 (File Security Boundary & Malware Scanning Roadmap):** Phase 4 enforces non-empty checks, size limits, extension/MIME/magic-byte verification, UUID filenames, outside-webroot storage, and path-traversal guards. Because magic-byte validation cannot detect embedded PDF scripts, polyglots, or malware, production deployment requires integrating quarantine-based antivirus/malware scanning (e.g., ClamAV/ICAP) and active-content PDF sanitization.

---

## 5. Identified Business Edge Cases

| # | Edge Case | Risk if Unhandled | Expected System Behavior |
| :--- | :--- | :--- | :--- |
| **1** | **Duplicate invoice with different filename** (`inv_scan1.pdf` vs `supplier_bill.pdf`) | Duplicate payment if checked only by filename. | Exact binary match triggers active `SHA-256` uniqueness (`409 Conflict` rejection); different scan/bytes with same normalized `(vendor, invoiceNumber)` is saved separately and flagged `POTENTIAL_DUPLICATE` for human review. |
| **2** | **Same invoice number with different letter casing** (`inv-2026-01` vs `INV-2026-01`) | Duplicate slips past case-sensitive SQL or string comparison. | Normalize to uppercase (`INV-2026-01`) before duplicate lookup via composite index. |
| **3** | **Vendor names with extra spaces or punctuation** (`"Acme  Ltd."` vs `"ACME LTD"`) | Same supplier treated as two distinct vendors. | Trim, collapse repeated whitespace, uppercase, and strip clearly irrelevant punctuation during vendor normalization. |
| **4** | **Same invoice number from different vendors** (Vendor A `#1001` & Vendor B `#1001`) | Legitimate invoice falsely blocked as duplicate. | Lookup spans `(normalized_vendor_name, normalized_invoice_number)` via non-unique composite index, permitting identical numbers across distinct vendors. |
| **5** | **Missing invoice number** | False duplicate match if empty string `""` is matched across incomplete invoices. | Store `NULL` (never `""`) when absent so duplicate lookup skips incomplete keys; flag as `MISSING_INFORMATION` for human review. |
| **6** | **Incorrect tax calculations & varied tax regimes** | Overpayment or false failures under a hardcoded single tax rate. | Java independently checks `subtotal + taxAmount == grandTotal` using configurable rounding tolerance and tax validation rules; flags `VALIDATION_FAILED` with field-level `VerificationIssue` when outside configured thresholds. |
| **7** | **Decimal precision / floating-point drift** (`0.1 + 0.2 != 0.3`) | False validation failures or penny mismatches. | Ban `float`/`double`; enforce `BigDecimal` with explicit scale and `RoundingMode.HALF_UP`. |
| **8** | **Negative quantities, credit notes & legitimate revisions** | Credit notes or revised invoices (`INV-100-REV1`) falsely blocked as duplicates or flagged as fraud. | Distinguish credit notes and revision suffixes via conservative normalization and document-type/sign checks; route to human review (`POTENTIAL_DUPLICATE` or `VALIDATION_FAILED` warning) instead of silent deletion or blocking. |
| **9** | **Missing invoice dates** (issue date or due date absent) | Broken payment scheduling or aging reports. | Allow persistence without crashing; record `MISSING_INFORMATION` issue on `invoiceDate` / `dueDate`. |
| **10** | **Unreadable / corrupted documents** (0-byte file, spoofed `.pdf`, encrypted/corrupted image) | Server crash (`500`) or silent bad extraction. | Phase 4 validates non-empty file and magic bytes on upload (`400 Bad Request`). Unreadable text/OCR in later phases routes to `UNCERTAIN_EXTRACTION`. |
| **11** | **Multiple line items** (dozens of lines with fractional quantities) | Truncated extraction or N+1 DB queries on read. | Separate normalized `invoice_items` table; fetch with join/targeted queries; sum all lines deterministically in Java. |
| **12** | **Different / mixed tax rates on one invoice** (20% standard + 0% exempt items) | False failure if backend assumes a single flat `subtotal * 0.20 == taxAmount`. | Validate `sum(lineTotals) == subtotal` and `subtotal + taxAmount == grandTotal` without hardcoding a single tax percentage. |
| **13** | **Repeated upload requests** (double-click or client retry) | Duplicate DB rows or orphaned files on disk. | Active-only `SHA-256` generated-column unique index catches identical resubmissions atomically and returns `409 Conflict`; compensating cleanup removes any newly written file if DB insert fails. |
| **14** | **Two users uploading the same invoice simultaneously** | Race condition bypassing application-level `existsBy...` check, causing `500` error or duplicate rows. | For identical file bytes, MySQL's `UNIQUE` index on `active_file_sha256` catches the race inside `@Transactional`, cleans up the second file, and returns `409 Conflict`. For differing file bytes with matching `(vendor, invoiceNumber)` during extraction, both invoices are saved and verification flags `POTENTIAL_DUPLICATE` for human review. |
