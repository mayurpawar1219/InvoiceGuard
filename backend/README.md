# InvoiceGuard Backend

Spring Boot `4.1.3` (Java `21`) modular monolith backend.

## Planned Compatibility Baseline
- **Java:** 21 LTS
- **Spring Boot:** `4.1.3` (OSS support through July 31, 2027)
- **Database:** MySQL 8 + Flyway (`ddl-auto=validate`)
- **Planned Phase 5+ Additions:** Spring AI `2.0.3`, Apache PDFBox `3.0.8`

## Build & Test

Ensure `JAVA_HOME` points to JDK 21:

```bash
mvn clean test
```

## Run Locally

Provide MySQL environment variables (see root `.env.example`), then run:

```bash
mvn spring-boot:run
```
