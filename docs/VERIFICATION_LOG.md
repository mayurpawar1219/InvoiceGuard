# InvoiceGuard Verification Log — Five-Invoice Automated Run

This log records the observed extraction, Java verification, duplicate-detection, approval-readiness, and MySQL persistence results from the automated Chrome UI execution of the five sample documents plus the exact SHA-256 duplicate test (see [FIVE_INVOICE_AUTOMATED_TEST_REPORT.md](FIVE_INVOICE_AUTOMATED_TEST_REPORT.md) and [screenshots/](screenshots/)).

> **Verification Outcome Distinction:**  
> - `VALID`: Java financial arithmetic and duplicate checks passed (`readyForApproval=true`, `PENDING_REVIEW`).  
> - `VALIDATION_FAILED`: Java detected one or more blocking arithmetic, tax, or negative-amount errors (`readyForApproval=false`, routed to `REQUIRES_ATTENTION`).  
> - `POTENTIAL_DUPLICATE`: Same normalized vendor name and invoice number as an active record with different file content (`readyForApproval=false`, routed to `REQUIRES_ATTENTION`).  
> - **Human-Review Outcomes:** Problematic or unsupported documents (such as the financial mismatch, potential duplicate, and negative-value credit note) are blocked from automatic approval and require explicit clerk resolution or correction.

---

## Summary Matrix

| Step | Test File | Invoice ID | Extraction Result | Java Verification Status | Issues Detected | Approval Readiness | Final Outcome |
| :---: | :--- | :---: | :--- | :--- | :---: | :---: | :--- |
| 2 | `01_valid_invoice.pdf` | `#48` | Complete (`PDF_TEXT`) | `VALID` | `0` | `true` (`Ready for Approval`) | `PENDING_REVIEW` (left unapproved for duplicate test) |
| 3 | `02_financial_mismatch.pdf` | `#49` | Complete (`PDF_TEXT`) | `VALIDATION_FAILED` | `2` blocking | `false` (`Not Ready`) | `REQUIRES_ATTENTION`; UI approval attempt rejected (`409 APPROVAL_BLOCKED`) |
| 4 | `03_missing_metadata.pdf` | `#50` | Complete (`PDF_TEXT`) | `VALID` | `0` | `true` (`Ready for Approval`) | `PENDING_REVIEW` (optional absent metadata did not trigger false error) |
| 5 | `04_potential_duplicate_invoice.pdf` | `#51` | Complete (`PDF_TEXT`) | `POTENTIAL_DUPLICATE` | `1` blocking | `false` (`Not Ready`) | `REQUIRES_ATTENTION` (flagged against active `#48` for human review) |
| 6 | `05_credit_note.pdf` | `#52` | Complete (`PDF_TEXT`) | `VALIDATION_FAILED` | `5` blocking | `false` (`Not Ready`) | **Not verified as valid**; `REQUIRES_ATTENTION` (human review gate) |
| 7 | `01_valid_invoice.pdf` (re-upload) | — | N/A | N/A (Upload Gate) | SHA-256 lock | N/A | Rejected at upload (`HTTP 409 DUPLICATE_DOCUMENT_CONTENT`) |

---

## Detailed Case Records

### 1. Valid Supplier Invoice — `01_valid_invoice.pdf` (Invoice `#48`)
- **Test File:** `01_valid_invoice.pdf` (`2,870 B`, SHA-256 `79deadf1de732457ea3656bdd0ed561694eab70d81730a2c89c96d40c39dcf39`)
- **Expected Behavior:** Upload succeeds (`201`), Gemini extracts exact header and 3 line items, Java arithmetic and duplicate checks pass, invoice becomes eligible for approval (`VALID` / `Ready for Approval`), and remains unapproved for Steps 5 and 7.
- **Actual Extracted Information:**
  - Vendor: `Northstar Office Supplies Ltd`
  - Invoice Number: `NOS-2026-0418`
  - Invoice Date: `2026-12-05`, Due Date: `2027-01-04`, Currency: `GBP`
  - Line Items (`3`):
    1. `A4 Copier Paper (■)`: `10.0000 × 4.5000 = 45.00`
    2. `Black Toner Cartridge`: `2.0000 × 68.0000 = 136.00`
    3. `Desk Organiser`: `3.0000 × 12.0000 = 36.00`
  - Subtotal: `217.00`, Tax (VAT): `43.40`, Grand Total: `260.40`
- **Java Verification Result:** `VALID` (`217.00` line-item sum match; `217.00 + 43.40 = 260.40` grand total match; zero active duplicates).
- **Issues Detected:** `0` issues.
- **Approval Readiness:** `readyForApproval=true` (`Ready for Approval`).
- **Final Outcome:** Persisted in `invoicedb` with `reviewStatus=PENDING_REVIEW`, `3` audit events (`UPLOADED`, `EXTRACTED`, `VERIFIED`). Evidence: [02_file01_valid_verified.png](screenshots/02_file01_valid_verified.png).

---

### 2. Financial Mismatch Invoice — `02_financial_mismatch.pdf` (Invoice `#49`)
- **Test File:** `02_financial_mismatch.pdf` (`2,710 B`, SHA-256 `6df11624fcebd19104b864c5f334a07f06ee7329253e967d01d8934ae8d943bf`)
- **Expected Behavior:** Upload succeeds (`201`), Gemini extracts printed values verbatim (`Grand Total: 499.00`), Java detects the `GBP 55.00` grand-total discrepancy (`499.00 != 444.00`), marks invoice not ready, and rejects normal approval.
- **Actual Extracted Information:**
  - Vendor: `Harbour Facilities Services`
  - Invoice Number: `HFS-77821`
  - Invoice Date: `2026-12-06`, Due Date: `2027-01-05`, Currency: `GBP`
  - Line Items (`2`):
    1. `Emergency lighting inspection`: `2.0000 × 125.0000 = 250.00`
    2. `Replacement exit signs`: `4.0000 × 30.0000 = 120.00`
  - Subtotal: `370.00`, Tax (VAT): `74.00`, Grand Total: `499.00`
- **Java Verification Result:** `VALIDATION_FAILED` (Line items and `370.00` subtotal passed; grand-total reconciliation failed against calculated `444.00`).
- **Issues Detected (`2`, both `blocksApproval=true`):**
  1. `UNCERTAIN_EXTRACTION` (`WARNING`, `grandTotal`): AI confidence `0.5` noting grand total mismatch in source document.
  2. `TAX_MISMATCH` (`ERROR`, `grandTotal`): `"Grand total (499.00) does not equal subtotal + tax (444.00)."`
- **Approval Readiness:** `readyForApproval=false` (`Invoice has 2 unresolved blocking verification issue(s).`).
- **Final Outcome:** Clicking `Approve Invoice` -> `Confirm Approval` in the Chrome UI was rejected by the backend with **HTTP `409 APPROVAL_BLOCKED`**. Invoice remained unapproved (`REQUIRES_ATTENTION`) with `3` audit events (`UPLOADED`, `EXTRACTED`, `VERIFIED`). Evidence: [03_file02_mismatch_blocked.png](screenshots/03_file02_mismatch_blocked.png).

---

### 3. Missing Optional Metadata — `03_missing_metadata.pdf` (Invoice `#50`)
- **Test File:** `03_missing_metadata.pdf` (`2,739 B`, SHA-256 `c2eb7936fc92c5a3b1975277459221044cf90bfcd9f452545c98da868f567096`)
- **Expected Behavior:** Supplier tax registration and purchase order reference are intentionally absent from the PDF while all required invoice fields and totals are valid; the system should distinguish missing optional details from missing mandatory fields and not falsely mark the invoice invalid.
- **Actual Extracted Information:**
  - Vendor: `Cedar Cleaning Co`
  - Invoice Number: `CCC-2026-119`
  - Invoice Date: `2026-12-07`, Due Date: `2027-01-06`, Currency: `GBP`
  - Line Items (`2`):
    1. `Office cleaning service`: `1.0000 × 180.0000 = 180.00`
    2. `Consumables`: `1.0000 × 22.5000 = 22.50`
  - Subtotal: `202.50`, Tax (VAT): `40.50`, Grand Total: `243.00`
- **Java Verification Result:** `VALID` (required identity, date, currency, line-item math, and total reconciliation all passed).
- **Issues Detected:** `0` issues (`0` blocking, `0` warnings).
- **Approval Readiness:** `readyForApproval=true` (`Ready for Approval`).
- **Final Outcome:** Persisted as `VALID` / `PENDING_REVIEW` with `3` audit events (`UPLOADED`, `EXTRACTED`, `VERIFIED`), demonstrating that absent optional tax registration / PO metadata does not produce false validation failures. Evidence: [04_file03_missing_metadata.png](screenshots/04_file03_missing_metadata.png).

---

### 4. Potential Business Duplicate — `04_potential_duplicate_invoice.pdf` (Invoice `#51`)
- **Test File:** `04_potential_duplicate_invoice.pdf` (`2,943 B`, SHA-256 `6e97e238ff9190767d3f6211ac322325c1036cd6df3fe3d183f331906d4ccc21`)
- **Expected Behavior:** Different PDF binary allows upload (`201`) with a distinct SHA-256 from `#48`; normalized vendor + invoice number detection flags `POTENTIAL_DUPLICATE` for human review rather than silently approving or rejecting on upload.
- **Actual Extracted Information:**
  - Vendor: `Northstar Office Supplies Ltd`, Invoice Number: `NOS-2026-0418`
  - Invoice Date: `2026-12-05`, Due Date: `2027-01-04`, Currency: `GBP`
  - Subtotal: `217.00`, Tax: `43.40`, Grand Total: `260.40`, `3` line items (`45.00`, `136.00`, `36.00`)
- **Java Verification Result:** `POTENTIAL_DUPLICATE` (arithmetic checks passed, normalized business identity matched active `#48`).
- **Issues Detected (`1`, `blocksApproval=true`):**
  1. `POTENTIAL_DUPLICATE` (`CRITICAL`, `invoiceNumber`): `"Potential business duplicate matching active invoice(s): #48 (01_valid_invoice.pdf)."`
- **Approval Readiness:** `readyForApproval=false` (`Not Ready`).
- **Final Outcome:** Persisted as a separate invoice (`#51`) routed to human review (`REQUIRES_ATTENTION`), with UI duplicate banner referencing `#48` and `3` audit events (`UPLOADED`, `EXTRACTED`, `VERIFIED`). Evidence: [05_file04_potential_duplicate.png](screenshots/05_file04_potential_duplicate.png).

---

### 5. Credit Note With Negative Values — `05_credit_note.pdf` (Invoice `#52`)
- **Test File:** `05_credit_note.pdf` (`2,720 B`, SHA-256 `bab13ff83d8f29572e8d811600aa4ddbda3bc4426460b27bfa9e457ac98eb6a3`)
- **Expected Behavior:** Preserve negative amounts without silently converting them to positive values; because the system currently targets standard positive supplier invoices and lacks a dedicated credit-note document workflow, flag it safely for human review instead of forcing approval.
- **Actual Extracted Information:**
  - Vendor: `Metroline Equipment Rentals`, Number: `CRN-2026-0092`
  - Invoice Date: `2026-12-08`, Due Date: `2026-12-08`, Currency: `GBP`
  - Line Items (`1`): `Credit for returned safety barriers`: qty `2.0000`, unitPrice `35.0000`, lineTotal `-70.00`
  - Subtotal: `-70.00`, Tax (VAT Adjustment): `-14.00`, Grand Total: `-84.00`
- **Java Verification Result:** **`VALIDATION_FAILED`** *(Not verified as valid — safely blocked under positive-invoice rules)*.
- **Issues Detected (`5`, all `blocksApproval=true`):**
  1. `NEGATIVE_OR_ZERO_AMOUNT` (`ERROR`, `grandTotal`): `"Grand total must be positive (possible credit note or extraction error): -84.00"`
  2. `NEGATIVE_OR_ZERO_AMOUNT` (`ERROR`, `subtotal`): `"Subtotal is negative: -70.00"`
  3. `NEGATIVE_OR_ZERO_AMOUNT` (`ERROR`, `taxAmount`): `"Tax amount is negative: -14.00"`
  4. `NEGATIVE_OR_ZERO_AMOUNT` (`ERROR`, `lineItems[1].lineTotal`): `"Line 1 has negative line total: -70.00"`
  5. `ARITHMETIC_MISMATCH` (`ERROR`, `lineItems[1].lineTotal`): `"Line 1 total (-70.00) does not equal quantity * unitPrice (70.00)."`
- **Approval Readiness:** `readyForApproval=false` (`Not Ready`).
- **Final Outcome:** Routed safely to human review (`REQUIRES_ATTENTION`), with negative credit values preserved intact in MySQL and `3` audit events (`UPLOADED`, `EXTRACTED`, `VERIFIED`). Dedicated `CREDIT_NOTE` classification remains a documented system limitation. Evidence: [06_file05_credit_note.png](screenshots/06_file05_credit_note.png).

---

### 6. Exact Binary Duplicate Re-Upload — `01_valid_invoice.pdf` (Step 7)
- **Test File:** `01_valid_invoice.pdf` (re-uploaded verbatim while `#48` remained active in `invoicedb`)
- **Expected Behavior:** MySQL's `uq_invoices_active_sha256` active-file constraint rejects the duplicate file with **HTTP `409 Conflict`**, prevents creation of a second active invoice row, cleans up any temporary stored file, and surfaces a clear error alert in the React UI.
- **Actual Extracted Information / Verification:** Not applicable — rejected deterministically during upload before persistence or extraction.
- **Issues Detected / Constraint Triggered:** Exact SHA-256 collision on `79deadf1de732457ea3656bdd0ed561694eab70d81730a2c89c96d40c39dcf39` against active `#48`.
- **Approval Readiness:** Not applicable.
- **Final Outcome:** Upload returned **HTTP `409`** (`errorCode: DUPLICATE_DOCUMENT_CONTENT`), the UI rendered the alert `"An active invoice with identical document content (SHA-256) already exists."`, and direct MySQL inspection confirmed `count_with_file01_sha256_active = 1`. Evidence: [07_step7_exact_duplicate_409.png](screenshots/07_step7_exact_duplicate_409.png).
