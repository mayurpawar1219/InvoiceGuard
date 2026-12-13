# Engineering Decisions Log — InvoiceGuard

**Document Version:** 1.0 (Phase 2)  
**Purpose:** Record major architectural and technology choices with explicit alternatives, rationale, advantages, and trade-offs.

---

## ADR-01: Modular Monolith vs. Microservices

- **Problem:** Structure a multi-concern system (document upload/storage, extraction, deterministic verification, duplicate detection, human review, audit logging) within a focused delivery timeline for weekly council invoice volumes ("hundreds per week").
- **Available Approaches:**
  1. Distributed microservices (separate upload, AI extraction, verification, and audit services with message brokers).
  2. Single-deployable modular monolith with strict package boundaries.
- **Selected Approach:** **Modular Monolith** (single Spring Boot application with isolated domain packages).
- **Reason for Selection:** Council volume does not justify distributed infrastructure. ACID transactions across `Invoice`, `VerificationIssue`, and append-only `AuditLog` remain local and reliable without sagas or eventual-consistency hazards.
- **Advantages:** Simpler local debugging, single deployment pipeline, zero network serialization overhead between verification and persistence, atomic transactions, and clear module seams if extraction is ever split out later.
- **Trade-offs:** All modules scale together vertically/horizontally as one unit, requiring developer discipline to keep package boundaries clean.

---

## ADR-02: Spring Boot 4.1.3 (Java 21) & Planned Spring AI 2.0.3 vs. Spring Boot 3.4.x / 3.5.x

- **Problem:** Select a backend framework version compatible with Java 21, Flyway, MySQL 8, Apache PDFBox 3.0.x, and planned Gemini AI integration without relying on end-of-life software.
- **Available Approaches:**
  1. Spring Boot `3.4.x` or `3.5.x` (with Spring AI `1.x`).
  2. Spring Boot `4.0.x` (OSS EOL December 31, 2026).
  3. Spring Boot `4.1.3` (OSS support through July 31, 2027) with planned Spring AI `2.0.3` and PDFBox `3.0.8`.
- **Selected Approach:** **Spring Boot `4.1.3`** on **Java 21 LTS**, planning **Spring AI `2.0.3`** and **PDFBox `3.0.8`** for Phase 5+.
- **Reason for Selection:** Open-source support for both Spring Boot `3.4.x` and `3.5.x` (`3.5.16`) ended by June 30, 2026, and `4.0.x` reaches OSS EOL on December 31, 2026. `4.1.3` receives active OSS security and bug fixes into mid-2027, supports Java 21 natively, and pairs directly with Spring AI `2.0.3`.
- **Advantages:** Active security maintenance, modular Spring Boot 4 starters (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`), and clean compatibility with Spring AI 2.x.
- **Trade-offs:** Shifts away from the `3.x` label in the initial brief and adopts Boot 4's Jackson 3 package layout (`tools.jackson.*` core alongside `com.fasterxml.jackson.annotation.*`), requiring awareness when adding third-party JSON integrations.

---

## ADR-03: Non-Transactional Upload Orchestrator + Separate `@Transactional` Persistence Boundary

- **Problem:** Upload must validate a file, store it on local disk, and persist an `Invoice` + `AuditLog` row in MySQL. If DB persistence fails (e.g., concurrent duplicate `SHA-256` constraint violation), the orphaned file must be deleted without corrupting transaction rollback handling.
- **Available Approaches:**
  1. Put file storage and DB persistence inside a single `@Transactional` method and catch `DataIntegrityViolationException` inside it.
  2. Perform validation and file storage in a **non-transactional orchestrator**, delegate DB writes to a separate `@Transactional` bean, and execute compensating file cleanup + exception translation outside the rolled-back transaction.
- **Selected Approach:** **Separate non-transactional orchestrator + `@Transactional` persistence service**.
- **Reason for Selection:** Catching a JPA/SQL exception inside an active `@Transactional` method leaves Hibernate's session/transaction marked `rollback-only`, risking `UnexpectedRollbackException` or partial error states. Separating the boundary guarantees MySQL rolls back cleanly before disk cleanup executes.
- **Advantages:** Clean rollback semantics, zero orphaned files on duplicate/DB errors, and MySQL's `UNIQUE` constraint remains the atomic last line of defense against concurrent uploads.
- **Trade-offs:** Requires one extra service boundary (`InvoiceUploadService` → `InvoicePersistenceService`) and best-effort logging if the OS fails to delete the temporary file after a DB error.

---

## ADR-04: External Filesystem Storage Outside Webroot vs. Database BLOBs

- **Problem:** Store uploaded PDF, JPG, and PNG invoices (up to 10 MB each) securely and retrieve them for human review.
- **Available Approaches:**
  1. Store file bytes as `LONGBLOB` inside the `invoices` table.
  2. Store files on local disk outside the public webroot under generated UUID filenames, referencing metadata (`storedFilePath`, `fileSha256`) in MySQL.
  3. Require cloud object storage (S3/Azure Blob) immediately.
- **Selected Approach:** **Local filesystem storage outside webroot behind a `DocumentStorageService` interface**.
- **Reason for Selection:** Avoids bloating MySQL table scans, backups, and InnoDB buffer pools while avoiding external cloud dependencies during local development.
- **Advantages:** Lean database rows, fast streaming downloads, UUID paths prevent directory/filename injection, and the interface allows swapping in S3/Azure Blob later.
- **Trade-offs:** Requires compensating disk cleanup on failed DB writes and coordinated backup of database + storage directory in production.

---

## ADR-05: Active-Only `SHA-256` Uniqueness (`409`) vs. Non-Unique Normalized `(Vendor, Invoice#)` Lookup (`POTENTIAL_DUPLICATE`)

- **Problem:** Stop accidental double-uploads without rejecting re-scanned invoices, credit notes, or supplier revisions.
- **Available Approaches:**
  1. Unique constraint on `(normalized_vendor_name, normalized_invoice_number)` rejecting all matches.
  2. No database uniqueness at all (application checks only, vulnerable to race conditions).
  3. Active-only `UNIQUE` index on `SHA-256` (via MySQL 8 stored nullable generated column `active_file_sha256`) + **non-unique** composite index on `(normalized_vendor_name, normalized_invoice_number)`.
- **Selected Approach:** **Hybrid active `SHA-256` uniqueness (`409 Conflict`) + non-unique normalized lookup (`POTENTIAL_DUPLICATE`)**.
- **Reason for Selection:** MySQL 8 does not support PostgreSQL-style partial unique indexes (`WHERE archived = 0`). A nullable stored generated column (`CASE WHEN archived = 0 THEN file_sha256 ELSE NULL END`) gives native concurrency-safe active uniqueness while allowing archived documents to be re-uploaded. Meanwhile, keeping `(normalized_vendor_name, normalized_invoice_number)` non-unique preserves differing scans, credit notes, and revisions as separate records for clerk review.
- **Advantages:** Race-free duplicate file rejection, zero false blocks on legitimate revisions/credit notes, and native MySQL 8 compatibility.
- **Trade-offs:** Relies on MySQL 8 generated-column behavior (meaning unit/H2 tests cannot substitute for real MySQL 8 uniqueness tests).

---

## ADR-06: Versioned Flyway Migrations (`ddl-auto=validate`) vs. Hibernate Auto-DDL

- **Problem:** Manage evolving relational schemas safely across developer machines and production without accidental column drops or mismatched types.
- **Available Approaches:**
  1. `spring.jpa.hibernate.ddl-auto=update`.
  2. Versioned SQL scripts via Flyway (`spring-boot-starter-flyway` + `flyway-mysql`) with `ddl-auto=validate`.
- **Selected Approach:** **Flyway migrations + Hibernate `validate`**.
- **Reason for Selection:** Hibernate cannot reliably generate MySQL 8 stored generated columns (`active_file_sha256`) or guarantee repeatable production migrations.
- **Advantages:** Auditable SQL history, deterministic index/constraint definitions, and startup validation catching entity/schema drift immediately.
- **Trade-offs:** Every schema change requires writing an explicit `V{n}__*.sql` migration file.

---

## ADR-07: Immutable Java 21 `record` DTOs & Explicit Mapping vs. Entity Exposure / Lombok

- **Problem:** Communicate structured data across REST controllers safely without exposing JPA entities or introducing heavy annotation-processor magic.
- **Available Approaches:**
  1. Return JPA entities directly from controllers.
  2. Add Lombok + MapStruct everywhere.
  3. Use Java 21 `record` DTOs with explicit service mapping and constructor injection.
- **Selected Approach:** **Java 21 `record` DTOs + explicit mapping + constructor injection (no Lombok)**.
- **Reason for Selection:** Prevents lazy-loading serialization failures and accidental mass-assignment, aligns with Java 21 idioms, and keeps JPA entities completely clean of Lombok `@Data`/`@EqualsAndHashCode` pitfalls.
- **Advantages:** Compile-time immutability, zero hidden reflection/bytecode generation, and straightforward code reviews.
- **Trade-offs:** Slightly more explicit constructor/mapping code in entities and mappers.

---

## ADR-08: Controlled Soft-Archival & Append-Only `AuditLog` vs. Physical Deletion

- **Problem:** Handle `DELETE /api/v1/invoices/{id}` in a municipal finance context where records with audit history or unresolved reviews must remain traceable.
- **Available Approaches:**
  1. Hard `DELETE` cascading to items, issues, and audit logs.
  2. Controlled soft-archival (`archived = true`, `archived_at = now`) while keeping `AuditLog` strictly append-only.
- **Selected Approach:** **Controlled soft-archival + strictly append-only `AuditLog`**.
- **Reason for Selection:** Destroying financial audit trails violates council accountability and statutory retention expectations.
- **Advantages:** Full compliance traceability; archiving releases `active_file_sha256` (to `NULL`) so mistakenly uploaded documents can be archived and cleanly replaced if needed.
- **Trade-offs:** Active queries must consistently filter `archived = false` (supported by database indexing).

---

## ADR-09: Tailwind CSS v4 (`@tailwindcss/vite`) with Pinned Versions & Vite Dev Proxy

- **Problem:** Establish a reproducible React/Vite frontend scaffold without semver drift or overly permissive CORS rules.
- **Available Approaches:**
  1. Tailwind CSS v3 with `postcss.config.js` and `tailwind.config.js`, plus wildcard backend CORS (`*`).
  2. Tailwind CSS v4 (`tailwindcss` + `@tailwindcss/vite`) with exact pinned versions, Vite `/api` dev proxy locally, and explicit `CORS_ALLOWED_ORIGINS` for separate deployments.
- **Selected Approach:** **Tailwind CSS v4 (`4.3.5`) + Vite `8.4.2` + exact pinned versions + Vite `/api` proxy + restricted CORS**.
- **Reason for Selection:** Tailwind v4 removes PostCSS/config boilerplate via first-party Vite integration, pinned versions prevent `package.json` drift, and Vite's dev proxy keeps local dev same-origin while backend CORS remains locked down.
- **Advantages:** Faster Vite CSS pipeline, deterministic installs via `package-lock.json`, and safer default CORS posture.
- **Trade-offs:** Vite `8.x` requires Node.js `>=20.19.0` (or `>=22.12.0`); local environment `v20.20.2` satisfies this requirement.
