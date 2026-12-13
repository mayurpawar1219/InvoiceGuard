# Questions and Assumptions — InvoiceGuard

**Document Status:** Draft v1.0 (Phase 1)  
**Target Stakeholder:** City Council Accounts Payable & Finance Operations  
**Purpose:** Capture open business, compliance, and operational questions for the city council while establishing practical working assumptions so engineering proceeds without blocking.

---

## Governance Rule

> Unanswered stakeholder questions **must not stall development**. Each open question below is paired with a **Working Assumption** that drives Phases 2–4 design and can be adjusted in configuration or subsequent phases once the council confirms final policy.

---

## 1. Supported Formats, Languages, and Currencies

### Questions for the Council
1. **File formats & size:** Are invoices received exclusively as PDF, JPG, and PNG, or are multi-page TIFFs, Word documents, or email attachments (`.eml`/`.msg`) also common? What is the maximum page count and file size of a typical supplier invoice?
2. **Document quality:** Roughly what percentage of PDFs are digitally generated (selectable text) versus scanned image PDFs?
3. **Languages:** Are all supplier invoices in English, or does the council process Welsh/regional or international supplier invoices?
4. **Currencies:** Are all council payments settled in a single domestic currency (e.g., GBP), or must multi-currency invoices (EUR, USD) and FX rates be supported?

### Working Assumptions
- **Supported file types (Phase 1–4):** `PDF` (`.pdf`), `JPEG` (`.jpg`, `.jpeg`), and `PNG` (`.png`).
- **Content verification:** Uploaded files are validated against extension, declared MIME type, **and** binary magic bytes (`%PDF-`, JPEG `FF D8 FF`, PNG `89 50 4E 47`) to prevent disguised files.
- **File size limit:** Maximum **10 MB** per uploaded document (configurable via environment variable `MAX_UPLOAD_SIZE`).
- **Language:** Primary extraction target is **English**; UTF-8 (`utf8mb4` in MySQL) is used throughout so vendor names with accented or international characters are stored accurately.
- **Currency:** Each invoice stores an explicit 3-character **ISO-4217 currency code** (`CHAR(3)`), remaining `NULL` prior to extraction. No single currency (such as GBP, USD, or EUR) is assumed to be universally valid. If an extracted invoice has a missing or uncertain currency, the system **must not** silently assign a default currency; instead, it preserves the unknown (`NULL`) value and flags a `VerificationIssue` (`MISSING_INFORMATION` or `UNCERTAIN_EXTRACTION`) for human review—unless an explicitly approved deployment configuration policy enables a specific fallback behavior (disabled by default). Monetary amounts use `BigDecimal` with configurable scale and rounding mode (defaulting to scale `2` with `RoundingMode.HALF_UP` for standard decimal currencies, and scale `4` for quantities and unit prices). Cross-currency conversion is out of scope for Phases 1–4.

---

## 2. Duplicate Invoice Definition

### Questions for the Council
1. **Primary duplicate key:** Is an invoice uniquely identified by `(Supplier/Vendor + Invoice Number)`, or can a supplier legally reuse the same invoice number across different financial years or departments?
2. **Credit notes & revisions:** How should credit notes or revised invoices (e.g., `INV-100-REV1` or `-100.00`) be distinguished from accidental duplicates?
3. **Resubmission handling:** If an accounts clerk accidentally uploads the exact same file twice (same filename or renamed filename), should the second attempt be blocked immediately (`409 Conflict`) or stored and flagged as `POTENTIAL_DUPLICATE` for human review?

### Working Assumptions
- **Distinguishing confirmed duplicates, potential duplicates, credit notes, and legitimate revisions:**
  - **Exact binary duplicate (rejected at upload):** Detected via `SHA-256` content hash (`file_sha256`) across active (non-archived) invoices, regardless of filename. Concurrent or repeated uploads of identical file bytes are rejected atomically with a controlled `409 Conflict` business response and never create a duplicate active record.
  - **Potential duplicate (saved and flagged):** Detected via normalized `(normalizedVendorName, normalizedInvoiceNumber)` when the file content (`SHA-256`) differs (e.g., a re-scan or PDF vs. image version of the same bill). The invoice **is saved** as a separate record and flagged `POTENTIAL_DUPLICATE` for human comparison rather than blocked at the database layer.
  - **Credit notes:** Invoices indicating a credit note (via document type/label or negative credit-note semantics) referencing an original invoice number must not be silently collapsed into the original invoice as a duplicate; they are stored and routed for distinct review.
  - **Legitimate revisions:** Amended or revised invoices (e.g., `INV-100-REV1`, `INV-100-V2`, or updated re-issues) are preserved by conservative normalization (retaining distinguishing suffixes/revision tokens) and saved for human comparison against prior versions instead of being rejected.
- **Conservative normalization:**
  - Vendor name normalization: trim, convert to uppercase, collapse repeated whitespace, and strip common non-essential punctuation while preserving distinguishing alphanumeric words.
  - Invoice number normalization: trim, convert to uppercase, collapse internal whitespace, and remove clearly irrelevant boundary punctuation without stripping meaningful separators or revision suffixes (so `INV-100`, `INV-100A`, and `INV-100-REV1` remain distinct, while `" inv-100 "` and `"INV-100"` match).
- **Database indexing & concurrency strategy (MySQL 8):**
  - **Active-only `SHA-256` uniqueness in MySQL 8:** Because MySQL 8 does not support partial unique indexes (`WHERE archived = 0`), active-record uniqueness is enforced using a stored **nullable generated column** (`active_file_sha256` that evaluates to `file_sha256` when `archived = 0`, and `NULL` when `archived = 1`) backed by a standard `UNIQUE` index. Since MySQL 8 permits multiple `NULL` values in a unique index, archived invoices never block re-uploading a previously archived document, while concurrent uploads of an active document are prevented atomically.
  - **No unique constraint on `(normalized_vendor_name, normalized_invoice_number)`:** A **non-unique** composite index supports fast duplicate lookups without blocking different scans, revisions, or credit notes from being persisted and flagged `POTENTIAL_DUPLICATE`.
- **Controlled conflict handling:** Any `SHA-256` uniqueness violation produces a controlled `409 Conflict` response with compensating cleanup of any newly written file, never an unhandled `500` error or orphaned file.

---

## 3. Document Retention and Deletion Policy

### Questions for the Council
1. **Statutory retention period:** How many years must municipal supplier invoices and audit logs be retained for financial audit and Freedom of Information compliance (commonly 6–7 years in local government)?
2. **Deletion rights:** Under what circumstances—if any—may a clerk permanently delete an uploaded invoice (e.g., wrong non-invoice PDF uploaded by mistake before verification)?
3. **Storage location:** Can raw documents be stored on encrypted local/network block storage on council servers, or is a specific object store (e.g., S3/Azure Blob) mandated?

### Working Assumptions
- **Retention & soft-archival:** Financial records and documents with audit history or unresolved review **must never be hard-deleted**. `DELETE /api/v1/invoices/{id}` performs a **controlled soft-archive** (`archived = true`, `archived_at` timestamp) and appends an `ARCHIVED` entry to `audit_logs`.
- **Operational safeguard:** Archived invoices are excluded from active clerk queues by default while remaining traceable in the database and document store for compliance audits.
- **Storage architecture:** Documents are stored on local filesystem storage **outside the public webroot** using generated UUID filenames (never trusting client-supplied filenames for filesystem paths). The storage abstraction is isolated behind a service interface so migrating to S3/Azure Blob in production requires changing only the storage implementation.

---

## 4. Clerk Editing and Human Review Permissions

### Questions for the Council
1. **Editable fields:** Which extracted fields may an accounts clerk correct manually (e.g., vendor name, invoice number, dates, line items, tax, totals), and are certain corrections restricted to senior supervisors?
2. **Override of validation failures:** Can a clerk approve an invoice that failed arithmetic verification (for instance, due to a supplier's unusual rounding method), and does that require a mandatory justification comment?
3. **Payment integration:** Does InvoiceGuard export approved invoice JSON/CSV to an ERP (such as SAP, Oracle, or Agresso), or do clerks copy verified values manually?

### Working Assumptions
- **Append-only audit trail:** `AuditLog` records are strictly **append-only** through application operations. The application must never expose update or delete operations for audit logs; corrections, overrides, and state changes always append new entries capturing `action`, `previousValue`, `newValue`, `performedBy`, and `timestamp`.
- **Full auditability on edits:** Clerks will be permitted (in later phases) to correct extracted fields and resolve `VerificationIssue` items, with every field modification appending a new immutable `AuditLog` record.
- **No automated payment initiation:** InvoiceGuard strictly stops at verification and human approval readiness. It **never** triggers payments automatically.
- **Approval safety & no silent overrides:** An invoice **cannot** transition to `APPROVED` while any blocking `VerificationIssue` remains unresolved. Any authorized override or issue resolution must include a non-empty written justification and append a corresponding `AuditLog` entry.

---

## 5. Accuracy Thresholds and Verification Rules

### Questions for the Council
1. **Rounding tolerance:** What penny/cent rounding tolerance (e.g., `£0.01` or `£0.02`) is acceptable when comparing `sum(lineTotals) + taxAmount` against `grandTotal`?
2. **Tax rate rules:** Do invoices mix multiple VAT/tax rates on a single invoice (e.g., 20% standard, 5% reduced, 0% exempt), or is tax applied as a single invoice-level percentage?
3. **AI confidence expectations:** When AI extraction marks a field as low-confidence (due to smudged scans or handwriting), should the system always route the invoice to human review?

### Working Assumptions
- **Configurable tax and rounding validation:** Tax and rounding checks must not hardcode a universal tax rate (e.g., 20% VAT) or a single fixed rounding tolerance across all jurisdictions and supplier contracts. Rounding tolerance (e.g., `0.01`), rounding mode (`RoundingMode.HALF_UP`), and tax validation rules (whether invoice-level vs. line-level tax checks apply, permitted tax-exempt/zero-tax items) are externalized via application configuration.
- **Deterministic Java arithmetic:** Java (`BigDecimal` using the configured scale and rounding mode) independently verifies `quantity * unitPrice = lineTotal`, `sum(lineTotal) = subtotal`, and `subtotal + taxAmount = grandTotal` within configured tolerance bounds.
- **Explicit tolerance handling:** Minor rounding discrepancies within the configured tolerance may be flagged as `WARNING` / minor variance, whereas discrepancies exceeding configured tolerance produce a `VALIDATION_FAILED` outcome with `ERROR` / `CRITICAL` severity.
- **Mixed tax rates:** Line-item totals and invoice-level `subtotal + taxAmount = grandTotal` are verified without assuming a single flat tax percentage applies to every line item.
- **Trust boundary on AI confidence:** AI confidence scores are **never** treated as proof of financial correctness. Low extraction confidence routes the invoice to `UNCERTAIN_EXTRACTION` for human review, while high AI confidence still undergoes full deterministic Java verification.

---

## 6. Security, Authentication, and Access Requirements

### Questions for the Council
1. **Authentication & SSO:** Must InvoiceGuard integrate with the council's Identity Provider (e.g., Azure AD / Entra ID via OIDC/SAML)?
2. **Role-based access control (RBAC):** What roles exist (e.g., Upload Clerk, Accounts Reviewer, Finance Approver, System Auditor)?
3. **PII / GDPR & malware scanning:** Do supplier invoices contain personal data (sole-trader bank details, home addresses), and must uploads pass through an antivirus/ClamAV scanner before processing?

### Working Assumptions
- **Phased security boundary:** Phases 1–4 focus on core data integrity, secure file handling (extension + MIME + magic-byte verification, UUID filenames, path traversal prevention, storage outside webroot, `X-Content-Type-Options: nosniff`, no stack-trace leakage, externalized secrets via environment variables), and append-only auditability without prematurely adding Spring Security/OAuth2 boilerplate before council IdP details are confirmed.
- **Documented file security limitations (Phases 1–4):**
  - Magic-byte and MIME checks verify file header signatures only; they do **not** inspect compressed streams, embedded PDF JavaScript/actions, polyglot files, or malicious payloads.
  - Local filesystem storage in Phases 1–4 does not provide OS-independent encryption at rest or automated virus quarantine.
- **Future malware scanning & production hardening requirements:**
  - Integrate synchronous or quarantine-staged **antivirus/malware scanning** (e.g., ClamAV / ICAP service) on every uploaded document before extraction or clerk download.
  - Enforce PDF active-content sanitization or safe sandboxed rendering in the browser viewer.
  - Enable council OIDC/SSO authentication, RBAC authorization, TLS termination, and encrypted storage at rest prior to production deployment.
- **Audit actor tracking:** `AuditLog.performedBy` is modeled from Day 1 (defaulting to `"SYSTEM"` or request-context actor in Phase 4) so RBAC/OIDC user identities drop directly into the append-only audit trail when authentication is added.
