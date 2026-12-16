# VAPT Management

For the report upload partial/final workflow and operator troubleshooting, see [Multi-part report uploads](backend/docs/runbooks/multipart-report-uploads.md).

A modular monolith for managing vulnerability assessment reports, CMDB datasets, enrichment, finding reconciliation, remediation workflows, and reporting.

## Technology

- Backend: Java 21, Spring Boot, Spring Security, JPA, Flyway, and PostgreSQL. Development and automated tests use embedded PostgreSQL.
- Frontend: React, TypeScript, and Vite.

## Local development

Prerequisites: Java 21, Maven, Node.js 26, and npm 11. The Maven wrapper files are not present in the current working copy, so install Maven and use `mvn`.

1. Set `VAPT_ADMIN_INITIAL_PASSWORD` in your shell before the first backend startup. The application does not contain a default administrator password.
2. **Migration safety:** Flyway uses the PostgreSQL-only V1–V8 migration chain. The former V1–V23 schema is not part of this migration chain; a database created from that schema needs an explicit data conversion before using the redesigned schema. Do not use Flyway `repair` to hide that schema difference. See [PostgreSQL migration setup](POSTGRESQL-SETUP.md).
3. From `backend`, run `mvn spring-boot:run`. The `dev` profile starts embedded PostgreSQL on port 5432 and stores its data under `backend/data/embedded-postgres-data`.
4. From `frontend`, run `npm ci` and then `npm run dev`.
5. Open `http://localhost:3000`.

The Vite development server proxies API calls to the backend at `http://localhost:8080`. PostgreSQL and uploaded files are stored under `backend/data/` and are intentionally excluded from source control.

The embedded PostgreSQL data directory persists across restarts. Back it up and protect it as sensitive data. Run the backend JVM with `-Xmx2g` or more for large report imports and reconciliation.

For PostgreSQL setup, use [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md). Current implementation status and validation boundaries are in [HANDOFF.md](HANDOFF.md) and [BUGS.md](BUGS.md).

## Performance configuration

The backend logs slow operations when these configurable limits are exceeded (milliseconds):

- `VAPT_PERFORMANCE_ENRICHMENT_THRESHOLD_MS` (default `180000`)
- `VAPT_PERFORMANCE_DASHBOARD_THRESHOLD_MS` (default `2000`)
- `VAPT_PERFORMANCE_DATA_PAGE_THRESHOLD_MS` (default `1000`)
- `VAPT_PERFORMANCE_COMMENTS_THRESHOLD_MS` (default `1500`)
- `VAPT_PERFORMANCE_MONITORING_ENABLED` (default `true`)

Historical lineage archival defaults to 365 days and runs monthly. Configure `VAPT_ARCHIVAL_ENABLED`, `VAPT_ARCHIVAL_RETENTION_DAYS`, and `VAPT_ARCHIVAL_CRON`; see the [archival runbook](backend/docs/runbooks/finding-archival.md). PostgreSQL pool sizing uses `VAPT_DB_POOL_MAX_SIZE`, `VAPT_DB_POOL_MIN_IDLE`, `VAPT_DB_CONNECTION_TIMEOUT_MS`, `VAPT_DB_VALIDATION_TIMEOUT_MS`, and `VAPT_DB_MAX_LIFETIME_MS`.

For the requested post-implementation checks, use the [performance validation guide](backend/docs/performance-validation.md).

## Verification

- Backend tests: `mvn test` from `backend`.
- Frontend production build: `npm run build` from `frontend`.

See [ARCHITECTURE.md](ARCHITECTURE.md), [PRD.md](PRD.md), [IMPLEMENTATION.md](IMPLEMENTATION.md), and [HANDOFF.md](HANDOFF.md) for design, requirements, implementation status, and manual UAT notes.

## Sensitive data

Do not commit report uploads, CMDB source files, local databases, logs, credentials, or customer data. These are excluded by `.gitignore`.
