# System Architecture — InvoiceGuard

**Document Version:** 1.0 (Phase 2)  
**Architecture Style:** Modular Monolith (Spring Boot + React/Vite SPA + MySQL 8 + Local Filesystem Storage)

---

## 1. Architectural Overview & Trust Boundary

InvoiceGuard enforces a strict four-stage trust boundary:

1. **AI Extracts Information** *(Phase 5+)* — Proposed structured data extracted from PDFs/images via a dedicated extraction interface (`Apache PDFBox 3.0.8` + `Spring AI 2.0.3` / Gemini).
2. **Java Independently Verifies Information** *(Phase 6+)* — Deterministic backend services validate arithmetic (`BigDecimal`), completeness, dates, configurable tax/rounding rules, and duplicate candidates. AI confidence is never treated as proof of financial correctness.
3. **Humans Resolve Uncertainty** *(Later UI Phase)* — Accounts clerks inspect flagged `VerificationIssue` entries side-by-side with the original document. Blocking issues prevent approval until resolved with justification.
4. **Append-Only Audit Trail** *(Phase 3+)* — Every upload, edit, override, verification state change, and archival appends an immutable `AuditLog` record.

InvoiceGuard **never** initiates or schedules payments automatically.

---

## 2. Security & Scope Boundary

- **Excluded from Challenge Initial Scope (Phases 1–4):** User authentication and authorization (OIDC/SSO, RBAC, JWT/session enforcement) are intentionally excluded while core verification, storage safety, and auditability are built.
- **Mandatory Before Production Deployment:**
  - Council Identity Provider integration (OIDC/SSO) and Role-Based Access Control (RBAC).
  - Quarantine-based antivirus/malware scanning (e.g., ClamAV / ICAP) before document extraction or clerk download.
  - PDF active-content sanitization (magic-byte checks in Phase 4 do not inspect embedded JavaScript or polyglot payloads).
  - TLS termination and encryption at rest for stored documents and database volumes.
- **Included in Phases 2–4:** Externalized secrets via environment variables, magic-byte + MIME + extension validation, UUID disk filenames, canonical path traversal prevention, `X-Content-Type-Options: nosniff`, restricted CORS, and sanitized error responses.

---

## 3. Component Responsibilities (Modular Monolith)

```
[ React 19 + Vite 8 + Tailwind CSS v4 SPA ]
         │  Local Dev: Vite /api proxy -> http://localhost:8080
         │  Separate Deployment: Restricted CORS (CORS_ALLOWED_ORIGINS)
         ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                    Spring Boot 4.1.3 (Java 21)                          │
│                                                                         │
│  config/            Typed @ConfigurationProperties & CORS configuration   │
│  controller/        Thin REST controllers; DTOs only (no JPA entities)  │
│  dto/               Immutable Java 21 record request/response DTOs      │
│  exception/         @RestControllerAdvice -> uniform ApiErrorResponse   │
│  service/invoice/   - InvoiceUploadService (NON-transactional           │
│                       orchestrator + compensating file cleanup)         │
│                     - InvoicePersistenceService (@Transactional DB      │
│                       writes for Invoice + append-only AuditLog)        │
│                     - InvoiceService (reads, pagination, stream,        │
│                       soft-archive)                                     │
│                     - FileValidationService (size, ext, MIME, magic)    │
│                     - LocalDocumentStorageService (UUID, SHA-256)       │
│  service/duplicate/ (Phase 6+) Normalization & potential-duplicate match│
│  service/verification/ (Phase 5–6+) Extraction interface & Java rules   │
│  repository/        Spring Data JPA (Phase 3)                           │
│  entity/ & enums/   Normalized JPA domain model (Phase 3)               │
└─────────────────────────────────────────────────────────────────────────┘
         │                                       │
         ▼                                       ▼
[ MySQL 8 + Flyway ]                [ Local Filesystem Storage ]
(active_file_sha256 UNIQUE,          (Outside webroot; UUID filenames)
 Append-Only AuditLogs)
```

---

## 4. Upload Transaction & Failure-Recovery Flow

To prevent Spring rollback-only session issues from interfering with compensating disk cleanup, file I/O and error recovery run **outside** the `@Transactional` database boundary:

1. **Validate (`FileValidationService`):** Reject empty files, oversized payloads (`>10 MB`), invalid extensions/MIME types, and invalid binary magic bytes.
2. **Store (`LocalDocumentStorageService`):** Stream bytes to a UUID-named file outside the public webroot while computing `SHA-256`.
3. **Persist (`InvoicePersistenceService`, `@Transactional`):** Insert `Invoice` (`VerificationStatus.PENDING_EXTRACTION`, `ReviewStatus.PENDING_REVIEW`, all unextracted fields `null`) and append `AuditLog` (`UPLOADED`). MySQL's `UNIQUE` index on the generated `active_file_sha256` column acts as the final concurrency-safe guard against simultaneous identical uploads.
4. **Compensate Outside Transaction (`InvoiceUploadService`):** If `InvoicePersistenceService` throws `DataIntegrityViolationException` (exact active `SHA-256` duplicate) or any persistence exception, the transaction has already rolled back cleanly; the non-transactional orchestrator immediately deletes the newly written file and maps active-duplicate violations to `409 Conflict`.

---

## 5. REST v1 API Contract (Initial Endpoints)

| Method & Endpoint | Purpose | Success | Error Codes |
| :--- | :--- | :--- | :--- |
| `POST /api/v1/invoices/upload` | Validate, hash, store, and register an invoice (`PENDING_EXTRACTION`). | `201 Created` (`InvoiceUploadResponse`) | `400`, `409`, `413`, `500` |
| `GET /api/v1/invoices` | Paginated, sortable list of active (`archived = false`) invoices. | `200 OK` (`PagedResponse<InvoiceSummaryResponse>`) | `400` |
| `GET /api/v1/invoices/{id}` | Retrieve invoice details, line items, and verification summary. | `200 OK` (`InvoiceDetailResponse`) | `404` |
| `GET /api/v1/invoices/{id}/verification` | Retrieve verification status, review status, and `VerificationIssue` list. | `200 OK` (`InvoiceVerificationResponse`) | `404` |
| `GET /api/v1/invoices/{id}/document` | Stream stored original document safely (`X-Content-Type-Options: nosniff`). | `200 OK` (binary stream) | `404` |
| `DELETE /api/v1/invoices/{id}` | Controlled soft-archival (`archived = true`) + append `AuditLog` (`ARCHIVED`). | `200 OK` (`InvoiceArchiveResponse`) | `404`, `409` |

### Standard Error Response (`ApiErrorResponse`)
```json
{
  "timestamp": "2026-12-10T10:30:00Z",
  "status": 409,
  "errorCode": "DUPLICATE_DOCUMENT_CONTENT",
  "message": "An active invoice with identical document content already exists.",
  "path": "/api/v1/invoices/upload"
}
```

---

## 6. Frontend-Backend Networking

- **Local Development:** `frontend/vite.config.js` proxies `/api` requests to `http://localhost:8080` so the Vite dev server (`http://localhost:5173`) communicates over same-origin `/api/v1` paths.
- **Separate Frontend Deployments:** `CorsConfig.java` configures restricted CORS using explicit origins from `CORS_ALLOWED_ORIGINS` (never `*` wildcard).

---

## 7. Planned Phase 5+ Baseline

When PDF text extraction and AI-assisted field extraction are implemented in Phase 5:
- **Apache PDFBox `3.0.8`** will handle deterministic PDF text extraction.
- **Spring AI `2.0.3`** (verified compatible with Spring Boot `4.1.x` and Jackson 3) will integrate Gemini behind a clean extraction interface so Java verification remains independent of the AI provider.
