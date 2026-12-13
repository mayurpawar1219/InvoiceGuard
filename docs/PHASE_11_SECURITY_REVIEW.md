# Phase 11 — Code Optimization & Security Review

## 1. Executive Summary

A comprehensive security, dependency, and code-efficiency audit was completed across the `InvoiceGuard` backend (`Spring Boot 4.1.3` / `Java 21` / `MySQL 8.0.41`) and React frontend (`React 19` / `Vite 8.4.2`).

Key high-severity privilege-escalation risks (client-asserted supervisor override roles and unverified client audit actor claims) were remediated with a **fail-closed authorization policy**, defensive response headers and PDF page bounds were added to harden document handling, and measurable ORM query/validation efficiencies were applied without altering approved financial verification rules.

---

## 2. Security & Code Optimization Findings

| ID | Category | Severity | Finding | Status |
| :--- | :--- | :---: | :--- | :--- |
| **SEC-01** | Authentication & Authorization | **High** | `InvoiceReviewService.approveInvoice` trusted client-supplied `approverRole` (`FINANCE_SUPERVISOR`, `SUPERVISOR`, `SENIOR_APPROVER`, `ADMIN`) from unauthenticated JSON requests to bypass blocking verification issues (`OVERRIDE_APPROVED`), and `resolveActor` recorded client-supplied `performedBy` strings as unqualified actor names in `AuditLog`. Frontend `InvoiceDetailPage` also rendered a selectable supervisor role dropdown. | **Fixed (Fail Closed)** |
| **SEC-02** | File Download / XSS Hardening | **Medium** | `GET /api/invoices/{id}/file` set `Content-Disposition: attachment` and `X-Content-Type-Options: nosniff`, but omitted `Content-Security-Policy` sandboxing, `X-Frame-Options`, and `Cache-Control: no-store` headers for sensitive municipal invoice files. | **Fixed** |
| **SEC-03** | Resource Exhaustion (PDF / Payloads / Queries) | **Medium** | `PdfTextExtractionService.prepareInput` placed no upper bound on PDF page count during PDFBox parsing; `InvoiceCorrectionRequest.lineItems` had no `@Size` collection limit; `InvoiceService.listInvoices` allowed unbounded search strings in JPQL `LIKE` clauses. | **Fixed** |
| **OPT-01** | Query Efficiency | **Low / Perf** | `InvoiceService.getInvoice` executed `invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(id).size()`, materializing all line-item entities in memory solely to read the count. | **Optimized** |
| **OPT-02** | Bean Validation Hygiene | **Low** | `InvoiceCorrectionRequest.lineItems` placed `@Valid` on the list field instead of the type argument (`List<@Valid ...>`), triggering Hibernate Validator deprecation warning `HV000271`. | **Fixed** |
| **SEC-04** | Authentication, Rate Limiting & Malware Scanning | **Open (Production Prerequisite)** | Endpoints currently run without Spring Security / OIDC authentication or per-IP/user rate limiting, and local storage writes uploaded PDFs/images without an antivirus/CDR scanner. | **Documented (Out of Scope for Local Prototype)** |

---

## 3. Detailed Fixes Implemented

### SEC-01 — Fail-Closed Supervisor Override & Honest Audit Attribution
- **Backend ([InvoiceReviewService.java](../backend/src/main/java/com/invoiceguard/service/review/InvoiceReviewService.java)):**
  - Removed client-side `AUTHORIZED_OVERRIDE_ROLES` trust from `approveInvoice`. Any request with `overrideBlockingIssues=true` now fails closed immediately with `UnauthorizedOverrideException` (`HTTP 403 OVERRIDE_NOT_AUTHORIZED`), regardless of client-supplied `approverRole` or `overrideJustification`, until real server-side authentication and RBAC are configured.
  - Updated `resolveActor(String suppliedActor)` to strip ISO control characters and explicitly tag client-supplied labels as `UNAUTHENTICATED_CLIENT:<label>` (capped at 120 characters per `AuditLog.performed_by`), or `UNAUTHENTICATED_CLIENT` when omitted, preventing spoofed identities from masquerading as verified staff or `SYSTEM` events.
- **Frontend ([InvoiceDetailPage.jsx](../frontend/src/pages/InvoiceDetailPage.jsx)):**
  - Removed the client-side supervisor role `<select>` and override checkbox from the approval confirmation panel.
  - Added an explicit fail-closed notice when blocking issues exist (`Privileged Supervisor Override is disabled until server-side authentication and supervisor RBAC are implemented`) and labeled the actor input as `Reviewer Label (Unverified Client Input)`.

### SEC-02 — Defensive File Download Headers
- **Backend ([InvoiceController.java](../backend/src/main/java/com/invoiceguard/controller/InvoiceController.java)):**
  - Added `Content-Security-Policy: default-src 'none'; sandbox`, `X-Frame-Options: SAMEORIGIN`, `Cache-Control: no-store, no-cache, must-revalidate, private`, and `Pragma: no-cache` alongside `Content-Disposition: attachment` and `X-Content-Type-Options: nosniff` on `GET /api/invoices/{id}/file`.

### SEC-03 — Resource Exhaustion Bounds (PDF Pages, Line Items, Search Query)
- **Backend ([PdfTextExtractionService.java](../backend/src/main/java/com/invoiceguard/service/extraction/PdfTextExtractionService.java)):**
  - Added `MAX_PDF_PAGES = 100`, rejecting PDFs exceeding 100 pages with `InvalidFileException("PDF_PAGE_LIMIT_EXCEEDED")` and scoping `PDFTextStripper` page bounds cleanly before AI invocation.
- **Backend ([InvoiceCorrectionRequest.java](../backend/src/main/java/com/invoiceguard/dto/request/InvoiceCorrectionRequest.java)):**
  - Added `@Size(max = 500)` on `lineItems` and updated validation to `List<@Valid LineItemCorrectionRequest> lineItems` (eliminating `HV000271`).
- **Backend ([InvoiceService.java](../backend/src/main/java/com/invoiceguard/service/invoice/InvoiceService.java)):**
  - Enforced `MAX_SEARCH_QUERY_LENGTH = 120` in `listInvoices`, returning HTTP `400` on oversized query strings.

### OPT-01 — Direct Count Query for Invoice Item Totals
- **Backend ([InvoiceItemRepository.java](../backend/src/main/java/com/invoiceguard/repository/InvoiceItemRepository.java), [InvoiceService.java](../backend/src/main/java/com/invoiceguard/service/invoice/InvoiceService.java)):**
  - Added `long countByInvoiceId(Long invoiceId);` and switched `InvoiceService.getInvoice` to `Math.toIntExact(invoiceItemRepository.countByInvoiceId(id))` (`SELECT COUNT(*)`) rather than fetching full entity rows.

---

## 4. Security Architecture Checklist Review

- **File Security:** Extension whitelist (`.pdf`, `.jpg`, `.jpeg`, `.png`), magic-byte signature verification, declared-MIME consistency check, single `10MB` `MAX_UPLOAD_SIZE` limit enforced cleanly (`413 FILE_TOO_LARGE`), UUID-based storage paths under `./storage/invoices` outside static webroot, path-traversal `normalize()` prefix guard in `LocalDocumentStorageService`, encrypted/corrupted/>100-page PDF rejection, and attachment/sandbox headers on retrieval.
- **API & Input Security:** Bean Validation on request DTOs, parameterized Spring Data JPA / JPQL queries (no dynamic string-concatenated SQL), centralized `GlobalExceptionHandler` masking stack traces and storage paths (`server.error.include-message: never`, `include-stacktrace: never`), restricted `CorsConfig` (`CORS_ALLOWED_ORIGINS` defaulting to `http://localhost:5173`).
- **Gemini API Security:** API key injected strictly via `${GEMINI_API_KEY:}` environment variable; startup guard cleanly disables chat auto-config when absent; regex log scrubber in `SpringAiGeminiExtractionClient.sanitizeMessage()` redacts API keys (`AIza...`, `AQ....`, `key=...`); dedicated bounded executor (`maxConcurrency=4`, `queueCapacity=16`) with thread interruption (`future.cancel(true)`) and bounded HTTP/retry timeout budget (`GeminiClientConfig`) protects against hung worker threads and capacity exhaustion (`503`).
- **Database Security & Audit Integrity:** `ddl-auto: validate` with Flyway schema governance, UTC `DATETIME(6)`, database-level `uq_invoices_active_sha256` active-duplicate constraint, `AuditLog` append-only repository interface (`@NoRepositoryBean`/explicit methods without delete/update mutations), and `.gitignore` blocking `.env*`, `storage/`, and `*.log` from version control.

---

## 5. Dependency Audit Results

- **Frontend (`npm audit --json` in `frontend/`):**
  - Inspected `195` packages (`30` prod, `166` dev).
  - Result: **`0` vulnerabilities** (`info: 0`, `low: 0`, `moderate: 0`, `high: 0`, `critical: 0`).
  - All versions pinned cleanly (`react: 19.3.1`, `vite: 8.4.2`, `axios: 1.22.0`, `tailwindcss: 4.3.5`, `vitest: 4.1.12`).
- **Backend (`mvn dependency:tree` in `backend/`):**
  - Core pinned versions verified: Spring Boot `4.1.3`, Spring AI `2.0.3`, Apache PDFBox `3.0.8`, Java `21`.
  - Limitation: No automated OWASP/NVD Maven CVE scanner plugin is configured in `pom.xml`, so Maven artifacts were checked by parent/BOM alignment rather than an NVD vulnerability feed scan.

---

## 6. Post-Fix Verification & Regression Results

All automated suites, production builds, and live runtime checks were re-executed **after the final Phase 11 edits**:

1. **Backend Full Suite & MySQL 8.0.41 Integration (`mvn clean package`):**
   - **`83` tests run, `0` failures, `0` errors, `0` skipped** (`45.157 s`, `BUILD SUCCESS`, Hibernate Validator `HV000271` warning eliminated).
   - Included all `16` MySQL 8 integration tests (`MySqlSchemaIntegrationTest`: 5, `InvoiceEndToEndMySqlIntegrationTest`: 8, `InvoiceReviewMySqlIntegrationTest`: 3).
   - Verified regression tests: client-supplied `FINANCE_SUPERVISOR` override rejected (`403 OVERRIDE_NOT_AUTHORIZED`) in `InvoiceReviewServiceTest` and `InvoiceReviewMySqlIntegrationTest`, `UNAUTHENTICATED_CLIENT:<label>` control-char sanitization in audit logs, `/api/invoices/{id}/file` defensive security headers, query length >120 rejection (`400`), and >100-page PDF rejection (`PDF_PAGE_LIMIT_EXCEEDED`).
2. **Frontend Test Suite & Production Build (`frontend/`):**
   - `npm test` (`vitest run`): **`18` tests run across `2` test files, `0` failed** (`5.97 s`), verifying fail-closed approval UI notice and removal of the client-side supervisor role selector.
   - `npm run build` (`vite build`): **`83` modules transformed cleanly in `242 ms`**.
3. **Live Runtime, Startup & Security Header Verification (`phase11_live_verify.ps1`):**
   - Spring Boot packaged JAR (`invoiceguard-backend-0.1.0-SNAPSHOT.jar`) + MySQL `invoicedb` + Vite proxy (`http://localhost:5173/api`) started cleanly.
   - Live HTTP probe confirmed:
     - `POST /api/invoices` -> `201`
     - `GET /api/invoices/{id}/file` -> `Content-Security-Policy: default-src 'none'; sandbox`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Cache-Control: no-store, no-cache, must-revalidate, private`
     - `POST /api/invoices/{id}/approve` with `overrideBlockingIssues=true, approverRole=FINANCE_SUPERVISOR` -> **`403`**
     - Valid clerk correction + clean approval -> `APPROVED` with `UNAUTHENTICATED_CLIENT:Security Checker` and `5` append-only audit entries (`UPLOADED,FIELD_UPDATED,VERIFIED,VERIFIED,APPROVED`)
   - Log and source secret scans: **`GEMINI_KEY=False`**, **`DB_PW=False`**, and **`0` hardcoded credentials** in `backend/src` or `frontend/src`.

---

## 7. Remaining Pre-Production Requirements (Not Implemented in Scope)

1. **Authentication & RBAC:** Integrate Spring Security with council SSO / OIDC / JWT authentication, populate `performedBy` exclusively from the authenticated `Principal`, and require a verified server-side supervisor authority before permitting any future `overrideBlockingIssues` action.
2. **API Rate Limiting:** Add gateway or Bucket4j throttling per client IP/session on `/api/invoices` (upload) and `/api/invoices/{id}/extract` (AI cost protection).
3. **Document Malware Scanning:** Integrate asynchronous ClamAV / ICAP or CDR sanitization on uploaded binaries prior to operator preview or extraction.
4. **TLS & Security Headers in Production:** Terminate HTTPS at a reverse proxy with HSTS enabled and restrict `CORS_ALLOWED_ORIGINS` strictly to the production UI domain.
