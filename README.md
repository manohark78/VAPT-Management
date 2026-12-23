# VAPT Management

VAPT Management is an internal application for importing vulnerability assessment and penetration test reports, enriching findings with CMDB data, tracking finding status and remediation, and presenting role-appropriate dashboards.

The application is a **modular monolith**: one Spring Boot service serves the REST API and the built React application. It currently supports six independent report sections: Internal VA, GCP VA, Wiz VA, Verizon Network PT, Verizon GCP PT, and AppSec PT.

## What it does

- Accepts CSV and Excel report files and records import history and stage progress.
- Supports multi-part report dates: partial files are staged, then processed with the final complete report.
- Enriches report rows against versioned CMDB data, including associate email mapping from Owner Email Mapping.
- Reconciles finding identities between complete report snapshots and records finding lifecycle history.
- Provides dashboard, Comments, and Data views, with server-side paging and filtering for finding data.
- Supports individual and bulk comment/remediation updates, audit history, and Excel/PowerPoint exports.
- Provides CMDB dataset versioning, user and scope administration, and an Executive read-only role.

## Roles

| Role | Access |
| --- | --- |
| `ADMIN` | All report views, uploads, exports, user and scope management, CMDB management, and administrative workflows. |
| `USER` | Report views and finding workflows for findings allowed by assigned IP/application scopes or associate email ownership. |
| `EXECUTIVE` | Executive Summary and dashboards for all report sections. Comments, Data, exports, uploads, finding actions, and administration are restricted. |

User scope checks are enforced by the backend. `OwnedBy` is a display name; the associate email used for ownership access is resolved through the CMDB Owner Email Mapping dataset.

## Technology

- **Backend:** Java 21, Spring Boot 4.1.2, Spring MVC, Spring Security, Spring Data JPA, JDBC, Flyway, Apache POI, and Micrometer.
- **Frontend:** React 18, TypeScript, Vite, and Apache ECharts.
- **Database:** PostgreSQL. The Spring `dev`/`test` profiles start embedded PostgreSQL when the Maven `dev` profile is enabled; no Spring profile is selected by default.
- **File storage:** Local application-managed storage outside the web root. Report uploads are limited to 1 GiB by default.
- **Authentication:** Application-managed accounts, BCrypt password hashes, session cookies, and CSRF protection. Company SSO is not currently integrated.

## Repository layout

```text
backend/             Spring Boot application, migrations, scripts, and operational docs
frontend/            React/TypeScript application and Vite configuration
backend/data/         Local embedded database and stored uploads; do not commit
logs/                Local application logs; do not commit
ARCHITECTURE.md      Current as-built architecture
POSTGRESQL-SETUP.md  Database profiles, migration notes, and setup
HANDOFF.md           Current implementation handoff and known limitations
BUGS.md              Open issues and validation status
```

## Local development (Windows PowerShell)

Prerequisites: Java 21, Maven, Node.js, and npm. This repository does not include a Maven wrapper.

1. In a PowerShell window, set the bootstrap administrator password **before the first backend start**. Keep it out of source control and shell history where possible:

   ```powershell
   $env:VAPT_ADMIN_INITIAL_PASSWORD = '<choose-a-secret>'
   Set-Location backend
   mvn -Pdev spring-boot:run -Dspring-boot.run.profiles=dev
   ```

   The `dev` Maven profile adds embedded PostgreSQL, and the Spring `dev` profile starts it. Its database persists under `backend/data/embedded-postgres-data`. The application has no default Spring profile; a production deployment must set `SPRING_PROFILES_ACTIVE=prod` explicitly so it cannot silently start against an embedded database. The bootstrap password is only used when the administrator account is first created; it is not reapplied on later starts.

2. In a second PowerShell window, install frontend dependencies and start Vite:

   ```powershell
   Set-Location frontend
   npm ci
   npm run dev
   ```

3. Open [http://localhost:3000](http://localhost:3000). Vite proxies `/api` and `/actuator` requests to the backend on port 8080.

To run the built application from Spring Boot, use `npm run build` from `frontend`. The build type-checks the frontend, creates production assets, and syncs them into `backend/src/main/resources/static`.

## Useful commands

| Task | Command | Directory |
| --- | --- | --- |
| Start backend with embedded PostgreSQL | `mvn -Pdev spring-boot:run -Dspring-boot.run.profiles=dev` | `backend/` |
| Start frontend dev server | `npm run dev` | `frontend/` |
| Build and sync frontend assets | `npm run build` | `frontend/` |
| Run backend tests | `mvn test` | `backend/` |
| Run frontend tests | `npm test` | `frontend/` |

The production frontend build is also a TypeScript check. Review [HANDOFF.md](HANDOFF.md) and [BUGS.md](BUGS.md) for the current verification status; a successful frontend build does not verify backend compilation, database behavior, or import performance.

## Database configuration

The `dev` Maven and Spring profiles use embedded PostgreSQL. For a production or UAT deployment, set the Spring `prod` profile and provide connection credentials outside source control:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'prod'
$env:VAPT_DB_URL = 'jdbc:postgresql://localhost:5432/vapt_dev'
$env:VAPT_DB_USERNAME = 'vapt_dev'
$env:VAPT_DB_PASSWORD = '<secret>'
Set-Location backend
mvn spring-boot:run
```

Flyway uses the PostgreSQL migration chain at `backend/src/main/resources/db/migration/postgresql/` (currently V1–V12). V1 is a fresh-schema baseline; it is **not** an upgrade path from the former V1–V23 schema. Do not point it at a database with the older schema or use Flyway repair to bypass the mismatch. See [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md) before working with an existing database.

## Report import behavior

Import uploads are persisted and queued for a background worker. One heavy import is allowed per application instance by default. Queued batches survive restart; an interrupted active batch is marked failed because safe durable resume is not implemented. Reconciliation runs as one long transaction, so database readers see the previous committed data until the full snapshot commits.

Partial reports are staged without changing current findings. Upload the final file for the same report date with **Mark as Complete Report** selected to combine eligible partials and process the complete snapshot once. A complete snapshot may close findings that are absent from it. Review the [multi-part upload runbook](backend/docs/runbooks/multipart-report-uploads.md) before using this workflow.

Large XLSX exports use persistent jobs with one active job per user, atomic database queue claiming, heartbeats, owner-checked downloads, temporary `.part` files, and 24-hour expiry. The current PPT export remains a per-report streaming summary and is restricted to ADMIN/USER. EXECUTIVE export access and the combined deck are not implemented.

Finding comments are versioned and created idempotently. Only the author can edit; the author or an administrator can delete. Stale comment writes and competing remediation/RCA updates return conflict responses. AppSec imports accept an optional `Public Facing Application` column; exposure classification and computed SLA are not enabled.

## Configuration and operations

Important environment variables include:

- `VAPT_ADMIN_INITIAL_PASSWORD` — required when provisioning the first administrator.
- `VAPT_ALLOWED_EMAIL_DOMAIN` — allowed account domain; defaults to `transunion.com`.
- `VAPT_STORAGE_ROOT` and `VAPT_STORAGE_MAX_FILE_SIZE_BYTES` — upload storage and limit.
- `VAPT_EXPORT_STORAGE_ROOT` — persistent storage for completed spreadsheet exports; retain it across restarts.
- `VAPT_PPTX_TEMPLATE` — optional PowerPoint template path. The current PPT export is a section dashboard export; the combined executive deck still needs the approved template and data definitions.
- `VAPT_SCHEDULER_THREADS` — scheduler pool size for import and export workers (default 4).

- `VAPT_IMPORT_MAX_CONCURRENT` — concurrent import limit; defaults to `1`.
- `VAPT_DB_URL`, `VAPT_DB_USERNAME`, `VAPT_DB_PASSWORD` — external PostgreSQL connection settings.
- `VAPT_PERFORMANCE_*` — performance monitoring and warning thresholds.
- `VAPT_ARCHIVAL_*` — historical lineage retention settings.

Run one application instance until sessions, cache invalidation, and worker coordination use shared infrastructure. Configure the reverse proxy for HTTPS and take scheduled PostgreSQL backups; prove restore on a separate database before go-live.

See [ARCHITECTURE.md](ARCHITECTURE.md), [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md), the [finding archival runbook](backend/docs/runbooks/finding-archival.md), and the [performance validation guide](backend/docs/performance-validation.md).

## Data handling

Treat report files, CMDB inputs, findings, comments, exports, local databases, logs, and credentials as sensitive. Do not commit them. Local data is stored under `backend/data/` and logs under `logs/`; protect and back up these directories according to the internal data-handling policy.
