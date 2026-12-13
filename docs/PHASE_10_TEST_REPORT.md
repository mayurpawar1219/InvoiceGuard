# Phase 10 — Testing & Edge-Case Validation Report

## 1. Test Environment

| Component | Version / Configuration |
| :--- | :--- |
| Operating System | Windows |
| Java Runtime / JDK | Java `21.0.1` (`C:\Program Files\Java\jdk-21`) |
| Spring Boot / Spring AI | Spring Boot `4.1.3`, Spring AI `2.0.3` |
| Live AI Model (E2E Smoke Test) | `gemini-3.5-flash-lite` (API key loaded from `.env` outside source code; zero key leakage verified) |
| Database | MySQL `8.0.41` (`invoicedb` for live E2E; `invoiceguard_test` for MySQL integration tests; H2 for standalone unit/Spring test profile) |
| Schema Migration & ORM | Flyway + Hibernate `7.4.15.Final` with `ddl-auto: validate` |
| Frontend Toolchain | React 19, Vite `8.4.2`, Tailwind CSS 4, Axios, Vitest `4.1.12` (jsdom) |

---

## 2. Executive Test Summary

### Baseline vs. Post-Expansion Results

| Suite | Baseline Run | Post-Phase 10 Expansion Run |
| :--- | :--- | :--- |
| Backend Maven Suite (`mvn clean package`) | `79` run, `0` failed, `0` errors, `0` skipped (`45.286 s`) | **`82` run, `0` failed, `0` errors, `0` skipped** (`40.948 s`) |
| Backend MySQL 8 Integration Classes | `16` tests across 3 classes (`0` failed, `0` skipped) | **`16` tests across 3 classes (`0` failed, `0` skipped)** |
| Frontend Vitest Suite (`npm test`) | `17` run, `0` failed across 2 files | **`18` run, `0` failed across 2 files** (`4.59 s`) |
| Frontend Production Build (`npm run build`) | `vite build` succeeded (`326 ms`) | **`vite build` succeeded (`243 ms`, 83 modules)** |
| Live Full-Stack E2E Smoke (Vite proxy + JAR + MySQL `invoicedb` + live Gemini) | — | **Passed** (Valid WF1, Duplicate 409 + Archive Re-Upload 201, Flawed WF2 Blocked 409 -> Corrected -> Approved) |

---

## 3. Backend Test Breakdown (82 Tests, 0 Failures, 0 Skipped)

| Test Class | Count | Scope / Type |
| :--- | :---: | :--- |
| `GeminiConfigurationStartupTest` | 2 | Spring Boot context startup with and without `GEMINI_API_KEY` |
| `EntityDomainRulesTest` | 5 | Domain invariants on `Invoice`, `InvoiceItem`, `VerificationIssue`, append-only `AuditLogRepository` |
| `GlobalExceptionHandlerTest` | 3 | `413` upload limit mapping, masked internal paths/errors, AI failure HTTP mappings |
| `InvoiceGuardApplicationTests` | 1 | Application context load check (`contextLoads`) |
| `MySqlSchemaIntegrationTest` | 5 | MySQL 8.0.41 Flyway schema validation, UTC `DATETIME(6)`, active SHA-256 generated column uniqueness, concurrent SHA-256 `CyclicBarrier` upload, `utf8mb4_0900_bin` non-unique duplicate indexing, FK constraints |
| `InvoiceEndToEndMySqlIntegrationTest` | 8 | MockMvc + MySQL 8.0.41 workflows covering upload/download/archive, corrupted PDF rejection, duplicate & resolved duplicate lifecycle, re-extraction issue superseding, Gemini failure preservation, `APPROVED` protection, failed re-extraction/saturation snapshot preservation, concurrent extraction optimistic locking |
| `InvoiceReviewMySqlIntegrationTest` | 3 | MockMvc + MySQL 8.0.41 review workflow, post-approval `PUT /corrections` block (`409`), override, rejection validation, concurrent `CyclicBarrier(2)` approvals and corrections (`@Version` locking) |
| `InvoiceNormalizationServiceTest` | 3 | Conservative punctuation preservation, revision suffixes, NFKC column length checks |
| `PotentialDuplicateDetectionServiceTest` | 1 | Same vendor+number match, same vendor+different number, different vendor+same number, self-exclusion |
| `ExtractionResponseParserTest` | 5 | Markdown JSON fences, malformed/non-object `[1, 2, 3]` JSON rejection, missing/invalid dates/amounts/low confidence, oversized fields, explicit lump-sum vs missing quantity/price |
| `PdfTextExtractionServiceTest` | 3 | Selectable text PDF extraction, scanned image-only PDF multimodal fallback, corrupted PDF rejection |
| `SpringAiGeminiExtractionClientTest` | 5 | Missing client guard, worker thread interruption & executor shutdown, queue/concurrency saturation `503`, `429`/`401`/`403`/`404`/`500`/`503 UNAVAILABLE` classification, timeout & bounded retry configuration |
| `FileValidationServiceTest` | 9 | Valid PDF/JPEG/PNG magic bytes, empty/oversized `>10MB`/unsupported ext/bad signature/extension mismatch, invalid MIME (`text/html`), PE `MZ` executable spoofed as `.pdf`, control-character stripping while keeping safe special chars (`&@#`) |
| `InvoiceUploadServiceTest` | 5 | MySQL error `1062` active SHA-256 cleanup, SQLState `23000` non-duplicate distinction, storage cleanup on persistence failure |
| `LocalDocumentStorageServiceTest` | 2 | SHA-256 calculation, safe storage/load/delete, path traversal blocking |
| `InvoiceReviewServiceTest` | 6 | Approval transaction + audit log, blocking issue/duplicate rejection, override role+justification, rejection transitions, issue resolution, field correction recalculation |
| `FinancialVerificationServiceTest` | 12 | `BigDecimal` line arithmetic, explicit `0.00` vs missing tax, negative values, zero quantity, missing currency, `HALF_UP` rounding, cumulative rounding drift, 3-decimal currency blocking, lump-sum `NOT_VERIFIABLE` non-blocking warnings, zero line items, missing due date |
| `InvoiceVerificationServiceTest` | 4 | Approved re-verification `409`, already-approved readiness `false`, stale duplicate detection, uncertain line-item blocking |

---

## 4. Detailed Edge-Case Verification Matrix

### A. File Upload Validation
- **Valid PDF, JPG, PNG uploads:** Verified in `FileValidationServiceTest` (`acceptsValidPdfWithPdfMagicBytes`, `acceptsValidJpegAndPngImages`) and live E2E (`POST /api/invoices` -> `201`).
- **Unsupported extension / invalid MIME / bad magic bytes / executable disguised as PDF:** Verified in `FileValidationServiceTest` (`rejectsUnsupportedExtension`, `rejectsInvalidMagicSignatureEvenWithPdfExtension`, `rejectsExtensionAndSignatureMismatch`, `rejectsInvalidMimeTypeAndExecutableDisguisedAsPdfAndPreservesSafeSpecialChars`).
- **Empty & >10 MB files & corrupted PDFs:** Verified in `FileValidationServiceTest` (`rejectsEmptyFile`, `rejectsOversizedFile`), `GlobalExceptionHandlerTest.mapsMaxUploadSizeTo413WithoutInternalLeakage`, `PdfTextExtractionServiceTest.rejectsCorruptedPdfWithoutSendingToGemini`, and `InvoiceEndToEndMySqlIntegrationTest.uploadValidationRejectsBadSignatureEmptyAndCorruptedPdfOnExtract`.
- **Special characters & duplicate upload twice:** Control characters stripped while safe characters preserved (`stripsControlCharactersFromOriginalFilename`); active SHA-256 duplicate returns HTTP `409` (`MySqlSchemaIntegrationTest`, live E2E `DUPLICATE_ACTIVE_STATUS=409`).

### B. Gemini Extraction & Failure Preservation
- **Live & mocked extraction:** Mocked Gemini DTOs verified across missing vendor/invoice number/dates/currency/subtotal/tax/line items (`ExtractionResponseParserTest`), plus live Gemini `gemini-3.5-flash-lite` extraction on two distinct invoices during E2E smoke testing (`WF1_EXTRACT_STATUS=EXTRACTED`, `WF1_ITEMS_COUNT=2`).
- **Malformed JSON & non-object structure (`[1,2,3]`):** Verified (`rejectsMalformedJsonAndNonObjectJsonStructures`).
- **Timeouts, rate limits (`429`), auth errors (`401`/`403`), unavailable (`503`), snapshot preservation on re-extraction failure:** Verified in `SpringAiGeminiExtractionClientTest` and `InvoiceEndToEndMySqlIntegrationTest` (`geminiFailuresPreserveInvoiceAndRecordExtractionFailed`, `failedReExtractionAndCapacitySaturationPreserveLastValidSnapshotAndExposeStaleDuplicateAndLumpSum`).

### C. Financial Verification (`BigDecimal`)
- **All arithmetic paths:** Verified in `FinancialVerificationServiceTest` (12 tests): line-item arithmetic mismatches, incorrect subtotals (`detectsIncorrectSubtotalNegativeValuesZeroQuantityMissingCurrencyAndHalfUpRounding`), explicit `0.00` vs missing tax, incorrect grand total, negative totals, zero quantity, `HALF_UP` rounding vs cumulative multi-line rounding drift, 3-decimal currency flag, missing currency, lump-sum `NOT_VERIFIABLE` warning without false pass, zero line items.
- **No `float` / `double`:** Confirmed by test assertions using exact `BigDecimal` scales (`2` decimals totals, `4` decimals quantity/unit price).

### D. Duplicate Detection & Concurrency
- **Exact SHA-256 active duplicate vs archive release:** Verified in `MySqlSchemaIntegrationTest.activeSha256UniqueConstraintBlocksDuplicatesAndReleasesOnArchive` and live E2E (`DUPLICATE_AFTER_ARCHIVE_STATUS=201`, `DUPLICATE_ACTIVE_STATUS=409`).
- **Concurrent duplicate SHA-256 upload (`CyclicBarrier`):** Verified against MySQL 8.0.41 (`concurrentIdenticalSha256InsertsAllowOnlyOneWinner`).
- **Normalized identity matching:** Same vendor + same invoice number (`INV-2026-01` vs `#inv-2026-01`), same vendor + different invoice number, and different vendor + same invoice number verified in `PotentialDuplicateDetectionServiceTest` and MySQL `utf8mb4_0900_bin` test (`normalizedVendorAndInvoiceNumberAllowPotentialDuplicatesWithBinaryCollation`).

### E & F. Human Review Workflow, Database Transactions & Optimistic Locking
- **Corrections, issue resolution, approval, rejection, override & post-approval immutability:** Verified in `InvoiceReviewServiceTest` (6 tests) and `InvoiceReviewMySqlIntegrationTest` (3 tests), including post-approval `PUT /corrections` rejection (`409`), post-approval re-extract/re-verify rejection (`409`), and audit trail completeness.
- **Concurrent `CyclicBarrier(2)` approvals and corrections:** Verified against MySQL 8.0.41 (`rejectsInvoiceRequiresReasonAndConcurrentApprovalAllowsOnlyOneWinner`, `fullReviewWorkflow...` / `approvalBlocks...`), allowing strictly one writer to win while the stale `@Version` caller receives HTTP `409`.

---

## 5. Frontend Test Results (18 Tests Passed, 0 Failed)

Executed via `vitest run` in `frontend/`:
- `src/services/api.test.js` (`11` tests): client validation (`.pdf`/`.jpg`/`.png`, 10 MB size guard, empty file rejection) and Axios error normalization for HTTP `400`, `403`, `404`, `409`, `413`, `429`, `503`, `504`, plus network disconnection (`NETWORK_ERROR`).
- `src/App.test.jsx` (`7` tests):
  1. Dashboard loading state, live stats, and attention queue rendering.
  2. Dashboard error fallback and empty attention queue state.
  3. File upload validation, upload progress callback, error alerts, extraction, and verification triggers.
  4. Duplicate `409` upload error banner and disabled edit/action controls on already-`APPROVED` invoices.
  5. Invoice listing search, status filter controls, pagination metadata, and empty-list messaging.
  6. Invoice detail review flow (header field corrections, issue resolution with notes, confirmation panels for approval with justification/role and rejection with mandatory reason).
  7. Expanded Phase 10 integration test covering `NETWORK_ERROR` retry recovery, `Sort By` (`grandTotal:DESC`), pagination (`Next`), PNG image blob `<img>` preview, `+ Add Line` item creation + `Save Corrections`, `Run Java Verification` (`Potential Duplicate Matches Detected:`), `Archive` -> `Confirm Archive`, and **zero `console.error` invocations**.
- **Production build:** `npm run build` (`vite build`) compiled 83 modules in `243 ms` (`dist/assets/index-B_9LAqP9.css` `23.90 kB`, `dist/assets/index-DLpHugyB.js` `336.07 kB`).

---

## 6. Live Full-Stack End-to-End Execution (Via Vite Proxy `http://localhost:5173/api`)

Executed cleanly against the compiled `invoiceguard-backend-0.1.0-SNAPSHOT.jar`, MySQL `invoicedb`, `.env` Gemini credentials (`gemini-3.5-flash-lite`), and Vite dev server (`localhost:5173` proxying `/api` to `localhost:8080`):

1. **Workflow 1 (Valid Supplier Invoice):**
   - Upload valid PDF -> `201 Created`.
   - Live Gemini extract -> `EXTRACTED` (`Northbridge Civil Maintenance Ltd`, `INV-P10-...`, `GBP`, Subtotal `1500.00`, Tax `300.00`, Total `1800.00`, `2` line items).
   - Java verify -> `VALID` (`REVIEW=PENDING_REVIEW`, `FAILED=0`).
   - Clerk header correction via `PUT /corrections` -> readiness checked (`readyForApproval=true`) -> approved (`APPROVED`, version `4`) -> `7` append-only audit events verified (`UPLOADED,EXTRACTED,VERIFIED,FIELD_UPDATED,VERIFIED,VERIFIED,APPROVED`) -> archived (`archived=true`).
2. **Workflow 1B (Archive Release & Active Duplicate Rejection):**
   - Re-uploading the archived file succeeded (`201`).
   - Uploading the same active file a second time was rejected (`409`). Test record archived afterward.
3. **Workflow 2 (Flawed Financial Invoice):**
   - Upload PDF containing arithmetic discrepancies (`4 * 250 != 900`, `900 + 180 != 1150`) -> live Gemini extract -> Java verify flagged `VALIDATION_FAILED` (`readyForApproval=false`).
   - Direct approval without override blocked (`409`).
   - Corrected line item (`1000.00`) and grand total (`1180.00`) via `PUT /corrections` -> readiness became `true` -> approved (`APPROVED`) -> archived cleanly.
4. **Log Secret Scan:** Checked backend stdout/stderr logs (`Select-String`): `GEMINI_KEY_IN_LOGS=False`, `DB_PW_IN_LOGS=False`.

---

## 7. Failed Tests & Fixes During Phase 10 Validation

During expansion of `src/App.test.jsx`, test #7 failed twice before correction due to test-authoring mismatches against production code:
1. `ApiError` constructor expected a single options object `{ status, errorCode, message }` rather than positional arguments; until corrected, `InvoiceListPage` fell back to `'Failed to load invoices.'`. Fixed test setup in `src/App.test.jsx`.
2. `fetchInvoiceDocumentBlob` returns `{ url, contentType }` (not `{ blob, contentType }`), and `InvoiceDetailPage` serializes edited line-item monetary inputs as numbers (`lineTotal: 10`) in `PUT /corrections`. Updated assertions in `src/App.test.jsx`, after which all `18/18` frontend tests passed.

---

## 8. Known Limitations & Unperformed Tests

1. **No Server-Side Authentication / Role Enforcement Yet:** Currently, `ApproveInvoiceRequest` and review actions accept client-supplied `approverRole` and `performedBy` strings without server-side authentication. This security limitation is explicitly flagged for remediation (fail-closed override policy) in **Phase 11**.
2. **Headless Browser Rendering Not Executed:** Frontend component and API interaction tests ran under Vitest + `jsdom` with mocked `invoiceApi` functions, while live end-to-end backend/Vite-proxy integration was verified via HTTP scripts. Real interactive browser rendering (Chromium/Playwright PDF `<iframe>` native plugin rendering and layout visual inspection) was not automated.
3. **Scanned Image Live Gemini Smoke Test:** Scanned PDF/image extraction paths were verified via `PdfTextExtractionServiceTest` and mocked Gemini responses; the live Gemini smoke test used generated digital PDFs rather than a multi-page scanned bitmap PDF.
4. **High-Volume Load / Rate-Limit Stress Testing:** Executor saturation (`503`) was verified via unit/integration tests with deterministic concurrency stubs rather than sustained production load testing.
