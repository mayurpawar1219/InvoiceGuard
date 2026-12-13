# Five-Invoice Automated End-to-End Test Report — InvoiceGuard

## 1. Test Execution Summary

All five attached sample PDFs (`01_valid_invoice.pdf` through `05_credit_note.pdf`) were located verbatim from the session's uploaded attachments, verified byte-for-byte with SHA-256 checksums, and executed end-to-end through real headless Google Chrome against the running React/Vite frontend (`http://localhost:5173`), Spring Boot backend (`http://localhost:8080`), live Gemini extraction (`gemini-3.5-flash-lite`), and MySQL `8.0.41` (`invoicedb`).

- **Pre-Test Database Note (No Deletion Policy Preserved):** Prior active records `#46` (`01_valid_invoice.pdf`) and `#47` (`02_financial_mismatch.pdf`) existed in `invoicedb` from earlier manual testing. To test fresh UI upload and exact SHA-256 duplicate rejection without deleting or modifying database rows directly, `#46` and `#47` were soft-archived via `PATCH /api/invoices/{id}/archive` (preserving both records and their full audit trails with `archived=1`), leaving pre-existing invoice `#4` (`NS-2026-1048`) untouched.
- **Browser Execution Summary:** `7/7` automated workflow steps **`PASS`**, `0` failed, **`0` console errors**, **`0` page errors**, **`0` unexpected `/api` HTTP errors**.

| File | Upload | Gemini Extraction | Verification Outcome (Test Status) | Expected Result | Actual Result |
| :--- | :---: | :---: | :--- | :--- | :--- |
| `01_valid_invoice.pdf` | **PASS** (`201`, `#48`) | **PASS** (`200`, `PDF_TEXT`) | `VALID`, `ready=true` (**Test PASS**) | 3 line items, subtotal `217.00`, VAT `43.40`, total `260.40`, `VALID`, eligible for approval | Extracted exact fields & 3 items; Java verified all checks; `Ready for Approval`; kept unapproved for duplicate test |
| `02_financial_mismatch.pdf` | **PASS** (`201`, `#49`) | **PASS** (`200`, `PDF_TEXT`) | `VALIDATION_FAILED`, `ready=false` (**Test PASS**) | Detect `55.00` discrepancy (`499.00 != 444.00`), create blocking issue, reject normal approval (`409`) | Verification flagged `VALIDATION_FAILED` (`Grand total (499.00) does not equal subtotal + tax (444.00)`, `2` blocking issues); UI approval rejected with HTTP `409 APPROVAL_BLOCKED` |
| `03_missing_metadata.pdf` | **PASS** (`201`, `#50`) | **PASS** (`200`, `PDF_TEXT`) | `VALID`, `ready=true` (**Test PASS**) | Missing optional fields (supplier tax ID & PO ref) must not falsely fail invoice when core fields & math are valid | Extracted exact header & 2 items (`202.50 + 40.50 = 243.00`); `0` blocking issues, `0` warnings; `VALID` & `Ready for Approval` |
| `04_potential_duplicate_invoice.pdf` | **PASS** (`201`, `#51`) | **PASS** (`200`, `PDF_TEXT`) | `POTENTIAL_DUPLICATE`, `ready=false` (**Test PASS**) | Upload succeeds with distinct SHA-256; normalized identity matches `#48` and flags `POTENTIAL_DUPLICATE` for human review | Uploaded cleanly with distinct SHA-256 (`6e97e238...`); flagged `POTENTIAL_DUPLICATE` matching `#48 (01_valid_invoice.pdf)`; `REQUIRES_ATTENTION`, `ready=false` |
| `05_credit_note.pdf` | **PASS** (`201`, `#52`) | **PASS** (`200`, `PDF_TEXT`) | `VALIDATION_FAILED` / `REQUIRES_ATTENTION`, `ready=false` (**Blocked from auto-approval — Test PASS**) | Preserve negative amounts (`-70.00`, `-14.00`, `-84.00`); do not approve into positive invoice workflow; safely flag for human review | Verification **did not approve** (`VALIDATION_FAILED`, `ready=false`); negative amounts preserved (`-70.00`, `-14.00`, `-84.00`); Java created `5` blocking human-review issues (`NEGATIVE_OR_ZERO_AMOUNT` with credit-note hint + `ARITHMETIC_MISMATCH`) |
| `01_valid_invoice.pdf` (Exact Duplicate — Step 7) | **Rejected `409`** (**Test PASS**) | N/A | N/A | Reject identical file binary via active SHA-256 constraint (`409`), create no second record, show UI error | HTTP `409 DUPLICATE_DOCUMENT_CONTENT`; alert shown: `"An active invoice with identical document content (SHA-256) already exists."`; MySQL count remained `1` |

---

## 2. Sample Files Staging & Invoice IDs

| Sample File | Size | SHA-256 Checksum | Created Invoice ID |
| :--- | :---: | :--- | :---: |
| `01_valid_invoice.pdf` | `2,870 B` | `79deadf1de732457ea3656bdd0ed561694eab70d81730a2c89c96d40c39dcf39` | **`#48`** |
| `02_financial_mismatch.pdf` | `2,710 B` | `6df11624fcebd19104b864c5f334a07f06ee7329253e967d01d8934ae8d943bf` | **`#49`** |
| `03_missing_metadata.pdf` | `2,739 B` | `c2eb7936fc92c5a3b1975277459221044cf90bfcd9f452545c98da868f567096` | **`#50`** |
| `04_potential_duplicate_invoice.pdf` | `2,943 B` | `6e97e238ff9190767d3f6211ac322325c1036cd6df3fe3d183f331906d4ccc21` | **`#51`** |
| `05_credit_note.pdf` | `2,720 B` | `bab13ff83d8f29572e8d811600aa4ddbda3bc4426460b27bfa9e457ac98eb6a3` | **`#52`** |

---

## 3. Extracted Values, Financial Verification & Human Review Outcomes

### Invoice `#48` — `01_valid_invoice.pdf`
- **Extracted Header:** Vendor `Northstar Office Supplies Ltd`, Invoice `#` `NOS-2026-0418`, Invoice Date `2026-12-05`, Due Date `2027-01-04`, Currency `GBP`, Subtotal `217.00`, Tax `43.40`, Grand Total `260.40`.
- **Line Items (`3`):**
  1. `A4 Copier Paper (■)` (UTF-8 `E296A0` verified in MySQL): `10.0000 × 4.5000 = 45.00`
  2. `Black Toner Cartridge`: `2.0000 × 68.0000 = 136.00`
  3. `Desk Organiser`: `3.0000 × 12.0000 = 36.00`
- **Verification & Review:** All Java arithmetic and duplicate checks passed (`VALID`, `PENDING_REVIEW`, `readyForApproval=true`, `0` issues). Kept unapproved per test plan.

### Invoice `#49` — `02_financial_mismatch.pdf`
- **Extracted Header:** Vendor `Harbour Facilities Services`, Invoice `#` `HFS-77821`, Invoice Date `2026-12-06`, Due Date `2027-01-05`, Currency `GBP`, Subtotal `370.00`, Tax `74.00`, Grand Total `499.00`.
- **Line Items (`2`):**
  1. `Emergency lighting inspection`: `2.0000 × 125.0000 = 250.00`
  2. `Replacement exit signs`: `4.0000 × 30.0000 = 120.00`
- **Verification & Review:** Line items and subtotal (`370.00`) verified cleanly, while Grand Total failed (`TAX_MISMATCH ERROR` — `"Grand total (499.00) does not equal subtotal + tax (444.00)."` — GBP `55.00` discrepancy, plus AI uncertainty warning `UNCERTAIN_EXTRACTION` on `grandTotal`). Status set to `VALIDATION_FAILED` / `REQUIRES_ATTENTION`, `readyForApproval=false`. Clicking `Approve Invoice` -> `Confirm Approval` in the UI failed with HTTP **`409 APPROVAL_BLOCKED`** and displayed the blocking issues alert.

### Invoice `#50` — `03_missing_metadata.pdf`
- **Extracted Header:** Vendor `Cedar Cleaning Co`, Invoice `#` `CCC-2026-119`, Invoice Date `2026-12-07`, Due Date `2027-01-06`, Currency `GBP`, Subtotal `202.50`, Tax `40.50`, Grand Total `243.00`.
- **Line Items (`2`):**
  1. `Office cleaning service`: `1.0000 × 180.0000 = 180.00`
  2. `Consumables`: `1.0000 × 22.5000 = 22.50`
- **Missing-Field Handling:** Supplier tax registration and purchase order reference are absent from the PDF. Because InvoiceGuard's domain model requires core identity/dates/currency/totals rather than optional tax IDs or PO numbers, **no false failure or blocking issue was generated** (`VALID`, `PENDING_REVIEW`, `readyForApproval=true`, `0` issues).

### Invoice `#51` — `04_potential_duplicate_invoice.pdf`
- **Extracted Header & Items:** Identical business values (`Northstar Office Supplies Ltd`, `NOS-2026-0418`, `217.00` + `43.40` = `260.40`, 3 line items) uploaded from a distinct PDF binary (`SHA-256 = 6e97e238...` vs `#48`'s `79deadf1...`).
- **Duplicate Detection & Review:** Upload succeeded (`201`). Java verification detected normalized identity collision with active `#48`, creating a `CRITICAL POTENTIAL_DUPLICATE` blocking issue (`"Potential business duplicate matching active invoice(s): #48 (01_valid_invoice.pdf)."`), marking `#51` as `POTENTIAL_DUPLICATE` / `REQUIRES_ATTENTION` and `readyForApproval=false`.

### Invoice `#52` — `05_credit_note.pdf`
- **Extracted Header & Items:** Vendor `Metroline Equipment Rentals`, Number `CRN-2026-0092`, Invoice/Due Date `2026-12-08`, Currency `GBP`, Subtotal `-70.00`, Tax `-14.00`, Grand Total `-84.00`, Line 1 (`Credit for returned safety barriers`: qty `2.0000`, unitPrice `35.0000`, lineTotal `-70.00`). Negative amounts were preserved faithfully without sign conversion.
- **Verification & Credit Note Limitation (Human Review Outcome, Not Valid Approval):** Because InvoiceGuard currently enforces strictly positive invoice amount rules and has no dedicated `CREDIT_NOTE` document workflow, Java verification **did not verify this document as valid** (`VALIDATION_FAILED`, `readyForApproval=false`, `REQUIRES_ATTENTION`). Instead, it flagged `5` blocking `ERROR` issues requiring human review (`4` `NEGATIVE_OR_ZERO_AMOUNT` issues across `grandTotal` with hint `"possible credit note or extraction error"`, `subtotal`, `taxAmount`, and `lineItems[1].lineTotal`, plus `1` `ARITHMETIC_MISMATCH` because `2 * 35.00 = 70.00 != -70.00`), preventing automatic approval into the standard positive invoice flow.

---

## 4. Database Persistence & Audit History Results (MySQL 8.0.41 `invoicedb`)

Direct MySQL inspection after UI execution confirmed:
- **`invoices`:** All 5 uploaded records (`#48`–`#52`) persisted cleanly with accurate `BigDecimal` totals, dates, SHA-256 digests, verification statuses, and review statuses; `active_file_sha256='79deadf1de732457ea3656bdd0ed561694eab70d81730a2c89c96d40c39dcf39'` count remained **`1`** after Step 7's duplicate upload attempt.
- **`invoice_items`:** Exact line counts persisted (`3` for `#48`, `2` for `#49`, `2` for `#50`, `3` for `#51`, `1` for `#52`), including UTF-8 `■` character (`HEX = 413420436F706965722050617065722028E296A029`).
- **`verification_issues`:** `0` on `#48`, `2` blocking on `#49`, `0` on `#50`, `1` blocking `POTENTIAL_DUPLICATE` on `#51`, `5` blocking on `#52`.
- **`audit_logs`:** Every invoice (`#48`–`#52`) recorded `3` chronological append-only events (`UPLOADED`, `EXTRACTED`, `VERIFIED`).
- **Pre-existing data:** Untouched (`#4` remains active; `#46` and `#47` preserved cleanly in archived state).

---

## 5. Browser Screenshots Evidence

Full-page Chrome screenshots captured during execution are archived under [docs/screenshots/](screenshots/):
- [01_dashboard.png](screenshots/01_dashboard.png) — Live Dashboard metrics on `http://localhost:5173`.
- [02_file01_valid_verified.png](screenshots/02_file01_valid_verified.png) — `#48` (`01_valid_invoice.pdf`) extracted & verified (`Ready for Approval`).
- [03_file02_mismatch_blocked.png](screenshots/03_file02_mismatch_blocked.png) — `#49` (`02_financial_mismatch.pdf`) with `499 != 444` discrepancy and HTTP `409 APPROVAL_BLOCKED` rejection banner.
- [04_file03_missing_metadata.png](screenshots/04_file03_missing_metadata.png) — `#50` (`03_missing_metadata.pdf`) verified `VALID` with `0` false errors.
- [05_file04_potential_duplicate.png](screenshots/05_file04_potential_duplicate.png) — `#51` (`04_potential_duplicate_invoice.pdf`) flagged `POTENTIAL_DUPLICATE` against `#48`.
- [06_file05_credit_note.png](screenshots/06_file05_credit_note.png) — `#52` (`05_credit_note.pdf`) preserving `-70.00 / -14.00 / -84.00` and flagged `VALIDATION_FAILED` for human review.
- [07_step7_exact_duplicate_409.png](screenshots/07_step7_exact_duplicate_409.png) — Upload page rejecting re-uploaded `01_valid_invoice.pdf` (`409 DUPLICATE_DOCUMENT_CONTENT`).

---

## 6. Bugs, Fixes, Regression Suites & Limitations

- **Bugs Discovered / Fixed in This Pass:** **None.** All 7 automated UI workflows, live Gemini extractions, Java verification checks (valid pass, mismatch block, duplicate flag, and credit-note safety gate), duplicate protections, and MySQL persistence checks behaved as designed on the hardened Phase 11 codebase (`0` code defects discovered, `0` source modifications needed).
- **Previously Established Test Baseline (Not Re-Executed During the Five-Invoice Run):** Prior verification of the running application build established **`84/84` passing** backend Maven + MySQL 8 integration tests (`mvn clean package`) and **`18/18` passing** frontend Vitest unit/component tests (`npm test` + `vite build`). Those suites were **not** re-run during this five-invoice browser pass because no application source code was changed.
- **Failed / Blocked Tests:** `0` failed, `0` blocked across the five-invoice execution.
- **Known Limitations Observed:**
  1. **Credit Note Handling:** `05_credit_note.pdf` has no dedicated `documentType` (`CREDIT_NOTE` vs `TAX_INVOICE`) classification or negative-value reconciliation mode; the system safely preserves negative numbers and routes credit notes to human review (`VALIDATION_FAILED` / `REQUIRES_ATTENTION`) rather than misprocessing them as positive invoices.
  2. **Optional Metadata Storage:** Optional fields such as supplier VAT/tax registration number and purchase order reference are intentionally not extracted or stored in the current relational schema.
