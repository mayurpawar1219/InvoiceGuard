# Automated End-to-End Test Report — InvoiceGuard

## 1. Environment Details

| Component | Version / Detail |
| :--- | :--- |
| Operating System | Windows |
| Java JDK | Java `21.0.1` (`C:\Program Files\Java\jdk-21`) |
| Maven | Apache Maven `3.9.16` |
| Node.js / npm | Node `v20.20.2`, npm `10.8.2` |
| Database | MySQL `8.0.41` (`invoicedb` for live E2E; `invoiceguard_test` for JUnit MySQL integration tests) |
| Backend Runtime | Spring Boot `4.1.3`, Spring AI `2.0.3`, Flyway, Hibernate `7.4.15.Final` |
| Live AI Provider | Gemini API (`gemini-3.5-flash-lite`, key loaded securely from `.env`; zero keys printed or logged) |
| Frontend Runtime | React `19.3.1`, Vite `8.4.2`, Tailwind CSS `4.3.5`, Axios `1.22.0` |
| Browser Automation | Real headless Google Chrome (`C:\Program Files\Google\Chrome\Application\chrome.exe`) driven via isolated `playwright-core` runner in scratch |

---

## 2. Backend & Frontend Startup Results

| Check | Expected Result | Actual Result | Status |
| :--- | :--- | :--- | :---: |
| Backend Startup (`port 8080`) | Packaged Spring Boot JAR boots against MySQL `invoicedb` with Flyway validation and responds on `/api/invoices/stats` (`200`) | Tomcat initialized on port `8080`; `/api/invoices/stats` returned HTTP `200` cleanly | **PASS** |
| Frontend Startup (`port 5173`) | Vite dev server starts cleanly on `http://localhost:5173` and proxies `/api` to `localhost:8080` | `VITE v8.4.2` ready on `http://localhost:5173/`, HTTP `200` confirmed | **PASS** |
| Pre-Existing Data Preservation | Existing database row (`active_invoices=1`) preserved; E2E records archived after verification | Initial `active_invoices=1`; after archiving E2E IDs `39–45`, `remaining_active_invoices=1` | **PASS** |

---

## 3. Browser Automation Results (`http://localhost:5173`, Real Google Chrome)

*Note on browser tool selection:* Initial connection via `chrome_devtools` MCP was `BLOCKED` because Chrome was not launched with `--remote-debugging-port` (`DevToolsActivePort ENOENT`). Automated real-browser UI execution ran instead via installed `Google Chrome` controlled by an isolated `playwright-core` script in the session scratch directory (zero changes to `frontend/package.json`).

After fixing the confirmed `/favicon.ico` 404 console error and the Gemini JSON-mode extraction bug, the final Chrome browser pass recorded **`18/18` PASS**, **`0` console errors**, **`0` page errors**, and **`0` unexpected `/api` HTTP errors**:

| Test Name | Expected Result | Actual Result | Status |
| :--- | :--- | :--- | :---: |
| Phase 2A: Dashboard loads with live stats | All 5 stat cards rendered with live counts and zero console/API errors | All 5 cards (`Total Active Invoices`, `Pending Review`, `Requires Attention`, `Approved`, `Rejected`) rendered cleanly | **PASS** |
| Phase 2B.1: Reject unsupported file (`.txt`) | UI rejects non-PDF/JPG/PNG extension with validation alert | Alert displayed: `Unsupported file extension. Only PDF, JPG, JPEG, and PNG files are permitted.` | **PASS** |
| Phase 2B.2: Reject empty file (`0 bytes`) | UI rejects empty file before submission | Alert displayed: `Selected file is empty (0 bytes).` | **PASS** |
| Phase 2B.3: Reject oversized file (`>10 MB`) | UI rejects `11 MB` PDF above `10 MB` limit | Alert displayed: `File exceeds the 10 MB maximum upload limit.` | **PASS** |
| Phase 2B.4: Upload valid PNG image | Returns HTTP `201` and displays uploaded confirmation | Created invoice (`ID=39`) via UI form | **PASS** |
| Phase 2B.5: Upload valid JPG image | Returns HTTP `201` and displays uploaded confirmation | Created invoice (`ID=40`) via UI form | **PASS** |
| Phase 2B.6 / WF1: Upload valid supplier PDF | Returns HTTP `201` and creates invoice record | Created invoice (`ID=41`, `valid_supplier_invoice_20261213153236.pdf`) | **PASS** |
| Phase 2B.7 / WF3: Upload identical PDF twice | Second identical upload fails `409` and UI renders duplicate alert | Alert displayed: `An active invoice with identical document content (SHA-256) already exists.` | **PASS** |
| Phase 2B.8 / WF5: Corrupted PDF extraction error | Corrupted PDF rejects extraction cleanly without crashing UI | Created `ID=43`; `Extract with AI` displayed `Uploaded PDF document is corrupted or unreadable.` | **PASS** |
| Phase 2C / WF1: Live Gemini PDF extraction accuracy | Extracted vendor, number, dates, GBP, subtotal `1500`, tax `300`, grand total `1800`, 2 line items | Exact match on `ID=41`: `Greenfield Roadworks Ltd`, `INV-GF-20261213153236`, `2026-12-01` to `2026-12-31`, `GBP`, `1500`, `300`, `1800`, `Line Items (2)` | **PASS** |
| Phase 2D / WF1: Java verification & readiness | Verification passes financial and duplicate checks -> `Ready for Approval` | `Approval Readiness: Ready for Approval` banner rendered | **PASS** |
| Phase 2E+2F / WF1: Field correction & browser reload | Saved vendor edit persists across full `page.reload()` | Vendor remained `Greenfield Roadworks Ltd.` after full page reload | **PASS** |
| Phase 2E / WF1: Approve valid invoice & audit trail | Review transitions to `Approved`, `Approve Invoice` disables, audit log updated | `Approve Invoice` disabled (`true`); 7 append-only audit events including `FIELD_UPDATED` and `APPROVED` | **PASS** |
| Phase 2D+2E / WF2+WF6: Mismatched invoice blocked & fail-closed UI | Incorrect totals flagged `Not Ready`; no supervisor role selector; approve returns `409` | `Not Ready` shown; `#approver-role` absent (`hasOverrideDropdown=false`); fail-closed notice rendered; `409` blocking alert returned | **PASS** |
| Phase 2E / WF2: Correct mismatched invoice -> reverify -> approve | Fixing Line 1 total (`1000`), subtotal (`1000`), grand total (`1180`) passes Java verification and approves | Status transitioned to `Ready for Approval`, then approved cleanly (`ID=44`) | **PASS** |
| Phase 2E / WF4: Reject invoice with reason | Rejecting `Oakridge Stationery Co` (`ID=45`) updates status and logs reason | `REJECTED` event logged with `"Unapproved stationery supplier order"` | **PASS** |
| Phase 2E: PNG preview, issue resolution & archive | `<img>` blob preview renders, issue resolves with reason, archive locks record | `imgSrc` `blob:` rendered (`true`), issue #1 resolved with reason, archived banner rendered (`ID=39`) | **PASS** |
| Phase 2F: Listing search, filter, sort & navigation | Search `"Greenfield"`, filter `APPROVED`, sort `grandTotal:DESC` returns approved records | Approved row `Greenfield Roadworks Ltd.` rendered accurately | **PASS** |

---

## 4. Screenshot Evidence

Full-page Chrome screenshots from the general E2E suite were stored in the session scratch artifacts (for repository screenshot evidence, see [FIVE_INVOICE_AUTOMATED_TEST_REPORT.md](FIVE_INVOICE_AUTOMATED_TEST_REPORT.md) and [docs/screenshots/](screenshots/)):

- Dashboard live stats: `01_dashboard.png`
- Upload validation alerts: `02_upload_validation_errors.png`
- Extracted valid supplier PDF + embedded document preview: `03_valid_invoice_extracted_detail.png`
- Duplicate SHA-256 `409` rejection alert: `04_duplicate_409_error.png`
- Incorrect invoice financial verification failure & blocking issues: `05_incorrect_invoice_blocked.png`
- Corrected & approved invoice state: `06_incorrect_invoice_corrected_approved.png`
- Rejected invoice & audit trail: `07_rejected_invoice_audit.png`
- Scanned PNG `<img>` preview, resolved issue & archived banner: `08_png_preview_and_archive.png`
- Filtered & sorted invoice listing table: `09_invoice_listing_filtered.png`

---

## 5. Backend API & Security Verification Results

Executed directly against live `http://localhost:8080/api/invoices` backed by MySQL `invoicedb` and real Gemini API:

| Test Name | Expected Result | Actual Result | Status |
| :--- | :--- | :--- | :---: |
| API-01: Paginated listing (`page=0&size=5&sortBy=grandTotal&direction=DESC`) | HTTP `200`, paged metadata and active rows | `status=200`, `count=5`, `total=6` | **PASS** |
| API-02: Invalid `sortBy` field | HTTP `400 INVALID_REQUEST` | `status=400`, `errorCode=INVALID_REQUEST` | **PASS** |
| API-03: Overlong search `query` (`121` chars) | HTTP `400 INVALID_REQUEST` | `status=400` | **PASS** |
| API-04: Invoice detail DTO isolation | HTTP `200`, `storedFilePath` never exposed | `status=200`, `review=APPROVED`, `noPathLeak=True` | **PASS** |
| API-05: Missing invoice lookup (`/999999`) | HTTP `404 RESOURCE_NOT_FOUND` | `status=404` | **PASS** |
| API-06: Items, audit logs & readiness on approved invoice | HTTP `200`, `readyForApproval=false` on already-approved record | `items=2`, `audits=7`, `ready=False` | **PASS** |
| API-07: Document download security headers (`/file`) | `200` with `nosniff`, `CSP sandbox`, `no-store`, `SAMEORIGIN` | `CSP=default-src 'none'; sandbox`, `CACHE=no-store, no-cache, must-revalidate, private` | **PASS** |
| API-08: Approved invoice immutability (`extract`, `verify`, `corrections`, `approve`, `reject`) | HTTP `409 INVOICE_ALREADY_APPROVED` across all 5 endpoints | All 5 endpoints returned `409 INVOICE_ALREADY_APPROVED` | **PASS** |
| API-09: Archived invoice mutation guards | HTTP `409` on extract and double-archive | `extract=409`, `archive2=409` | **PASS** |
| API-10: Live Gemini multimodal JPG extraction (`ID=33`) | Extracts vendor & totals from scanned JPEG bitmap | `status=200`, `vendor=Pixel Survey Ltd`, `mode=MULTIMODAL_DOCUMENT`, `INV=SCAN-20261213153236`, `GBP 480.00` | **PASS** |
| API-11 / WF6: Client-supplied `FINANCE_SUPERVISOR` override | Fails closed with HTTP `403 OVERRIDE_NOT_AUTHORIZED` | `status=403`, `errorCode=OVERRIDE_NOT_AUTHORIZED` | **PASS** |
| API-12 / WF5: Failed extraction file preservation | Original PDF downloadable (`200`) after `EXTRACTION_FAILED` | `status=200` on `/36/file` | **PASS** |

---

## 6. MySQL 8 Database Persistence Results

Direct SQL queries against `invoicedb` confirmed exact persistence across tables:

- **`invoices` table (IDs `39, 40, 41, 43, 44, 45`):**
  - `39` (`PNG`): `MISSING_INFORMATION` / `REQUIRES_ATTENTION` / `archived=1`
  - `41` (`Greenfield Roadworks Ltd.`): `VALID` / `APPROVED` / `archived=0` (subsequently archived during test teardown)
  - `43` (`corrupted_invoice.pdf`): `EXTRACTION_FAILED` / `REQUIRES_ATTENTION`
  - `44` (`Civic Lighting Systems Ltd`): `VALID` / `APPROVED` (after fixing line 1 `1000.00` + grand total `1180.00`)
  - `45` (`Oakridge Stationery Co`): `EXTRACTED` / `REJECTED`
  - Also verified `ID=33` (`JPG` extraction in API pass): `Pixel Survey Ltd`, `SCAN-20261213153236`, `GBP`, `400.00` / `80.00` / `480.00`.
- **`invoice_items` table (`IDs 33, 34, 37`):** Confirmed exact `BigDecimal` precision (`4` decimal scale for `quantity` / `unit_price`, `2` decimal scale for `line_total`) and line ordering.
- **`audit_logs` table:** Confirmed chronological append-only events (`UPLOADED`, `EXTRACTED`, `VERIFIED`, `FIELD_UPDATED`, `ISSUE_RESOLVED`, `APPROVED`, `REJECTED`, `ARCHIVED`, `EXTRACTION_FAILED`).

---

## 7. Complete Business Workflow Results (Workflows 1–6)

| Workflow | Scope Tested | Outcome |
| :--- | :--- | :---: |
| **WF1 — Successful Invoice** | Upload PDF -> Live Gemini extract (`PDF_TEXT`) -> Java verify -> Minor correction + reload -> Approve -> 7 audit entries | **PASS** |
| **WF2 — Incorrect Invoice** | Upload PDF with mismatch (`4*250 != 900`, `900+180 != 1150`) -> Detected `VALIDATION_FAILED` -> Approve blocked (`409`) -> Corrected values -> Verified `VALID` -> Approved | **PASS** |
| **WF3 — Duplicate Invoice** | Uploaded identical PDF twice in UI -> Second rejected with `409` SHA-256 duplicate banner | **PASS** |
| **WF4 — Human Rejection** | Uploaded PDF -> Extracted -> Rejected with reason -> `REJECTED` status + audit trail persisted | **PASS** |
| **WF5 — Failed Extraction Preservation** | Corrupted PDF (`ID=43`) cleanly set `EXTRACTION_FAILED` / `REQUIRES_ATTENTION` while retaining uploaded file (`200`); failed re-extraction snapshot preservation also verified in `InvoiceEndToEndMySqlIntegrationTest` against MySQL 8 | **PASS** |
| **WF6 — Approval Security** | Blocked approval on unresolved issues (`409`); rejected client-supplied `FINANCE_SUPERVISOR` override with `403 OVERRIDE_NOT_AUTHORIZED`; confirmed UI hides override selector | **PASS** |

---

## 8. Bugs Discovered & Fixed During E2E Testing

1. **Bug 1 (High — Gemini Intermittently Returning Conversational Prose / Malformed JSON on Mismatched Invoices):**
   - **Symptom Observed:** During live browser E2E execution of Workflow 2 (`incorrect_invoice`), Gemini `gemini-3.5-flash-lite` intermittently returned `HTTP 502 AI_INVALID_RESPONSE: Gemini returned malformed JSON.` when an invoice contained arithmetic anomalies, because `application.yml` did not enforce Gemini JSON mode (`response-mime-type: application/json`) and `ExtractionResponseParser.stripMarkdownFences()` only stripped fences starting at character `0`.
   - **Root Cause & Affected Files:** [application.yml](../backend/src/main/resources/application.yml) omitted `spring.ai.google.genai.chat.options.response-mime-type`; [ExtractionResponseParser.java](../backend/src/main/java/com/invoiceguard/service/extraction/ExtractionResponseParser.java) failed on JSON wrapped inside explanatory prose.
   - **Fix Applied:** Configured `response-mime-type: application/json` under `spring.ai.google.genai.chat.options` in `application.yml`, and replaced `stripMarkdownFences()` with `extractJsonPayload()` in `ExtractionResponseParser` to cleanly extract the balanced top-level `{...}` object while preserving `[1,2,3]` non-object and invalid-JSON rejection rules.
   - **Regression Test:** Added `extractsJsonObjectWrappedInExplanatoryProse()` in [ExtractionResponseParserTest.java](../backend/src/test/java/com/invoiceguard/service/extraction/ExtractionResponseParserTest.java) and re-ran Workflow 2 live against Gemini cleanly.

2. **Bug 2 (Low — Missing Favicon Causing Browser Console `404` on Page Load):**
   - **Symptom Observed:** Chrome DevTools reported `Failed to load resource: the server responded with a status of 404 (Not Found)` on page load due to browser automatic `/favicon.ico` lookup.
   - **Affected File & Fix:** Added an inline SVG monogram data-URI `<link rel="icon">` to [index.html](../frontend/index.html).
   - **Verification:** Re-ran full Chrome browser E2E suite; `consoleErrors` dropped to `[]` (`0` errors).

*(Note: Two E2E script selector mismatches — uppercase dashboard stat label matching and `#field-grand-total` / approve-panel toggle check inside the scratch Playwright runner — were also fixed in the test script rather than application code.)*

---

## 9. Regression Suites After Fixes

| Suite | Command | Exact Result |
| :--- | :--- | :--- |
| Backend Maven & MySQL 8 Integration Suite | `mvn -f backend/pom.xml clean package` | **`84` tests run, `0` failures, `0` errors, `0` skipped** (`36.641 s`, `BUILD SUCCESS`) |
| Frontend Vitest Suite | `cd frontend && npm test` | **`18` tests passed across `2` test files (`0` failed, `4.40 s`)** |
| Frontend Production Build | `cd frontend && npm run build` | **`83` modules built cleanly (`246 ms`)** |
| Final Chrome Browser E2E Suite | `node e2e_browser.mjs` | **`18/18` PASS, `0` failed, `0` console errors, `0` page errors** |

---

## 10. Failed, Blocked Tests & Remaining Known Limitations

1. **Blocked Tool Check:** `chrome_devtools` MCP subagent was **`BLOCKED`** (`DevToolsActivePort ENOENT` — Chrome was not running with remote debugging enabled). Resolved cleanly without skipping browser testing by executing headless Google Chrome directly via `playwright-core`.
2. **Chrome Internal PDF Plugin Aborted Resource Logs:** During rapid navigation away from embedded `<iframe src="blob:...">` PDF previews, Chrome logs `net::ERR_ABORTED` on internal `chrome://resources/...` PDF viewer assets (observed in Playwright `requestfailed`, not an application API failure).
3. **Production Authentication & Rate Limiting:** Endpoints remain unauthenticated for local demo scope (privileged supervisor overrides remain fail-closed `403`, and client-supplied actors are prefixed `UNAUTHENTICATED_CLIENT:`); server-side OIDC/RBAC, malware scanning, and HTTP rate limiting remain prerequisites prior to production deployment.
