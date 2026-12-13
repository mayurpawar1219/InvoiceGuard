# InvoiceGuard

**AI-Powered Invoice Extraction & Verification System**

InvoiceGuard is a modular-monolith web application built for a city council accounts payable team to process supplier invoices (PDF, JPG, PNG) under a strict human-in-the-loop control model:

> **AI extracts information. Java independently verifies information. Humans resolve uncertainty. The system maintains an append-only audit trail.**

InvoiceGuard **never** automatically initiates payments and **never** treats AI confidence as proof of financial correctness.

---

## Implemented Capabilities

- **Secure Document Upload & Storage:** Validates extension (`.pdf`, `.jpg`, `.jpeg`, `.png`), MIME type, magic-byte file signatures, and configurable 10 MB limits; stores files outside the public webroot using UUID paths; computes SHA-256 digests and serves previews with strict `nosniff`, `CSP sandbox`, and `no-store` headers.
- **AI Extraction (Gemini + PDFBox):** Extracts selectable PDF text via Apache PDFBox `3.0.8` or sends scanned PDFs/images to Gemini (`gemini-3.5-flash-lite` via Spring AI `2.0.3` in structured JSON mode) inside a bounded-concurrency executor with configurable HTTP/retry timeouts. Missing or uncertain fields remain `NULL` and raise `VerificationIssue` items rather than fabricated defaults.
- **Independent Java Verification (`BigDecimal`):** Reconciles line-item arithmetic (`quantity × unitPrice`), subtotal vs. line-item sums, grand total vs. subtotal + tax, cumulative rounding drift, negative/zero amount guards, date consistency, and ISO-4217 currency precision rules. Explicitly flagged lump-sum items surface as non-blocking `NOT_VERIFIABLE` notices rather than false arithmetic passes.
- **Two-Layer Duplicate Detection:**
  - **Exact Binary Duplicate (`409`):** Enforced at the MySQL layer via a generated `active_file_sha256` unique index (`uq_invoices_active_sha256`), preventing race-condition duplicates while releasing the hash lock upon soft archival.
  - **Potential Business Duplicate (`POTENTIAL_DUPLICATE`):** Matches active invoices using conservatively normalized vendor names and invoice numbers (`utf8mb4_0900_bin`), flagging candidates for human review instead of silently rejecting legitimate revisions.
- **Human Review Workflow & Audit Trail:** Accounts clerks review side-by-side document previews, edit header fields and line items (automatically triggering Java re-verification), resolve issues with reasons, and approve or reject invoices inside `@Version` optimistically locked transactions. Every upload, extraction, verification, edit, issue resolution, decision, and archive action writes to an append-only `audit_logs` table.
- **Approved Invoice Protection & Fail-Closed Controls:** Approved and archived invoices reject subsequent modifications (`409`), and privileged blocking-issue overrides fail closed (`403 OVERRIDE_NOT_AUTHORIZED`) until server-side authentication and RBAC are integrated.

---

## Technology Stack

- **Backend:** Java 21 LTS, Spring Boot `4.1.3`, Spring Web MVC, Spring Data JPA / Hibernate, Bean Validation, Flyway, MySQL `8`, Apache PDFBox `3.0.8`, Spring AI `2.0.3` (`spring-ai-starter-model-google-genai`)
- **Frontend:** React `19.3.1`, Vite `8.4.2`, Tailwind CSS `4.3.5`, Axios `1.22.0`
- **Testing:** JUnit 5, Mockito, MockMvc + MySQL 8 integration tests, Vitest, Testing Library, Chrome browser automation

---

## Repository Structure

```text
InvoiceGuard/
├── backend/       # Spring Boot 4.1.3 (Java 21) REST API & verification engine
├── frontend/      # React 19 + Vite + Tailwind CSS v4 accounts clerk UI
├── docs/          # Requirements, architecture, security & test reports (with screenshots/)
├── .env.example   # Root environment template (placeholders only)
└── .gitignore
```

---

## Local Setup & Run

### 1. Prerequisites
- **Java 21** (`JAVA_HOME` set to JDK 21) and **Maven 3.9+**
- **MySQL 8** running on `localhost:3306`
- **Node.js 20+** and **npm**

### 2. Database & Environment Configuration
Create the application schema in MySQL:
```sql
CREATE DATABASE invoicedb;
```
*(To run MySQL integration tests in `backend/`, also create `CREATE DATABASE invoiceguard_test;` and export `MYSQL_TEST_USERNAME` / `MYSQL_TEST_PASSWORD`.)*

Copy `.env.example` to `.env` in the repository root and set your local values:
- `DB_HOST`, `DB_PORT`, `DB_NAME` (`invoicedb`), `DB_USERNAME`, `DB_PASSWORD`
- `GEMINI_API_KEY` — optional for starting the backend without AI extraction; required to execute live `POST /api/invoices/{id}/extract` calls (`GEMINI_MODEL` defaults to `gemini-3.5-flash-lite`)

Flyway applies database migrations automatically on startup with Hibernate `ddl-auto: validate`.

### 3. Run the Backend (Port `8080`)
Export the variables from `.env` into your shell environment, then run from `backend/`:
```bash
cd backend
mvn spring-boot:run
```
*(Or package with `mvn clean package` and run `java -jar target/invoiceguard-backend-0.1.0-SNAPSHOT.jar`.)*

### 4. Run the Frontend (Port `5173`)
```bash
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173`. The Vite development server proxies `/api` requests to `http://localhost:8080`.

---

## Verification & Test Evidence

- **Established Automated Test Baseline:**
  - **Backend (`mvn clean package`):** `84` tests passing (`0` failures, `0` errors, `0` skipped), including `16` MySQL 8 integration tests covering Flyway schema validation, UTC timestamps, concurrent `CyclicBarrier` duplicate/approval locking, extraction failure snapshot preservation, and fail-closed security guards.
  - **Frontend (`npm test` / `npm run build`):** `18` Vitest tests passing (`0` failed) and production Vite bundle build verified cleanly.
- **Automated Real-Browser End-to-End Testing (Chrome + Live Gemini + MySQL):**
  - Verified full UI upload, validation errors, live PDF/JPG Gemini extraction, arithmetic mismatch blocking, optional missing-metadata tolerance, potential duplicate flagging (`POTENTIAL_DUPLICATE`), credit-note negative-value safety gating, exact SHA-256 `409` duplicate rejection, audit trail persistence, and `0` browser console errors across the general E2E suite and the dedicated five-invoice evaluation suite.

---

## Documentation Index

- [Requirements Specification](docs/REQUIREMENTS.md)
- [Council Questions & Assumptions](docs/QUESTIONS_AND_ASSUMPTIONS.md)
- [System Architecture](docs/ARCHITECTURE.md)
- [Phase 10 Testing & Edge-Case Report](docs/PHASE_10_TEST_REPORT.md)
- [Phase 11 Code Optimization & Security Review](docs/PHASE_11_SECURITY_REVIEW.md)
- [Automated Full-Stack E2E Test Report](docs/AUTOMATED_E2E_TEST_REPORT.md)
- [Five-Invoice Automated Browser Test Report](docs/FIVE_INVOICE_AUTOMATED_TEST_REPORT.md) *(includes Chrome UI screenshots in `docs/screenshots/`)*
- [Five-Invoice Verification Log](docs/VERIFICATION_LOG.md)
- [AI Usage Disclosure](docs/AI_USAGE_DISCLOSURE.md)

---

## Production Limitations (Out of Initial Scope)

Before production deployment in a public-sector environment, the following controls must be added:
1. **Authentication, OIDC/SSO & RBAC:** Server-verified user identity and supervisor authorization roles (privileged overrides currently fail closed with HTTP `403`, and client-supplied reviewer labels are tagged `UNAUTHENTICATED_CLIENT:`).
2. **Malware & Active-Content Scanning:** Quarantine scanning (e.g., ClamAV/ICAP) and PDF CDR sanitization on uploaded files prior to preview or extraction.
3. **API Rate Limiting & Edge Controls:** Per-client throttling on upload and Gemini extraction endpoints alongside TLS termination.
