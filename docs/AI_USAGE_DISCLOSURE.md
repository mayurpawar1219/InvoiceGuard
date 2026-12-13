# AI Usage Disclosure — InvoiceGuard

## 1. Purpose

This document provides an accurate disclosure of where AI assistance and AI APIs were used during the design, implementation, testing, and documentation of **InvoiceGuard**. Application code in this repository was developed using AI-assisted engineering workflows under human direction, review, and verification rather than written purely manually.

---

## 2. AI Tools & Models Used

### Development & Engineering Workflow Tools
- **Antigravity (AI Coding & Testing Agent):** Used inside the local workspace for codebase implementation, refactoring, debugging, automated backend/frontend test execution, live Chrome browser automation, security & dependency auditing, and generating structured test and audit reports.
- **ChatGPT:** Used by the candidate for high-level architecture discussions, phased engineering prompt authoring, technical design review, and final submission preparation.

### Runtime Application AI Provider
- **Google Gemini API (`gemini-3.5-flash-lite` via Spring AI `2.0.3`):** Used strictly at runtime (`POST /api/invoices/{id}/extract`) to extract structured JSON invoice fields and line items from uploaded PDFs (PDFBox-extracted text or multimodal document fallback) and PNG/JPG images.

---

## 3. Trust Boundaries & Safety Architecture

InvoiceGuard enforces a strict architectural separation between **probabilistic AI extraction** and **deterministic financial/business verification**:

1. **AI Extracts Only — Never Approves:** Gemini is restricted to returning structured extraction payloads (`vendorName`, `invoiceNumber`, dates, currency, totals, line items, and optional uncertainty hints). Missing or illegible fields must remain `NULL`; AI output cannot authorize approval, override issues, or initiate payments.
2. **Independent Java Financial Verification (`BigDecimal`):** All arithmetic checks (`quantity × unitPrice`, line-item summation, `subtotal + tax = grandTotal`, cumulative rounding drift, negative/zero amount validation, and ISO-4217 precision checks) are executed deterministically in Java (`FinancialVerificationService`, `InvoiceVerificationService`) after extraction and on every human correction or approval attempt.
3. **Database-Enforced Duplicate Protection:** Exact file deduplication relies on MySQL 8's unique generated column index (`uq_invoices_active_sha256`), while potential business duplicates (`POTENTIAL_DUPLICATE`) are matched deterministically using normalized vendor and invoice-number indexes (`utf8mb4_0900_bin`).
4. **Human-in-the-Loop Resolution:** Uncertain extractions, financial discrepancies (`VALIDATION_FAILED`), potential duplicates (`POTENTIAL_DUPLICATE`), and negative-amount documents (such as credit notes) automatically block approval (`readyForApproval=false`, HTTP `409 APPROVAL_BLOCKED`) until an accounts clerk inspects the original document, corrects values, or resolves issues with a recorded reason.
5. **Append-Only Auditability & Fail-Closed Security:** Every extraction, verification run, field edit, issue resolution, and review decision writes an immutable entry to `audit_logs`. Runtime API calls use externalized environment credentials (`GEMINI_API_KEY`) inside a bounded-concurrency executor with explicit timeouts and fail-closed authorization for privileged overrides until server-side SSO/RBAC is added.

---

## 4. Verification Summary

AI-assisted implementation and live Gemini extraction behavior were verified through executed builds and tests documented in:
- [PHASE_10_TEST_REPORT.md](PHASE_10_TEST_REPORT.md)
- [PHASE_11_SECURITY_REVIEW.md](PHASE_11_SECURITY_REVIEW.md)
- [AUTOMATED_E2E_TEST_REPORT.md](AUTOMATED_E2E_TEST_REPORT.md)
- [FIVE_INVOICE_AUTOMATED_TEST_REPORT.md](FIVE_INVOICE_AUTOMATED_TEST_REPORT.md)
- [VERIFICATION_LOG.md](VERIFICATION_LOG.md)
