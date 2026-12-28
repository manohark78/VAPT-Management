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
- **Database:** PostgreSQL. The Spring `dev`/`test` profiles start embedded PostgreSQL when the Maven `dev` profile is enabled; Spring defaults to `dev`. Set the deployment profile explicitly.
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

From the repository root with Java 21 and Maven installed, run the launcher. It can also use Maven already downloaded into your local Maven wrapper cache.

```powershell
.\start-vapt.ps1 -ShowConfig
.\start-vapt.ps1
```

Open [http://localhost:8080](http://localhost:8080). The first local start asks for the initial application password for `manohar.kaloni@transunion.com`. Use `-FirstRun` if initialization stopped before the account was created. An existing account keeps its password.

The backend includes the built UI. For frontend development, run `npm ci` and `npm run dev` inside `frontend`, then open [http://localhost:3000](http://localhost:3000). Vite proxies requests to port 8080. Run `npm run build` to refresh the UI served by Spring Boot.

## Useful commands

| Task | Command | Directory |
| --- | --- | --- |
| Start with embedded PostgreSQL | `.\start-vapt.ps1 dev` | repository root |
| Start frontend dev server | `npm run dev` | `frontend/` |
| Build and sync frontend assets | `npm run build` | `frontend/` |
| Run backend tests | `mvn -Pdev test` | `backend/` |
| Run frontend tests | `npm test` | `frontend/` |

The production frontend build is also a TypeScript check. Review [HANDOFF.md](HANDOFF.md) and [BUGS.md](BUGS.md) for the current verification status; a successful frontend build does not verify backend compilation, database behavior, or import performance.

## Database configuration

- `.\start-vapt.ps1 dev` runs embedded PostgreSQL at `jdbc:postgresql://localhost:5432/postgres`. Data persists under `backend/data/embedded-postgres-data`.
- `.\start-vapt.ps1 postgresql -FirstRun` prompts for your external PostgreSQL connection and initial administrator password. Create an empty database first. Omit `-FirstRun` for an existing admin.
- To remember an external test database, copy [vapt.example.json](vapt.example.json) to `vapt.local.json` and change the URL and username. Git ignores this file. Keep passwords out of it.
- For managed HTTPS deployments, set `SPRING_PROFILES_ACTIVE=prod` and the external database variables. See [PostgreSQL setup](POSTGRESQL-SETUP.md) for environment variables, IDE setup and port overrides.

Flyway uses the PostgreSQL migration chain at `backend/src/main/resources/db/migration/postgresql/` (currently V1–V16). V1 is a fresh-schema baseline; it is **not** an upgrade path from the former V1–V23 schema. Do not point it at a database with the older schema or use Flyway repair to bypass the mismatch. See [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md) before working with an existing database.

## Report import behavior

Uploads return HTTP 202 with a batch ID. History shows the progress and outcome of that batch. Imports and queued exports use separate PostgreSQL advisory locks. Exports for a busy report wait while other report sections can still export. Interrupted parsing and enrichment can restart from retained files. Reconciliation writes a private candidate in chunks and can resume from a saved checkpoint. The previous version stays visible through publication.

For a split report, stage all files for the same section and date. Select **Mark as Complete Report** on the final file or use **History → Finalize date** when all parts have already been uploaded. Check the proposed closures before approving a held report. Use **Cancel import** for unpublished work or **Roll back** for the latest eligible publication. See the [upload and recovery runbook](backend/docs/runbooks/multipart-report-uploads.md).

Large XLSX exports use persistent jobs with one active job per user, atomic database queue claiming, heartbeats, owner-checked downloads, temporary `.part` files, and 24-hour expiry. Excel contains only the current Data rows. Administrators can request all rows and users can request their mapped rows. A filtered download uses the Data filters. The writer streams a repeatable-read snapshot and starts another Data sheet after 1,048,575 records. The current PPT export remains a per-report streaming summary and is restricted to ADMIN/USER. EXECUTIVE export access and the combined deck are not implemented.

Finding comments are versioned and created idempotently. Only the author can edit; the author or an administrator can delete. Stale comment writes and competing remediation/RCA updates return conflict responses. AppSec imports accept an optional `Public Facing Application` column; exposure classification and computed SLA are not enabled.

## Configuration and operations

Before upgrading to V14, drain imports and resolve any paused legacy reconciliation. The migration stops if a legacy batch is still reconciling. Back up the database and stored source files. Allow disk space for the current, candidate and previous findings, PostgreSQL transaction logs, and temporary workbook files. Rehearse the upgrade and restore with a representative database.

HikariCP uses the configured Spring datasource settings. The production defaults are 20 maximum connections and 5 minimum idle per instance. A worker lease holds a connection while a job runs. Leave headroom for the export cursor, progress updates, heartbeats, enrichment and interactive requests. Size the combined pools against the database connection budget.

Important environment variables include:

- `VAPT_ADMIN_INITIAL_PASSWORD` — required when provisioning the first administrator.
- `VAPT_ALLOWED_EMAIL_DOMAIN` — allowed account domain; defaults to `transunion.com`.
- `VAPT_STORAGE_ROOT` and `VAPT_STORAGE_MAX_FILE_SIZE_BYTES` — upload storage and limit.
- `VAPT_EXPORT_STORAGE_ROOT` — persistent storage for completed spreadsheet exports; retain it across restarts.
- `VAPT_PPTX_TEMPLATE` — optional PowerPoint template path. The current PPT export is a section dashboard export; the combined executive deck still needs the approved template and data definitions.
- `VAPT_SCHEDULER_THREADS` — scheduler pool size for import and export workers (default 4).

- Report uploads require an explicit `completeSnapshot=true` or `completeSnapshot=false`. The report date defaults to today in India.
- `VAPT_DB_URL`, `VAPT_DB_USERNAME`, `VAPT_DB_PASSWORD` — external PostgreSQL connection settings.
- `VAPT_PERFORMANCE_*` — performance monitoring and warning thresholds.
- `VAPT_MAX_UPLOAD_ROWS` defaults to 1,048,576 rows including headers and blank records for report and CMDB imports.
- `VAPT_SOURCE_RETENTION_DAYS` defaults to 30. The daily 03:15 India time job deletes eligible original report and CMDB files, including older files already on disk. Set to 0 before startup to disable deletion. Use encrypted storage for retained files. Database history is separate.
- `VAPT_ARCHIVAL_*` — historical lineage retention settings.

Run one application instance until sessions, cache invalidation, and worker coordination use shared infrastructure. Configure the reverse proxy for HTTPS and take scheduled PostgreSQL backups; prove restore on a separate database before go-live.

See [ARCHITECTURE.md](ARCHITECTURE.md), [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md), the [finding archival runbook](backend/docs/runbooks/finding-archival.md), and the [performance validation guide](backend/docs/performance-validation.md).

## Data handling

Treat report files, CMDB inputs, findings, comments, exports, local databases, logs, and credentials as sensitive. Do not commit them. Local data is stored under `backend/data/` and logs under `logs/`; protect and back up these directories according to the internal data-handling policy.
