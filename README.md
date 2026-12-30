# VAPT Management

[Architect walkthrough and PostgreSQL index inventory](ARCHITECT-WALKTHROUGH.md)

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
| `EXECUTIVE` | Executive Summary, report dashboards and PowerPoint exports. Comments, Data, Excel exports, uploads and administration are restricted. |

The backend enforces user scope. Owner Email Mapping resolves CMDB OwnedBy (AppSec uses Primary Owner) and CM5/CM6 references. For pending accounts use **User & Scope Management → Issue new link**. Predictable sample passwords are confined to a separate test preview.

## Technology

- **Backend:** Java 21, Spring Boot 4.1.2, Spring MVC, Spring Security, Spring Data JPA, JDBC, Flyway, Apache POI, and Micrometer.
- **Frontend:** React 18, TypeScript, Vite, and Apache ECharts.
- **Database:** PostgreSQL. The Spring `dev`/`test` profiles start embedded PostgreSQL when the Maven `dev` profile is enabled; Spring defaults to `dev`. Set the deployment profile explicitly.
- **File storage:** Local application-managed storage outside the web root. Report uploads are limited to 1 GiB by default.
- **Authentication:** Application-managed accounts, BCrypt password hashes, session cookies, and CSRF protection. Optional certificate-based sign-in is described in [Enterprise integrations](vapt-management-web-service/docs/enterprise-integrations.md).

## Repository layout

```text
vapt-management-web-service/             Spring Boot application, migrations, scripts, and operational docs
vapt-management-web-app/            React/TypeScript application and Vite configuration
vapt-management-web-service/data/         Local embedded database and stored uploads; do not commit
logs/                Local application logs; do not commit
ARCHITECTURE.md      Current as-built architecture
POSTGRESQL-SETUP.md  Database profiles, migration notes, and setup
HANDOFF.md           Current implementation handoff and known limitations
BUGS.md              Open issues and validation status
```

## First run on a Windows enterprise PC

### 1. Clone the repository and check your tools

Use Git, a **JDK 21** and Maven. Run these commands in PowerShell. Check that Maven reports Java 21. A fresh PC needs access to the approved Maven repository or a populated dependency cache. The built React UI is committed, so Node.js is only needed to change or rebuild the frontend.

```powershell
git clone https://github.com/manohark78/VAPT-Management.git
Set-Location VAPT-Management
java -version
mvn -version
```

Run the launcher commands below from this repository root. **Leave `spring.profiles.default: dev` in application.yml.** The launcher takes the explicit profile first, then `SPRING_PROFILES_ACTIVE`, then `vapt.local.json`, then `dev`. Use one profile at a time. Start a fresh PowerShell session when switching environments to avoid carrying over settings.

| Choose | Database | Browser |
| --- | --- | --- |
| `dev` | Embedded PostgreSQL | [Local HTTP](http://localhost:8080) |
| `postgresql` | Your own PostgreSQL for local testing | [Local HTTP](http://localhost:8080) |
| `prod` | Your own PostgreSQL for deployment | Your enterprise HTTPS address |

Git does not transfer your database, uploaded files, passwords, local settings or Maven cache. A fresh database starts empty. For a data transfer, coordinate a PostgreSQL backup and restore plus the corresponding upload storage. Verify the restore on a separate database before switching over.

### 2. Run dev with embedded PostgreSQL

**Upgrading an older checkout** — Git leaves ignored local data behind. If the old `backend/data` directory still contains your database, stop the app and back up the directory. Move the entire data directory to `vapt-management-web-service/data` before starting. If both have data, keep them separate until you verify which copy to use. Update any absolute paths in the IDE or environment. A fresh clone needs no move.

External PostgreSQL uses the port in your JDBC URL. The examples assume 5434. Changing the application does not reconfigure an installed PostgreSQL server.

```powershell
# Optional only if port 5434 is already occupied.
# $env:VAPT_EMBEDDED_POSTGRES_PORT = '55432'
.\start-vapt.ps1 dev -ShowConfig
.\start-vapt.ps1 dev
```

- The launcher enables the Maven `dev` profile for the embedded binaries and the Spring `dev` profile for runtime configuration. No separate PostgreSQL installation or VAPT_DB variables are needed.
- The default DB port is 5434. A local database viewer uses `jdbc:postgresql://localhost:5434/postgres`, user `postgres`, local trust authentication. The browser still uses port 8080. Set `$env:SERVER_PORT = '8081'` if that web port is busy.
- Choose the initial application admin password when prompted. Sign in at [localhost:8080](http://localhost:8080) with `manohar.kaloni@transunion.com`. If setup stopped before account creation, retry with `.\start-vapt.ps1 dev -FirstRun`. This never resets an existing admin.
- Stop with Ctrl+C. The embedded process stops but its data persists in `vapt-management-web-service/data/embedded-postgres-data`. Keep the same directory across runs or set `VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY` to a persistent path before first use. Use synthetic data for local testing.

### 3. Prepare your own PostgreSQL

Use an empty, dedicated database or a verified restore of the current schema. Have the DBA create a login role, set its password securely and make it the owner of the application database and migration objects. The role needs to create and alter objects in the target schema. Example commands for a DBA using psql on a fresh server follow.

```sql
CREATE ROLE vapt_app LOGIN;
\password vapt_app
CREATE DATABASE vapt OWNER vapt_app;
\connect vapt
GRANT USAGE, CREATE ON SCHEMA public TO vapt_app;
```

Use the approved host, port, database name and TLS settings. When PostgreSQL and the application run on the same server, `127.0.0.1` refers to that server. When the application runs on your PC and PostgreSQL runs elsewhere, use the database server's DNS name. The application uses JDBC, not the browser URL.

### 4. Run prod through HTTPS

For an interactive first start, configure a trusted reverse proxy to terminate HTTPS and forward requests to the application. The example assumes a proxy on the same host. Restrict direct access to the backend and have the proxy set trusted forwarded headers, including `X-Forwarded-Proto: https`. The prod profile sets secure session cookies. For PC testing without HTTPS, use the separate `postgresql` profile and a test database.

```powershell
$env:VAPT_DB_URL = 'jdbc:postgresql://127.0.0.1:5434/vapt'
$env:VAPT_DB_USERNAME = 'vapt_app'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:VAPT_STORAGE_ROOT = 'D:\VAPT\uploads'
$env:VAPT_EXPORT_STORAGE_ROOT = 'D:\VAPT\exports'
.\start-vapt.ps1 prod -ShowConfig
.\start-vapt.ps1 prod -FirstRun
```

1. Replace the example paths with separate persistent folders writable by the application service account. Keep them outside the repository and web root. If the proxy runs elsewhere, bind to an appropriate private interface and limit access to that proxy.
2. `-ShowConfig` only prints the selected configuration. On launch, enter the **database password** when prompted. `-FirstRun` also prompts for the **initial application admin password**. The bootstrap email is fixed in `BootstrapAdminRunner`. Verify that account is appropriate before go-live.
3. Check startup logs for successful Flyway migrations, Hibernate validation and application startup. Open the published HTTPS address, sign in and verify the six sections. For a new site, load the CMDB inventories, application inventory and owner email mapping before importing findings.
4. For later interactive starts use `.\start-vapt.ps1 prod` with the same settings. The prod launcher reads DB settings from environment variables or prompts. It ignores the database URL and username in `vapt.local.json`.
5. For a managed service, run `mvn -DskipTests package` in `vapt-management-web-service` without `-Pdev`, then run the built application JAR with Java 21. Set `SPRING_PROFILES_ACTIVE=prod` explicitly in the service environment. Supply the settings above and inject `VAPT_DB_PASSWORD` from the enterprise secret store. Supply `VAPT_ADMIN_INITIAL_PASSWORD` only until the first administrator exists. Never commit secrets. See [PostgreSQL setup](POSTGRESQL-SETUP.md) for more options.

### Optional local testing

For a separate external test database, copy [vapt.example.json](vapt.example.json) to the Git-ignored `vapt.local.json`, edit the URL and username, and run `.\start-vapt.ps1 postgresql -FirstRun`. Keep passwords out of JSON. Omit `-FirstRun` after provisioning.

For frontend work, run `npm ci` and `npm run dev` inside `vapt-management-web-app`, then open [localhost:3000](http://localhost:3000). Vite proxies to port 8080. Run `npm run build` to refresh the UI served by Spring Boot.

## Useful commands

| Task | Command | Directory |
| --- | --- | --- |
| Start with embedded PostgreSQL | `.\start-vapt.ps1 dev` | repository root |
| Start frontend dev server | `npm run dev` | `vapt-management-web-app/` |
| Build and sync frontend assets | `npm run build` | `vapt-management-web-app/` |
| Run backend tests | `mvn -Pdev test` | `vapt-management-web-service/` |
| Run frontend tests | `npm test` | `vapt-management-web-app/` |

The production frontend build is also a TypeScript check. Review [HANDOFF.md](HANDOFF.md) and [BUGS.md](BUGS.md) for the current verification status; a successful frontend build does not verify backend compilation, database behavior, or import performance.

## Schema compatibility

Flyway uses the PostgreSQL migration chain at `vapt-management-web-service/src/main/resources/db/migration/postgresql/` (currently V1–V29). V1 is a fresh-schema baseline; it is **not** an upgrade path from the former V1–V23 schema. Do not point it at a database with the older schema or use Flyway repair to bypass the mismatch. See [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md) before working with an existing database.

## Report import behavior

### CMDB updates between reports

When an administrator replaces or reactivates an inventory, the CMDB page shows the automatic refresh of affected open findings. Counts for owner changes and newly identified mappings can overlap. Continue working while the worker prepares updates. Reports switch together at publication. A user who loses access may need to reload an open editor. Previously generated scoped workbooks for affected sections expire, so request a new export.

Use **Retry mapping update** after resolving a failure. **Roll back CMDB update** restores the latest refresh and its previous inventory versions if the affected report snapshots are unchanged. For newer published reports, activate the earlier inventory as a new refresh. No action changes finding status or deletes comments and remediation dates.

### Report processing

Uploads return HTTP 202 with a batch ID. History shows the progress and outcome of that batch. Imports and queued exports use separate PostgreSQL advisory locks. Exports for a busy report wait while other report sections can still export. Interrupted parsing and enrichment can restart from retained files. Reconciliation writes a private candidate in chunks and can resume from a saved checkpoint. The previous version stays visible through publication.

For a split report, stage all files for the same section and date. Select **Mark as Complete Report** on the final file or use **History → Finalize date** when all parts have already been uploaded. Check the proposed closures before approving a held report. Use **Cancel import** for unpublished work or **Roll back** for the latest eligible publication. See the [upload and recovery runbook](vapt-management-web-service/docs/runbooks/multipart-report-uploads.md).

### Why the progress bar checks for missing findings

Reconciliation compares reports in both directions. Suppose last week had open findings A, B and C. This week's complete report contains B, C and D.

1. **Read this week's rows.** B and C are carried forward. D is new if it has never appeared, or reopened if it was previously closed. At this point, all rows in the file have been read.
2. **Check last week's open list.** A has no row in this week's file, so the first pass could never mark it closed. The second pass finds A and marks it Closed. The historical RESOLVED event describes this same closure.
3. **Publish.** The application makes the completed result visible. The previous report stays visible while the new one is prepared.

The percentage counts incoming rows. The message **Checking missing findings and preparing publication** covers the remaining work and can stay visible during publication. It does not mean a second full reconciliation started. An earlier staging check estimates possible closures so suspicious changes can be held for review. That estimate does not close anything.

The first published report creates a baseline and skips the missing-finding pass. Partial uploads wait for completion. **Only mark a report complete when it covers the full expected scope.** Missing from a scan is an inference of resolution, not independent proof that someone fixed the issue.

Large XLSX exports use persistent jobs with one active job per user, atomic database queue claiming, heartbeats, owner-checked downloads, temporary `.part` files, and 24-hour expiry. Excel contains only the current Data rows. Administrators can request all rows and users can request their mapped rows. A filtered download uses the Data filters. The writer streams a repeatable-read snapshot and starts another Data sheet after 1,048,575 records. Administrators and executives can export the combined PowerPoint deck from Executive Summary only.

Finding comments are versioned and created idempotently. Only the author can edit; the author or an administrator can delete. Stale comment writes and competing remediation/RCA updates return conflict responses. AppSec imports accept an optional `Public Facing Application` column; exposure classification and computed SLA are not enabled.

## Configuration and operations

Before upgrading to V14, drain imports and resolve any paused legacy reconciliation. The migration stops if a legacy batch is still reconciling. Back up the database and stored source files. Allow disk space for the current, candidate and previous findings, PostgreSQL transaction logs, and temporary workbook files. Rehearse the upgrade and restore with a representative database.

HikariCP uses the configured Spring datasource settings. The production defaults are 20 maximum connections and 5 minimum idle per instance. A worker lease holds a connection while a job runs. Leave headroom for the export cursor, progress updates, heartbeats, enrichment and interactive requests. Size the combined pools against the database connection budget.

Important environment variables include:

- `VAPT_ADMIN_INITIAL_PASSWORD` — required when provisioning the first administrator.
- `VAPT_ALLOWED_EMAIL_DOMAIN` — allowed account domain; defaults to `transunion.com`.
- `VAPT_STORAGE_ROOT` and `VAPT_STORAGE_MAX_FILE_SIZE_BYTES` — upload storage and limit.
- `VAPT_EXPORT_STORAGE_ROOT` — persistent storage for completed spreadsheet exports; retain it across restarts.
- `VAPT_PPTX_TEMPLATE` — optional PowerPoint template path. See the executive reporting notes in [HANDOFF.md](HANDOFF.md).
- `VAPT_SCHEDULER_THREADS` — scheduler pool size for import and export workers (default 4).

- Report uploads require an explicit `completeSnapshot=true` or `completeSnapshot=false`. The report date defaults to today in India.
- `VAPT_DB_URL`, `VAPT_DB_USERNAME`, `VAPT_DB_PASSWORD` — external PostgreSQL connection settings.
- `VAPT_PERFORMANCE_*` — performance monitoring and warning thresholds.
- `VAPT_MAX_UPLOAD_ROWS` defaults to 1,048,576 rows including headers and blank records for report and CMDB imports.
- `VAPT_SOURCE_RETENTION_DAYS` defaults to 30. The daily 03:15 India time job deletes eligible original report and CMDB files, including older files already on disk. Set to 0 before startup to disable deletion. Use encrypted storage for retained files. Database history is separate.
- `VAPT_ARCHIVAL_*` — historical lineage retention settings.

Run one application instance until sessions, cache invalidation, and worker coordination use shared infrastructure. Configure the reverse proxy for HTTPS and take scheduled PostgreSQL backups; prove restore on a separate database before go-live.

See [ARCHITECTURE.md](ARCHITECTURE.md), [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md), the [finding archival runbook](vapt-management-web-service/docs/runbooks/finding-archival.md), and the [performance validation guide](vapt-management-web-service/docs/performance-validation.md).

## Data handling

Treat report files, CMDB inputs, findings, comments, exports, local databases, logs, and credentials as sensitive. Do not commit them. Local data is stored under `vapt-management-web-service/data/` and logs under `logs/`; protect and back up these directories according to the internal data-handling policy.
