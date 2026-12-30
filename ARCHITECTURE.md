# VAPT Management — As-Built Architecture

See the [code walkthrough and index register](ARCHITECT-WALKTHROUGH.md) for the current publication and reporting design.

**Status:** Current source-oriented architecture reference
**Application shape:** Modular monolith with a React single-page application
**Database:** PostgreSQL; Spring defaults to `dev` and embedded PostgreSQL requires the Maven `dev` profile
**Runtime target:** Internal deployment on organisation-managed infrastructure

This document describes the implementation present in the repository. It does not describe a future target state unless explicitly marked as a limitation or follow-up.

## 1. System context

```mermaid
flowchart LR
    User[Admin, scoped user, or executive] -->|HTTPS, session cookie, CSRF| Browser[React and TypeScript SPA]
    Browser -->|same-origin REST API| App[Spring Boot application]
    App --> Security[Spring Security and method authorization]
    Security --> Modules[Report, identity, import, CMDB, enrichment, finding, audit modules]
    Modules --> DB[(PostgreSQL)]
    Modules --> Files[(Protected local file store)]
    Modules --> Logs[Structured application logs and metrics]
    Vite[Vite development server] -. dev proxy only .-> App
```

In production builds, Spring Boot serves the compiled frontend from its static resource directory. The browser uses same-origin API requests. Vite and its API proxy are for local development only.

## 2. Runtime components

| Component | Responsibility |
| --- | --- |
| React/TypeScript frontend | Authentication screens, report navigation, dashboards, finding tables, Comments pivots, import progress, exports, and administration UI. |
| Spring MVC controllers | REST contracts, request validation, response DTOs, and role checks. |
| Application services | Import orchestration, enrichment, reconciliation, report reads, comments, remediation, exports, and account workflows. |
| JDBC repositories | Bounded projections, aggregate queries, batch writes, reconciliation, and report-specific persistence. |
| JPA repositories/entities | User, CMDB, import, workflow, and metadata persistence where entity behavior is useful. |
| Flyway | Versioned PostgreSQL schema changes. Hibernate is configured to validate the schema, not create it. |
| Local file storage | Original report and CMDB files outside the served web root, using generated storage paths and file metadata/checksums. |
| Actuator/Micrometer and logging | Health, metrics, operation timings, correlation IDs, and import/reconciliation diagnostics. |

The backend package roots are `audit`, `cmdb`, `common`, `config`, `enrichment`, `finding`, `ingestion`, `report`, `security`, `user`, and `workbook`. The frontend is feature-oriented under `vapt-management-web-app/src/features`, with shared API, layout, and presentation code alongside it.

## 3. Report and data model

The application has six separate report sections:

| Section | Identity used for reconciliation |
| --- | --- |
| Internal VA | UID |
| GCP VA | UID |
| Wiz VA | UID |
| Verizon Network PT | UID |
| Verizon GCP PT | UID |
| AppSec Findings PT | Record ID / finding ID |

Each section has its own import batches, current finding table, presence history, change history, remediation data, and dashboard queries. A UID in one section is not the same finding as the same UID in another section.

Current findings are stored separately from source import rows and historical lineage. Complete report batches establish which findings were present in each snapshot. Reconciliation classifies new, carried, reopened, returned, unmatched, and missing findings; a configured complete-snapshot pass can close findings absent from the snapshot. The first complete report creates baseline findings and history without comparing against a prior committed snapshot.

Historical event, field-change, and batch-presence data can be archived by the scheduled retention service. Report-specific archive tables and combined read views preserve historical reads. Current finding rows, comments, remediation actions, report files, and import metadata remain active. See the [archival runbook](vapt-management-web-service/docs/runbooks/finding-archival.md).

## 4. Identity, authorization, and scope

Authentication uses application-managed accounts, BCrypt password hashes, session cookies, session ID rotation after login, and CSRF protection. An administrator provisions accounts and activation links. The configured email domain defaults to `transunion.com`. External corporate SSO is not implemented.

| Role | Authorization behavior |
| --- | --- |
| `ADMIN` | Global access to report and dashboard data; import, CMDB, account/scope, export, and administrative workflows. |
| `USER` | Report workspace access restricted by the user's explicit IP/application scopes or mapped owner, CM5 or CM6 email. |
| `EXECUTIVE` | Executive Summary, read-only dashboards and executive PowerPoint. Backend authorization blocks Data, Comments, Excel, uploads and finding mutations. |

For a regular user, a finding is in scope when an assigned IP matches, an assigned application matches, **or** the finding's mapped owner, CM5 or CM6 email matches the user's login email. The displayed `OwnedBy` value is a name. Enrichment resolves the associate email through the versioned CMDB Owner Email Mapping dataset and stores that email separately for ownership scope.

The scope predicate is applied in dashboard, reconciliation, data, comment, and workflow queries. The UI hides unavailable Executive tabs, while method-level authorization remains the enforcement boundary for API requests.

## 5. Import, enrichment, and reconciliation flow

```mermaid
sequenceDiagram
    participant Admin
    participant API as Import API
    participant Store as File storage
    participant Stage as Staging and validation
    participant Enrich as CMDB enrichment
    participant Reconcile as Finding reconciliation
    participant DB as PostgreSQL
    Admin->>API: Upload report and report date
    API->>Store: Validate and save original file
    API->>Stage: Parse and persist rows in bounded batches
    Stage->>DB: Import batch, stage rows, progress and diagnostics
    alt Partial report
        Stage-->>Admin: STAGED_PARTIAL; current findings unchanged
    else Complete report
        Stage->>Enrich: Match rows to pinned CMDB dataset versions
        Enrich->>DB: Persist enrichment results in batches
        Enrich->>Reconcile: Reconcile identities and lifecycle
        Reconcile->>DB: Persist finding snapshots, presence, events and counters
        DB-->>API: Commit completed report
        API-->>Admin: Import history and final status
    end
```

The implemented stages are **VALIDATING**, **STAGING**, **ENRICHING**, and **RECONCILING**. Parsing/staging and enrichment are bounded and use batched persistence. Enrichment records which CMDB versions were used, including server/network/GCP inventory, application inventory, and owner email mapping. It uses run-scoped lookup memoization and batch candidate loading.

The API returns a RECEIVED batch with HTTP 202. Each client polls the batch ID and stops automatic polling at a decision, pause or terminal state. The import and export schedulers each use their own PostgreSQL advisory lock. The export worker skips jobs for busy sections. Owner provisioning participates in the publication transaction. On failure, the previous report stays active and the administrator can retry from the reconciliation checkpoint. Committed enrichments expose read-only history because publication releases the staged input rows. Version checks and section locks coordinate admission, review decisions and publication. Independent finding edits take shared section locks and lock the rows they modify. An abandoned parsing or enrichment job can rebuild unpublished staging from its retained file after 15 minutes.

For a multi-part report date, partial files are staged without changing active findings. A complete upload combines eligible staged partials and runs enrichment/reconciliation once. The final file takes precedence for duplicate identities across files. See the [multi-part upload runbook](vapt-management-web-service/docs/runbooks/multipart-report-uploads.md).

V14 adds private candidate tables and one previous finding generation per section. Reconciliation commits each chunk with its checkpoint and uses a run ID index for lookup. A single publication transaction validates the predecessor, saves the previous findings, applies candidate findings and history, links lineage, consumes the staged partials and activates the batch. Rollback restores those findings and the previous active batch. New identities are withdrawn and the report history views omit the rolled-back batch. Notes, remediation actions and audit records remain stored.

## 6. Read and workflow paths

- Dashboard summary queries aggregate open findings and lifecycle/remediation counts in SQL. A bounded in-memory cache uses report, normalized filters, and authorization identity in its key; write and scope changes invalidate relevant cache entries.
- Reconciliation trend and selected-snapshot comparisons are separate reads from current dashboard aggregates. The report dashboard can load summary and reconciliation data independently.
- Data pages use server-side paging, filtering, sorting, JDBC projections, and batched retrieval of latest remediation/comment metadata.
- The Comments view is a paged IP → Application → AppTag pivot. It shows risk counts, latest comment details, and remediation summaries. Bulk comment/remediation actions are applied to the selected group and preserve individual finding history.
- Finding comments use a version and idempotency key. Only the author can edit; authors and administrators can delete. Remediation writes lock the finding while checking the client's expected action ID. RCA review is a conditional update from PENDING and active submissions are unique per reopen event.
- The XLSX job uses a repeatable-read PostgreSQL cursor and bounded-memory workbook writer. The Data selection applies the user's current scope and optional filters. Large results span multiple Data sheets. Progress and cancellation use separate transactions. Completed files expire after 24 hours.
- Bulk confirmation passes the same filters as the preview and checks the selected IDs, last-seen batches and latest action IDs again while locking the findings. AppSec uses a finding ID for comments and requires a note in the remediation transaction.
- Date coverage groups eligible open findings by normalized owner email and application. Missing dates, overdue dates and pending false-positive reviews are separate counts. A reopened finding requires a fresh date. Executive summaries report which sections loaded and distinguish unavailable and empty history.
- Admins and executives export one combined PowerPoint deck from Executive Summary.
- Important writes are audited. Logs include correlation IDs and operation/stage timings without intending to log report row payloads.

Login attempts lock the account row while checking/updating the failed-attempt counter. Expected authentication failures commit their counter and audit updates before the 401/423 response. The legacy group-comments route uses the same current-finding authorization predicate as the scoped comments route and excludes deleted comments.

## 7. API surface overview

All business API routes are under `/api` and require an authenticated session unless explicitly noted.

| API family | Examples | Access |
| --- | --- | --- |
| Authentication | `/api/auth/login`, `/me`, `/logout`, `/csrf`, `/activate`, `/password` | Public login/activation or authenticated session as appropriate |
| Report dashboard and data | `/api/reports/{type}/dashboard/summary`, `/dashboard/full`, `/dashboard/reconciliation`, `/data` | ADMIN/USER/EXECUTIVE for dashboard; ADMIN/USER for data |
| Comments and remediation | `/api/reports/{type}/comments/**`, `/api/findings/{id}/remediation` | ADMIN/USER |
| Imports | `/api/reports/{type}/imports/**` | ADMIN |
| Excel | `/api/reports/{type}/exports/xlsx`, `/xlsx/jobs/**` | ADMIN and scoped USER |
| PowerPoint | Executive Summary | ADMIN and EXECUTIVE |
| User and scope management | `/api/admin/users/**` | ADMIN |
| CMDB | `/api/admin/cmdb/**` | ADMIN |
| Audit and archival | `/api/admin/audit/events`, `/api/admin/archives/**` | ADMIN |
| Health and metrics | `/actuator/health`, `/actuator/info`, `/actuator/metrics` | Health/info exposed; metrics subject to security configuration |

The controller annotations are the authoritative source for endpoint access. This table is a navigation aid, not a substitute for reviewing the controller when an API changes.

## 8. Frontend structure

```text
vapt-management-web-app/src/
  api/                  HTTP client, response handling, API path helpers
  components/layout/    authenticated shell and navigation
  features/
    auth/               login, activation, password change
    reports/            report dashboards, pivots, data, exports, import progress
    cmdb/               administrator CMDB dataset workflows
    user/               administrator user and scope management
  shared/               reusable formatting and UI helpers
  index.css             global design system and layout rules
```

Vite builds the SPA, type-checks TypeScript, splits chart code into lazy-loaded chunks, and copies the build into Spring's static resources. The dev server proxies API and Actuator requests to `localhost:8080`.

## 9. Database and deployment

Spring defaults to `dev`. The [Windows launcher](start-vapt.ps1) selects the Maven and runtime profiles together. See [database setup](POSTGRESQL-SETUP.md) for per-machine settings. The `dev` Maven profile supplies the embedded PostgreSQL runtime dependency, and the Spring `dev` profile starts it at `vapt-management-web-service/data/embedded-postgres-data`. Automated tests use a separate embedded database location under `vapt-management-web-service/target`. The `postgresql` profile connects to an externally managed PostgreSQL database using `VAPT_DB_URL`, `VAPT_DB_USERNAME`, and `VAPT_DB_PASSWORD`. The `prod` profile imports the PostgreSQL settings and enables secure, HTTP-only, same-site session cookies and forwarded-header support.

Flyway's active migration location is `classpath:db/migration/postgresql`; the current source chain is V1–V27. V12 adds comment versions/idempotency keys and export heartbeat/expiry fields. This is a fresh-schema baseline and not a conversion from the former V1–V23 database design. Existing legacy data needs a separately planned conversion. V13 adds shared sessions and V14 adds report publication support. V15 removes unused indexes from private publication tables. V16 stores finding associations separately from wide enrichment evidence and retains the previous lineage SELECT interface.

For internal production deployment:

1. Build and serve frontend assets from the application or a same-origin internal web tier.
2. Provide an organisation-managed PostgreSQL database, database credentials, TLS, backups, and a tested restore process.
3. Store the initial admin secret, database credentials, and allowed-domain settings in an approved secret store.
4. Set file upload storage on protected persistent storage outside the web root; restrict filesystem access and include it in backup/retention procedures.
5. Configure the reverse proxy for HTTPS; the production profile expects secure cookies and forwarded headers.
6. Keep uploaded files, exports, and templates on protected persistent storage. Run one application instance until sessions, cache invalidation, and worker coordination use shared infrastructure.
7. Schedule PostgreSQL backups and perform a restore drill on a separate database.
8. Configure database pool, JVM heap, thread, upload-size, import-concurrency, and archival settings for the target environment.

No external cloud service, hosted identity provider, telemetry service, or CDN is required at runtime.

## 10. Operational settings

| Variable | Default / purpose |
| --- | --- |
| `VAPT_ADMIN_INITIAL_PASSWORD` | Required only when the bootstrap admin does not yet exist. |
| `VAPT_ALLOWED_EMAIL_DOMAIN` | `transunion.com`. |
| `VAPT_DB_URL`, `VAPT_DB_USERNAME`, `VAPT_DB_PASSWORD` | External PostgreSQL profile connection. |
| `VAPT_FLYWAY_TARGET` | `latest`; migration target override. |
| `VAPT_MAX_UPLOAD_SIZE` | `1073741824B` (1 GiB). |
| `VAPT_STORAGE_ROOT` | `./data/storage/uploads`. |
| `VAPT_EXPORT_STORAGE_ROOT` | `./data/storage/exports`; completed XLSX files are retained for 24 hours. |
| `VAPT_PPTX_TEMPLATE` | Optional executive template path. |
| `VAPT_SCHEDULER_THREADS` | `4`; scheduled worker thread pool. |
| `VAPT_ENRICHMENT_CHUNK_SIZE` | `2000` rows per enrichment chunk. |
| `VAPT_RECONCILIATION_BATCH_SIZE` | `250` rows by default; the dev profile uses `1000`. |
| `VAPT_PERFORMANCE_*` | Enables timing and sets enrichment/dashboard/data/comments warning thresholds. |
| `VAPT_ARCHIVAL_ENABLED`, `VAPT_ARCHIVAL_RETENTION_DAYS`, `VAPT_ARCHIVAL_CRON` | Archival enablement, retention, and schedule. |

Review `application.yml`, `application-dev.yml`, `application-postgresql.yml`, and the linked runbooks for the complete configuration.

## 11. Performance and validation status

The implementation contains bounded data projections, SQL aggregation, dashboard caching, paged comment hierarchy reads, batched staging/enrichment/reconciliation writes, and lazy chart loading. These are implementation facts, not proof that production targets have been met.

A reviewed 150,000-row Internal VA log run completed successfully but took about 14m49s; reconciliation dominated at about 13m30s. A first report still needs baseline finding/history creation even though it has no prior snapshot to compare. A baseline-only write path now skips previous-finding and remediation-action lookups, but its improvement has not been measured. Dashboard and API latency also require representative database and deployment measurements.

Use [vapt-management-web-service/docs/performance-validation.md](vapt-management-web-service/docs/performance-validation.md) for the validation plan. PostgreSQL profile behavior, V12 migration application, representative throughput, proxy configuration, backup/restore, and production load remain deployment validation items.

## 12. Related documents

- [README.md](README.md) — local setup and product overview
- [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md) — database setup and migration safety
- [HANDOFF.md](HANDOFF.md) — current implementation status and limitations
- [BUGS.md](BUGS.md) — current issue and validation tracker
- [Multi-part report upload runbook](vapt-management-web-service/docs/runbooks/multipart-report-uploads.md)
- [Finding archival runbook](vapt-management-web-service/docs/runbooks/finding-archival.md)
- [Performance validation guide](vapt-management-web-service/docs/performance-validation.md)
