# VAPT Management – Implementation Progress

Updated: 2026-12-10 (current status addendum; chronological entries retain their original dates)

## Current implementation status — 2026-12-10

This file preserves the chronological implementation record below; older phase notes are historical and may describe an earlier schema, incomplete slice, or superseded reconciliation policy. Current policy: uploads explicitly declare full vs partial (default partial); only full reports auto-resolve absent prior identities. The chart is one point per upload, not monthly aggregation. For current decisions, see `HANDOFF.md` and `BUGS.md`.

- Current-schema Flyway V1–V4 migrations exist separately for H2 and PostgreSQL. They do not continue the earlier V1–V23 schema chain. PostgreSQL application-level migration/runtime validation remains pending.
- Enrichment uses incremental run-scoped caching, batched CMDB record loads, and JDBC batch writes. Full-cache priming is not part of the active path.
- Workspace and history reads use bounded JDBC projections; comment hierarchy reads are paginated. Dashboard filters are normalized and shared by dashboard aggregations.
- The chart shows accepted rows upload-to-upload, one point per committed file, and is distinct from current finding totals. It is not grouped by month.
- Count review of `logs/vapt-application.log`: a 510-row Internal VA upload reconciled 480 carried + 30 new identities and 20 prior identities absent from that file. Those 20 resolve only if the upload is declared full; if it is filtered partial, they remain unchanged. Dashboard compliance is source data, not calculated SLA; the UI says “Source compliance status.”
- Uploads provide a full-report checkbox and default to partial. Reconciliation only auto-closes absent prior UIDs/Record Ids for a declared full report. Partial files are excluded from four-snapshot comparison. Multiple partial files are separate imports today; a logical report-set/finalize workflow remains a recommended follow-up.
- A 500-row CSV in the supplied log took 8.72 seconds overall; enrichment and reconciliation were about 0.71 seconds each. The 7.07-second parser timer also included staging callbacks, and the STAGING stage timer omitted most of that work. Instrumentation now separates parser work, row-callback time, row preparation, and JDBC batch time, and keeps the complete STAGING interval. There is no measured basis yet to promise 3–5 minutes for large datasets.
- Report upload defaults now align at 750,000,000 bytes (750 MB) in multipart and local storage (760,000,000-byte request envelope); the upload dialog displays 750 MB. Import history already had a generic resume action for `RECONCILING` across report types; it now shows its running state and disables repeat clicks. After a hard process stop, atomic reconciliation rolls back and retry replays from the durable initial checkpoint.
- Follow-up timing review: the attached log has no 600-row import. The 500-row run spent 3.14 s in SERVER_MATCH (3.85 s total enrichment), compared with 0.64 s SERVER_MATCH (1.25 s enrichment) for 510 rows. CMDB lookup indexes were being built lazily during the first report import. Index construction now runs before CMDB activation and records duration/row count, removing that cold-start work from subsequent report uploads. No backend compile or tests were run because Maven is unavailable and the user will test after implementation.
- Report-specific archive tables and combined read views exist. Retention now uses correlated `NOT EXISTS` to protect RCA-linked events without nullable `NOT IN` behavior.
- Failed XLSX/PPTX export-audit writes and failed enrichment-status fallbacks now emit structured errors instead of disappearing into empty catch blocks. The CSRF bootstrap is bounded and abortable; dashboard requests are cancelled on filter changes/unmount.
- Static logic review confirmed two open design gaps: failed ingestion/enrichment has no retry route, and reconciliation holds one transaction for up to two hours, so its per-chunk progress is not durable until the full operation commits. Review before changing transaction boundaries because current reads could expose partial findings if chunks committed independently.
- Reconciliation checkpoint decoding now emits a structured error when stored JSON is malformed; semantic checkpoint invariants are still not validated.
- A 50k/500k benchmark, archive execution check, and live PostgreSQL run were not performed in this documentation pass.

## UI Redesign Workstream (TransUnion CIBIL–inspired Enterprise Theme) — 2026-11-30

### Implemented
- **Design Tokens & Offline Typography (`vapt-management-web-app/src/styles/tokens.css`, `vapt-management-web-app/src/index.css`):**
  - Defined reusable tokens for surface/canvas colors (`#f5f7fa`, `#ffffff`, `#f8fafc`), deep navy text/header (`#0a2240`, `#0f2537`), teal-blue primary accents (`#007aa3`, `#00a6ca`), and selective yellow highlights (`#fcd800`), plus spacing, radii, shadows, and accessible `:focus-visible` rings.
  - Standardized offline-only system sans-serif (`Segoe UI Variable` / `Segoe UI` / system stack) and monospace (`Cascadia Mono` / `Consolas` / system mono) font tokens with zero external font/CDN dependencies.
- **Application Shell & Auth (`vapt-management-web-app/src/components/layout/Shell.tsx`, `vapt-management-web-app/src/features/auth/LoginForm.tsx`):**
  - Replaced inline shell and login styles with semantic CSS classes, refined header hierarchy, and added a responsive mobile/tablet navigation drawer (`<= 900px`) with backdrop and auto-close on navigation.
  - Preserved all existing route/URL state (`section`, `tab`, `popstate`), CSRF bootstrap, `/actuator/health`, `/api/auth/me`, `/api/auth/logout`, `ChangePasswordDialog`, and `ActivateAccountPage`.
- **Dashboards & Feature Pages (`vapt-management-web-app/src/features/reports/ReportDashboard.tsx`, `vapt-management-web-app/src/features/cmdb/CmdbManagementPage.tsx`):**
  - Applied coordinated TransUnion-inspired ECharts palette, tooltips, axis styling, and rounded bar styling to `ReportDashboard.tsx` while preserving all filters, 4-snapshot reconciliation, and charts.
  - Standardized `CmdbManagementPage.tsx` with `.report-page`, `.report-page-heading`, `.cmdb-grid`, `.cmdb-card`, and `.cmdb-mapping-grid` classes while preserving all upload, worksheet/column mapping, preview, and activation workflows.

### Validation
- `npm.cmd run build` (`tsc && vite build && node ./scripts/sync-backend-static.mjs`): **Passed** (exit code 0, 621 modules transformed, synced to `vapt-management-web-service/src/main/resources/static/`).
- `node --experimental-strip-types --test tests/*.test.ts`: **Passed** (7/7 tests passed).
- **Remaining / Unverified:** Live browser visual and interactive UAT against a running backend server (Dashboard charts, Comments drill-down, Data table filters/scroll, CMDB mapping, Admin user scopes, and responsive breakpoints) remains pending because Maven/backend server execution is unavailable in this environment.

## Migration safety and acceptance gates — 2026-11-29

### Evidence recorded

- Active H2 Flyway location: `classpath:db/migration` from `application.yml`; default profile is `dev` and its datasource URL is `jdbc:h2:file:./data/vaptdb;DB_CLOSE_DELAY=-1`.
- Active PostgreSQL Flyway location: `classpath:db/migration-postgresql` from `application-postgresql.yml` (also imported by `prod`).
- The existing workspace H2 file was inspected through a temporary read-only copy. Its Flyway history contains successful V1–V16 only; the source H2 file was not opened by the application or modified for this check.
- Before this checkpoint, Flyway would automatically apply V17 at startup because it was in each active location and no target was configured. Both V17 scripts have now been made schema-only; their unbounded `INSERT … SELECT` copies are removed.
- `application.yml` now defaults Flyway's target to V16 (`VAPT_FLYWAY_TARGET` is the explicit override). This is a startup migration barrier, not proof the current application can start against the V16 schema. Do not override it on a valuable database until Phase 1–5 gates are accepted.
- Added parallel V19 progress-table migrations. The operator-invoked `ObservationBackfillService` commits at most 1,000 UUID-keyset rows per transaction, persists its cursor and attempt/status/timestamp counters with each chunk, records a generic failure code in a separate recovery transaction, resumes from the last committed cursor, and scans all legacy columns for row-level equality plus missing/extra rows. Re-running a completed copy starts a fresh missing-row scan; verification failures resume from their last committed page. Flyway/startup does not invoke the service. The legacy `finding_observation` table is not dropped or modified by this backfill.
- Added `ObservationMigrationSafetyTest` regression checks for schema-only V17 scripts, dialect alignment, the default V16 target, and matching V19 progress-table definitions. The test was not executed because Maven is unavailable; it does not replace database-backed backfill/resume/parity testing.
- Test profile targets V19 so disposable integration-test databases can build the schema-only new tables and progress ledger; this must not be copied to dev or used with the valuable H2 database.

### Gates still open (not source-inspection completions)

- Phases 1–4 backend integration suite is still unexecuted because Maven and wrapper scripts are unavailable. Remaining browser UAT includes AppTag/finding navigation, refresh/history, risk-count return, filter isolation, URL scope tampering, and full Data-table laptop/scroll behavior.
- Developer-reported Hibernate ApplicationContext failure around `FindingObservation.finding` / `@BatchSize` has not been reproduced or cleared. The current association has no attribute-level `@BatchSize`; the entity-level annotations alone do not prove successful startup.
- Phase 5 H2 and real PostgreSQL compatibility remain unverified for this current checkpoint. The H2 history inspection was metadata-only on a temporary copy. No current application startup or PostgreSQL server migration was run.
- Phase 6 remains gated: no V17/V18/V19 migration has been executed, no backfill has run, no row parity is established, and current repository routing has not been accepted as a safe cutover. Keep the legacy table intact.
- No Maven, application, Flyway migration, real PostgreSQL, or browser acceptance check was run for this checkpoint. Static PowerShell checks confirmed V17 dialect alignment/no INSERT and identical V19 scripts; `git diff --check` returned exit code 0 with existing line-ending warnings.

### Exact next actions

1. On a disposable copy/database, restore Maven/wrapper availability and run the full backend suite. Fix or reproduce the reported Hibernate mapping/ApplicationContext failure; record the exact command/result.
2. Complete and record remaining Phase 1–4 browser and scoped-user UAT. Do not infer these results from source inspection.
3. Validate current V1–V19 PostgreSQL migrations and JPA schema using a disposable real PostgreSQL database; separately validate current V1–V19 H2 migrations using a disposable H2 file. Confirm the intended dev workflow before changing the V16 default target.
4. Only after Phases 1–5 pass, rehearse V17–V19 on a cloned database: take backup, quiesce ingestion/writes to the legacy observation table for a stable copy-and-verify window, run bounded backfill for all sections, inspect durable progress, deliberately interrupt/restart, execute row-level parity, retain `finding_observation`, and review query/runtime/lock impact.
5. Require explicit acceptance of full parity and recovery evidence before enabling/accepting the six-table read/write cutover. Do not drop the legacy table until rollback is no longer required and a separate destructive-cleanup gate passes.

## Current checkpoint

### Phase 0 – Repository baseline and safety

- [x] Opened the latest source archive and confirmed that it contains the backend, frontend, and master implementation plan.
- [x] Preserved the supplied archive; changes are being made in this extracted working copy.
- [x] Recorded baseline findings in `BASELINE-STATUS.md`.
- [ ] Full backend test run: pending because Maven and the Maven wrapper are unavailable in this environment.
- [x] Frontend TypeScript check and Vite production bundle completed in this environment.
- [ ] `npm run build` final backend-static sync remains unverified; it deletes/replaces pre-existing changed static assets, so the script was not run.
- [x] Developer manually confirmed H2 development-profile startup and Flyway V16 before the Data batch-fetch change.
- [ ] Reconfirm H2 startup after the BatchSize mapping correction; the developer reported that the prior attribute-level annotation placement prevented ApplicationContext startup.

### Phase 1 – Comments, remediation and Data UI (implementation complete; validation pending)

Implemented in this checkpoint:

- Added paginated IP and application hierarchy endpoints for the Comments view.
- Enforced report-section access and user IP/application scope in both hierarchy queries.
- Added finding-specific comment retrieval, with finding authorization and current report-context validation before returning comments.
- Changed the Comments screen from a flat IP/Application/AppTag listing to IP → Application → AppTag pivot → individual findings.
- Kept Data filters and Comments navigation state in separate URL parameter namespaces; browser back/forward restores the route context.
- Kept AppSec Comments unavailable in the UI and disallowed the new hierarchy endpoints for AppSec.
- Kept pivot risk counts based on distinct finding IDs; added integration-test assertions for the new hierarchy and finding-bound comment read/write.

Additional implementation in this checkpoint:

- Added finding-level comment edit (`PUT`), soft-delete (`DELETE`), and revision-history (`GET`) endpoints.
- Added Flyway V14 with `updated_at` / `deleted` fields and an append-only revision table.
- Comment revisions capture revision number, CREATED / EDITED / DELETED event, text snapshot, authenticated actor ID, and UTC timestamp.
- The active finding-comments endpoint excludes soft-deleted comments; the history endpoint remains available for deleted comments.
- Legacy group comments are not mass-migrated or exposed to the finding-level edit/delete workflow.
- Added integration-test assertions for create → edit → inspect history → soft-delete → verify active list is empty and deletion remains in history.

Source inspection confirms the pivot preview/empty state, actor display-name resolution, remediation workflow, and spreadsheet-style Data table are present. See the Phase 1 acceptance results below.

### Remediation picker correction — 2026-11-29

- Replaced the remediation action dropdown with an explicit single-selection radio picker for `FALSE_POSITIVE_RAISED`, `FALSE_POSITIVE_APPROVED`, `REMEDIATED`, and `REMEDIATION_DATE`; approval remains ADMIN-only.
- Removed the unapproved remediation owner/name from frontend state, UI, POST payload, request/response DTOs, finding Data DTO, persistence entity behavior, and audit details.
- Kept action history append-only and finding-specific. The authenticated actor ID and server timestamp remain recorded; history now includes a resolved actor display name and the selected remediation date where applicable.
- `REMEDIATION_DATE` still requires a date; other actions omit the date from the request.
- No Flyway migration was created or changed. Existing V15 schema column, if already applied, remains unused; no destructive schema operation was performed.
- Added backend integration assertions for owner-free API/Data responses, actor/time, and readable remediation history. Added dependency-free frontend tests for the four choices, ADMIN visibility and date validation.
- Executed the frontend Node suite with the remediation tests: 7 passed, 0 failed. `npx tsc --noEmit` passed. `npx vite build` passed with the existing large-chunk warning.
- Attempted the targeted backend integration test; it could not start because `mvn` is not installed and wrapper scripts are absent in the preserved worktree. Backend integration assertions therefore remain unverified.
- `git diff --check` passed. No migration file was modified and no existing work was reset or committed.

### Report-section isolation and Comments row preview — 2026-11-29

- Fixed sidebar navigation to create a clean per-section URL and reset the report page to Dashboard. Each report section now remounts its page state; browser Back/Forward follows the section-specific URLs. This clears stale Comments context, notices, selected findings and dialogs when switching report sections.
- Confirmed the active Data row query and Comments hierarchy queries already constrain results by report-section ID. Added an integration regression case using the same UID in Wiz and Internal VA to check that comment/remediation state stays with its section-specific finding.
- Added latest active finding comment text, resolved actor name and created timestamp to each bounded Data page response, using a batch query for that page. The individual findings table now displays that comment and metadata inline, with Add comment / View-edit comments actions. Remediation action and selected date are shown in the same row.
- Comment create/edit/delete now refreshes the inline preview.
- Added backend integration assertions for inline comment metadata and cross-section isolation. Backend execution remains pending because Maven is unavailable.
- Frontend tests: 7 passed, 0 failed. `npx tsc --noEmit`: passed. `npx vite build`: passed with the large-chunk warning. `git diff --check`: passed.
- Manual browser verification remains required for switching report sections, browser history, visible comments/metadata, and remediation refresh behavior.

### Pivot comment CLOB and remediation summary — 2026-11-29

- Corrected the pivot preview mapper to read JDBC `Clob` values through the JDBC API instead of exposing `Clob.toString()` locator text such as `clob3: ...`.
- Added a page-batched, section- and scope-filtered query for current per-finding remediation actions and dates, then summarized counts (including not-started findings) on each AppTag pivot row.
- The pivot Remediation cell now displays the current action/date summary and links to the individual findings for editing.
- Added backend integration assertions for edited preview text and mixed remediation summaries. Backend assertions remain unverified because Maven is unavailable; no migration was modified.
- Frontend Node tests: 7 passed, 0 failed. `npx tsc --noEmit`: passed. `npx vite build`: passed with the large-chunk warning. `git diff --check`: passed.
- Targeted backend integration assertions were added but cannot run here because Maven and the wrapper scripts are unavailable.

### Phase 1 acceptance checkpoint — 2026-11-29

Developer manual verification:

- [x] Comments IP → Application navigation manually tested and confirmed working by the developer.
- [ ] AppTag/finding navigation, refresh at each level, browser Back/Forward, risk-count drill-down/return, and scoped-user URL tampering remain unverified.

Static inspection:

- Comments routing starts at the IP list when no `cIp` is present and uses `cIp`, `cApplication`, `cAppTag`, and `cPage` for its independent navigation state.
- Comments/Data filters use separate URL prefixes (`d_` in Comments and unprefixed in Data). Risk-count drill-down uses `pushState` and preserves the current Comments route so browser history can return to it.
- Comments hierarchy, pivot, finding Data rows, and finding comment endpoints apply user-scope checks on the server. Out-of-scope finding IDs return not found.
- Data filters and page selection are passed to the API. The repository applies them in SQL; sort fields are allowlisted and the SQL order ends in unique `o.id asc`. The row and count queries share the same filters and scope predicate.
- Data and finding-list requests use pages of 25; no client-side full-dataset aggregation is used for these views.
- The approved Internal (26), general VA/PT (25), and AppSec (9) columns are centralized in one frontend definition and match the report-output specification order.
- The Data table is horizontally scrollable with sticky headers, wraps long text, and aligns/widens dates, numeric/risk, IP/identifier, and owner/email columns by type. Laptop viewport and scroll behavior still need visual UAT.
- Data DTO conversion dereferences lazy Finding and ReportImportRecord associations; Hibernate batch size 100 is configured on the target entity types. An initial attribute-level placement caused ApplicationContext startup failure and was removed; the entity-level mapping is not yet startup-verified. A query-count integration assertion is also unexecuted.

Automated checks:

- Added built-in Node tests for initial Comments state, IP/application/AppTag restoration, URL round-trips, Comments/Data filter isolation, stale-section/AppSec rejection, and exact output column lists/counts across report types.
- Executed `node --experimental-strip-types --test tests/reportRouteState.test.ts tests/reportColumns.test.ts`: 5 passed, 0 failed.
- Executed `npx tsc --noEmit`: passed.
- Executed `npx vite build`: passed; Vite reported the minified JavaScript chunk is larger than 500 kB.
- Added H2 integration assertions for tied-sort page continuity, no duplicate/missing IDs, repeatable page order, filtered totals, invalid sort rejection, empty/out-of-scope Data requests, scope-filtered Comments hierarchy, out-of-scope finding comment access, and a bounded statement count for a three-row page. These backend tests were not executable because Maven is unavailable.
- The complete `npm run build` wrapper was not run because its static-sync step deletes/replaces the existing changed backend static asset directory. TypeScript and Vite production build were run independently.

Manual acceptance still required: remaining Comments routes/history/authorization and Data table visual behavior. Suggested steps:

1. Sign in as a scoped non-admin. Continue from the working IP → Application transition, select an AppTag and individual finding, then refresh and confirm the finding context returns.
2. Use browser Back/Forward across application → pivot → findings and confirm each breadcrumb and data page restores.
3. From the pivot, click a non-zero risk count. Confirm Data shows the matching report/IP/application/AppTag/risk. Return with browser Back and confirm the same Comments pivot; repeat by switching to the Comments tab.
4. Apply Data filters, switch to Comments, and confirm they do not narrow the IP/application lists. Switch back to Data and confirm its filters are restored.
5. While signed in as that non-admin, edit `cIp`, `cApplication`, and `cAppTag` to out-of-scope values and refresh. Confirm no unauthorized records appear. Try an out-of-scope finding comments URL and confirm it returns not found.
6. At a normal laptop viewport, inspect each report type's full column set, scroll horizontally and vertically, and confirm headers/cells remain aligned, sticky headers work, and long values wrap.

Do not begin the six-table observation migration until the backend tests and manual acceptance gates pass.

## Milestone 2 — PostgreSQL compatibility foundation (implementation in progress)

Implemented in the current working copy:

- Added an explicit `postgresql` Spring profile with required `VAPT_DB_URL`, `VAPT_DB_USERNAME`, and `VAPT_DB_PASSWORD` settings.
- Changed the `prod` profile to import the PostgreSQL datasource configuration; there is no H2 fallback in production configuration.
- Added the PostgreSQL Flyway database module to the Maven dependencies.
- Added a PostgreSQL-specific migration history for V1–V16. These migrations preserve the existing version/order while using `TEXT` instead of `CLOB`.
- Left the original H2 migration history untouched to protect existing H2 schema-history checksums.
- Updated JPA large-text column declarations to `TEXT`.
- Added `POSTGRESQL-SETUP.md` with environment setup and migration validation steps.
- Added `vapt-management-web-service/scripts/verify-postgresql-migrations.py` to detect drift between H2 and PostgreSQL migration copies.
- Updated the production H2-console test to explicitly override the datasource driver and credentials when it intentionally boots `prod` against an in-memory H2 test database.

Validation performed in this environment:

- PostgreSQL migration-copy verifier: passed for all 15 migrations.
- Source scan: no remaining `CLOB` column definitions in JPA entities or PostgreSQL SQL migrations. The remaining `java.sql.Clob` handling in `CmdbLookupResolver` is a JDBC runtime compatibility branch, not a schema declaration.
- Full Maven compile/tests and actual PostgreSQL migration execution are not available in this environment because Maven, PostgreSQL client/server and Docker are not installed here.
- The user confirmed that the previous checkpoint compiled and ran successfully on their machine. The current PostgreSQL changes still need local build and real PostgreSQL verification.

## Remaining work

1. Validate the current checkpoint with Maven and a real empty PostgreSQL database.
2. Verify an existing H2 database still starts with unchanged migration checksums and existing data.
3. Add PostgreSQL-backed integration tests for repositories, imports, comments, remediation, authorization and reconciliation.
4. Phase 6 implementation is now in progress at the user's direction. The Phase 1/2 acceptance gates remain unresolved; no V17 migration or backfill has been executed in this environment.

Do not mark Milestone 1 complete until the backend integration suite and remaining manual UI acceptance have run and been recorded. Do not start the six-table observation migration before those acceptance gates pass.

## Phase 6 — Six physical observation tables (implementation in progress)

Current source inspection:

- The canonical section registry maps all six report section IDs to fixed dedicated table names.
- H2 and PostgreSQL V17 DDL files create the six tables. The former automatic copies were removed from both scripts in the migration safety checkpoint above; the scripts are schema-only. Neither has been executed or validated against a database here.
- PostgreSQL V17 initially declared large-text columns as `CLOB`; corrected them to `TEXT`. A static content comparison confirmed the PostgreSQL V17 script matches the H2 V17 script after the expected `CLOB` → `TEXT` conversion. Neither script has been executed.
- Ingestion/reconciliation writes and Data, dashboard, Comments hierarchy, history and report reconciliation reads route through `SectionObservationRepository`.
- The legacy `finding_observation` entity/repository and compatibility queries remain in the codebase; no table has been dropped.
- The initial backfill description from this checkpoint is superseded by the migration safety checkpoint above: the service now persists per-section cursors/status and compares all observation columns in bounded pages, including missing and extra rows.
- Latest-observation lookups now use observation UUID as a unique tie-breaker when timestamps match, preventing duplicate “latest” rows from breaking downstream maps.
- Found and fixed a remaining export path that still queried active comments through the legacy observation mapping; report comment export now uses section-routed observations and retains existing filters/scope.
- Fixed a stale unit-test constructor mock and removed stale imports left by the partial repository cutover.
- Added registry tests for all six canonical mappings and rejection of unknown section strings.

Validation status for this continuation:

- Backend tests, including the new registry test, remain unexecuted because Maven is unavailable and wrapper files are absent/deleted in the existing worktree.
- Re-ran frontend route/column tests: 5 passed, 0 failed; `npx tsc --noEmit`: passed; `npx vite build`: passed with the existing >500 kB chunk warning. This continuation made no frontend changes.
- `git diff --check`: passed with only existing line-ending normalization warnings. The PostgreSQL migration verifier could not run because the `python.exe` Windows Store launcher was inaccessible in this environment.
- V17 has not been run. Phase 1–5 acceptance criteria are still pending, and database cutover/backfill parity is not accepted.

Next Phase 6 tasks: test both dialect schemas and the restart/failure/parity behavior against disposable H2 and PostgreSQL databases after Phase 1–5 acceptance; keep the legacy table until parity and rollback evidence are approved.

## Phase 7 — Weekly reconciliation and four-snapshot comparison (implementation started)

Implemented in this continuation:

- First-ever committed report snapshots now classify valid findings as `BASELINE`; later first-seen identities remain `NEW`. Baseline row totals are persisted separately on reconciliation runs and included in reconciliation stage audit details.
- H2 and PostgreSQL V18 migrations add the baseline counter and allow `BASELINE` classifications on the legacy observation table, six dedicated observation tables, and finding events.
- Historical integration coverage asserted complete/partial behavior and administrator-confirmed closure. The manual-review rule is superseded by automatic closure for full reports; partial reports continue to leave absent identities unchanged. The user will update/run tests after implementation.
- Integration cleanup now clears all six physical observation tables, and those lifecycle assertions read via the section-routed repository.

Not yet implemented or verified:

- Reconciliation still runs in one long transaction and has no durable per-chunk cursor/checkpoint; failure recovery is not resumable.
- The dashboard has two comparison selectors and a four-point trend, but it does not yet select four snapshots for one comparison or show per-finding presence and field-level changes.
- The comparison service still collects identity sets in JVM memory; the planned bounded/server-side comparison remains outstanding.
- V18 and the backend integration suite have not been executed because Maven is unavailable. V18 depends on V17; do not apply either migration until the Phase 6 migration/backfill safety gate is satisfied.

Next Phase 7 task: make reconciliation chunk progress durable and restartable with short transactions, then replace the two-snapshot in-memory comparison with an ordered, same-section four-snapshot comparison and field-change view.

## Phase 8 — Performance and large-data verification (implementation started)

Added a dependency-free Windows PowerShell API baseline probe under `vapt-management-web-service/scripts/performance/`. It supports warmup and bounded iteration counts, multiple GET targets, optional bearer authentication through `VAPT_PERF_BEARER_TOKEN`, per-request status/latency/body-byte samples, aggregate mean and p50/p95/p99 latency, and optional before/after JVM process memory/CPU snapshots. It does not save query strings, tokens or response bodies. Generated results are ignored by Git.

Added a read-only PostgreSQL footprint and query-plan SQL script for the six observation tables. It reports table/index sizes and estimated live rows and emits a representative non-executing `EXPLAIN` plan. `EXPLAIN ANALYZE` is left commented because it executes the query.

Validation in this environment: PowerShell parser check passed for the probe; `git diff --check` passed. No API probe, synthetic dataset, database footprint query, PostgreSQL plan, ingestion throughput, concurrent workload, browser measurement, disk-growth measurement or 10K/100K/300K–400K scale run has been performed. Maven and PostgreSQL are unavailable here, and Phase 6/7 database acceptance gates remain open.

Next Phase 8 task: after Phase 6/7 and migration gates pass, prepare safe synthetic datasets at the planned scales, run the probe against consistent endpoints and filters, and collect PostgreSQL plans, ingestion throughput, resource and disk measurements on documented hardware.

## Phase 9 — Release hardening and second-laptop workflow (implementation started)

- Corrected the README setup instructions to name Java 21, Maven, Node 26/npm 11, use `npm ci`, and avoid the Maven wrapper commands because the wrapper files are deleted in this worktree.
- Added `SECOND-LAPTOP-SETUP.md` with fresh-clone steps, H2 and PostgreSQL setup pointers, coordinated database/upload backup and restore procedures, sensitive-data handling, and restore verification steps.
- Extended root ignore rules for PostgreSQL data directories and common database dump artifacts. Existing rules already cover local H2 files, app data/uploads, logs, IDE folders, `node_modules`, `target`, environment files and key stores.
- No backup or restore was executed. Fresh-clone builds, PostgreSQL restoration and cross-laptop data recovery remain unverified; this stage is a documented procedure, not a tested migration.

Next Phase 9 task: run the documented restore drill using a copied H2 database/upload directory and a disposable PostgreSQL database, then verify a fresh clone can build and start using only the documented prerequisites.

## Implementation checkpoint — 2026-11-30 (phases 5–9 strategy)

This checkpoint supersedes earlier “not yet implemented” statements above where implementation has since advanced. It does not convert unexecuted database, automated, or manual acceptance into verified results.

### Phase 5 — compatibility foundation

- H2 Flyway remains `classpath:db/migration`; PostgreSQL remains isolated at `classpath:db/migration-postgresql`. `application-prod.yml` continues to require PostgreSQL environment configuration. H2 remains the local development database.
- The default Flyway target remains V16 to protect the known V1–V16 developer database. Newer migrations must only be run on disposable databases until the explicit migration gates are accepted.
- Paired H2/PostgreSQL V17–V23 scripts are present; V17 is schema-only. V19 tracks observation backfill, V20 extends lifecycle vocabulary, V21 tracks reconciliation checkpoints, V22 tracks version-specific CMDB lookup-index progress, and V23 stores exact enrichment-run lineage.
- Static migration checks passed for V17 schema-only/dialect normalization and V19–V23 script parity. Comparing all 23 migration pairs found only the expected V16 dialect syntax difference (`ALTER COLUMN ... CLOB` versus PostgreSQL `ALTER COLUMN ... TYPE TEXT`). No current application startup, H2 migration, PostgreSQL migration, or PostgreSQL integration test was executed. Phase 5 acceptance remains open; the previously reported Hibernate ApplicationContext error has not been reproduced or cleared.

### Phase 6 — six-table migration safety

- Bounded keyset copy and parity logic remains operator-invoked only. It stores per-section progress and verifies all observation columns and missing/extra rows in bounded queries. The migration runner requires both the `observation-backfill` profile and `VAPT_OBSERVATION_BACKFILL_ENABLED=true`.
- V23 adds exact enrichment-run lineage to the legacy and six section tables. Reconciliation assigns the completed run ID to source observations and preserves the most recent known ID for missing markers. Backfill/parity and four-snapshot history include the field. Historical observations remain null where their exact enrichment run cannot be proven.
- Storage routing has explicit `legacy`, `dual`, and `section` modes. `legacy` is the default; `dual` reads legacy while writing both; `section` reads the dedicated table while continuing mirrored writes. Switching from `section` to `dual` provides the source-level rollback path. This code has not been exercised on a database.
- Startup does not invoke the backfill. The V17 automatic full-table copies were removed. No migration/backfill/cutover was run against the developer H2 database; the legacy `finding_observation` remains present in schema and code.
- Schema, routing, and backfill behavior are implementation only. Disposable-database migration, interruption/restart, failure recovery, parity, and rollback rehearsals are outstanding. Phase 6 acceptance remains open.

### Phase 7 — reconciliation and four-snapshot comparison

- Reconciliation now persists source-row and missing-finding keyset cursors and counters. Each worker call handles at most one configured source or missing chunk (maximum 1,000 rows) in its own transaction. On failure the batch stays `RECONCILING`, staged rows and the prior active batch remain intact, and an ADMIN-only retry endpoint resumes the saved run.
- Historical implementation note (superseded): missing markers previously waited for administrator closure. Current policy automatically closes/resolves a prior open identity absent from the latest report; returned identities remain distinct and reappearing closed identities are `REOPENED`.
- The comparison API accepts exactly four distinct committed snapshots in chronological order from the same report section. SQL performs the scoped pivot/count/page work and returns bounded rows with source/enrichment values for field-history display. Comparison rows are ordered by stable identity; oversized requested pages are clamped to the final page.
- Found and fixed a missing `source_rows` CTE closing delimiter during static SQL review. Automated reconciliation tests were added/updated but not run because Maven and the wrapper are unavailable. SQL dialect/runtime behavior, failure-and-resume integration, concurrency and manual comparison UAT remain unverified. Phase 7 is implemented in source but not accepted.

### Phase 8 — performance implementation and evidence

- CSV/XLS/XLSX ingestion uses streaming/event parsing and bounded persistence chunks. Per-chunk CMDB target matching resolves distinct lookup keys in bulk; version-specific lookup indexes now have durable cursors and 250-record transactions. Reconciliation, observation persistence and dashboard aggregation use bounded/set-based operations. The Data/dashboard request path remains page/aggregate based rather than fetching all findings into the browser.
- Added `vapt-management-web-service/scripts/performance/generate-synthetic-report.ps1` for up to 400,000 synthetic rows, alongside the API latency probe and PostgreSQL footprint/EXPLAIN script. No generated file or benchmark result was added.
- No throughput, p95/p99, browser rendering, heap/GC, database footprint, EXPLAIN, contention or 10K/100K/300K–400K workload measurement has been run. Boundedness and SQL execution have not been demonstrated at scale; Phase 8 acceptance remains open.

### Phase 9 — release preparation

- Setup, environment, ignore, and paired database/upload backup/restore instructions remain documented in README, `POSTGRESQL-SETUP.md`, and `SECOND-LAPTOP-SETUP.md`. No secret or developer database was copied into fixtures.
- Fresh-clone build/start, backup/restore drill, GitHub safety review, and second-laptop verification remain outstanding. Phase 9 acceptance remains open.

### Checks for this checkpoint

- `npx tsc --noEmit` — passed.
- `node --experimental-strip-types --test tests/*.test.ts` — 7 passed, 0 failed (the first `.mjs` glob found zero tests and is not counted as a test run).
- `npx vite build` — passed; Vite reported the existing large JavaScript chunk warning (1,276 kB minified). The full `npm run build` static sync was not run because it replaces backend static assets that already have user changes.
- Synthetic report generator PowerShell parser and 3-row smoke check — passed; the temporary fixture was removed.
- Static PowerShell V17–V22 migration comparison — passed; V17 has no `INSERT`, and paired scripts are equal after the documented H2 CLOB to PostgreSQL TEXT normalization where applicable.
- `git diff --check` — exit code 0; Git emitted existing line-ending conversion warnings.
- Backend Maven tests, Flyway/database tests, application startup, PostgreSQL compatibility, performance measurements and browser UAT were not executed.

### Additional implementation — migration operations, workload bounds and release tools

- Added `OBSERVATION-CUTOVER-ROLLBACK.md`, the opt-in parity runner and V23 lineage migration. No migration/backfill/cutover was run.
- Added a per-instance concurrent import limit (default 2; configurable up to 16), a retryable 429 response at capacity, and configurable Tomcat thread/accept and Hikari pool bounds. These limits are safeguards only; they have not been tuned or measured.
- Added H2 and PostgreSQL paired backup/restore scripts with non-overwriting destination guards. H2 helpers require the backend-stopped switch; PostgreSQL backup requires the writes-stopped switch; PostgreSQL restore targets a newly created database. Only parser checks and fake-directory smoke tests are planned/allowed in this environment; real restore remains external acceptance.
- Phase 8 concurrency is now implemented in source but remains unverified. Phase 9 scripts exist but real database backup/restore remains unverified.

### Next exact actions

1. Restore Maven/wrapper availability and run the backend suite against disposable H2; reproduce/fix the ApplicationContext issue and exercise the newly added migrations and reconciliation/index resume behavior.
2. Run paired clean H2 and real PostgreSQL migration/repository suites using disposable databases only; keep the valuable H2 at V16 until approved.
3. Exercise reconciliation failure/retry, automatic resolution for identities absent from the latest report, four-snapshot field changes, and scope authorization with integration data.
4. Only after Phase 1–5 acceptance, rehearse V17–V19 copy, interruption/restart, parity and rollback on a clone; do not cut over the developer H2.
5. Generate synthetic report and CMDB fixtures, measure 10K/100K/300K–400K performance and PostgreSQL plans, then run the second-laptop and backup/restore drills.

## Detailed Phase 5–9 implementation completeness review — 2026-11-30

The labels below describe code presence only. Database, backend automated, browser, scale and restore acceptance require the final consolidated validation cycle unless evidence says otherwise.

| Plan criterion | Classification | Current evidence / gap |
| --- | --- | --- |
| P5: inspect every migration and entity type | Partially implemented | H2/PostgreSQL profiles and identified text-type corrections exist; complete migration/entity compatibility review against both engines is not recorded or executed. |
| P5: forward fixes/dialect DDL for all incompatibilities | Partially implemented | Paired migration tracks and V16 text correction exist. Full clean migration and ORM schema validation are unverified. |
| P5: PostgreSQL profile and integration test configuration | Implemented in source | Explicit PostgreSQL config and gated real-PostgreSQL integration class exist; no PostgreSQL server run. |
| P5: PostgreSQL migration/repository/filter/comment/remediation/activation tests | Partially implemented | One gated compatibility integration test covers representative import, query, comment and remediation paths; full planned behavior is not covered/executed. |
| P5: production env contract and no H2 fallback | Implemented in source | Required `VAPT_DB_URL`, username and password; fail-fast test exists. Runtime check is pending. |
| P5 exit: clean H2 and PG suites; H2 demo data readable | Requires external environment or final validation | No clean current-checkout migration/suite on either engine; no post-migration H2 data-read check. The V16 developer DB has not been touched. |
| P6: canonical IDs and GCP/GCP naming resolution | Partially implemented | Enum and registry mappings exist, including GCP section to `gcp_va_observation`; an approved naming decision/documented compatibility contract is still needed. |
| P6: six tables and common identity/batch links | Implemented in source | V17 schema and fixed section registry define six tables sharing finding, batch, report-section and source-row references. No migration run. |
| P6: preserve separate source/enrichment data and exact CMDB lineage | Implemented in source | V23 adds nullable `enrichment_run_id` lineage to legacy and six section tables; reconciliation captures the completed run, and backfill parity plus four-snapshot history include the field. Historical pre-V23 records remain null unless a verified deterministic mapping is available. |
| P6: bounded restartable backfill and progress | Implemented in source | V19 progress table and keyset-copy service commit bounded chunks and persist cursor/state. Not database-tested. |
| P6: complete row-level parity before retiring legacy table | Implemented in source | Service compares every mapped observation column and missing/extra rows; no parity run or cutover gate execution. |
| P6: ingestion, reconciliation, dashboard, Comments, Data, export and history routing | Partially implemented | Main section repository/registry is used in primary read/write paths and exports; complete call-site audit and runtime coverage are outstanding. |
| P6: cutover and rollback mechanism | Implemented in source | `legacy` is the default; `dual` reads legacy and mirrors writes; `section` reads the dedicated table and continues mirrored writes so rollback switches to `dual`. The backfill runner needs an explicit profile and enabled flag. No cutover is enabled or should be attempted against the developer database. |
| P6 exit: dedicated imports preserve historical links and recoverability | Requires external environment or final validation | No disposable-database migration/backfill/fault-injection/rollback rehearsal. |
| P7: BASELINE/NEW/CARRIED/RESOLVED/REOPENED | Implemented in source | Worker and workflow use these classifications/events; backend sequence tests are not run. |
| P7: absence from a report resolves prior finding | Implemented in source | Full uploads auto-close missing identities with presence and lifecycle events; partial uploads preserve missing identities. Runtime evidence is pending. |
| P7: durable resumable reconciliation, bounded short transactions | Implemented in source | V21 cursor/phase, one bounded chunk per worker transaction and admin retry endpoint/UI exist; fault-injection/resume execution pending. |
| P7: four ordered snapshots, same report type/scope | Implemented in source | Section-specific version list validates four unique chronological IDs; SQL includes current user scope. Database/API tests pending. |
| P7: source/enrichment field-level change history | Implemented in source | Four-snapshot query compares stored source/enrichment columns and `enrichment_run_id`; historical rows lacking an exact run reference remain distinguishable as null. |
| P7: bounded-memory comparison | Implemented in source | SQL CTE groups identity rows and returns capped pages; DB plan and high-cardinality runtime are unverified. |
| P7 exit: expected synthetic sequences and scope behavior | Requires external environment or final validation | Tests are present/updated but backend suite and database comparison queries were not run. |
| P8: streaming CSV/XLS/XLSX parsing | Implemented in source | CSV streaming and POI event parsing exist; large shared-string XLSX memory behavior is not measured. |
| P8: distinct-key bulk lookups and reusable version indexes | Implemented in source | Per-chunk distinct-key resolution and V22 durable version index checkpoints exist; query counts/recovery are not executed. |
| P8: N+1 removal, batch persistence, set-based reconciliation | Partially implemented | Multiple page/chunk bulk paths exist; no end-to-end statement-count or workload proof; reconciliation still iterates within bounded chunks. |
| P8: bounded collections, JVM, transactions, worker concurrency and DB pools | Implemented in source | Parser/import/index/reconciliation chunks, per-instance concurrent import admission, Tomcat and Hikari limits are configurable; memory/throughput behavior is unmeasured. |
| P8: server-side dashboard and evidence-based tuning | Partially implemented | Aggregates are server-side; scripts exist, but no query-plan-driven indexes or measured tuning results. |
| P8 exit: 10K/100K/300K–400K correctness and performance figures | Requires external environment or final validation | Generator and probe are source artifacts only; no representative CMDB fixture, run, or capacity claim. |
| P9: Git ignore and sensitive-data safety | Partially implemented | Ignore rules and a release checker cover common local data, credential and build paths; the checker is heuristic and the current dirty tree still needs an intentional release allowlist and approved secret scan. |
| P9: Java/Node/PostgreSQL environment and local commands | Implemented in documentation | README and setup docs exist; fresh-clone execution pending. |
| P9: backup/restore procedures | Implemented in source | Added non-overwriting H2 and PostgreSQL paired backup/restore helpers with stop-write guards. Actual database restore drills remain unverified. |
| P9: second-laptop/fresh-clone build and run | Requires external environment or final validation | Not executed on a second machine or clean clone. |
| P9: database plus upload backup consistency and restore | Requires external environment or final validation | No coordinated backup/restore drill. |

### Current implementation increment

Latest implementation increment: exact enrichment-run lineage, explicit legacy/dual/section routing with mirrored-write rollback, a gated backfill runner, bounded import admission/pools, guarded database backup/restore helpers, and a GitHub release safety checker/checklist are now present in source. These changes have not been run against application or database instances. Next code increment: complete the source-level entity and migration review, tighten test coverage of the new mode/lineage/concurrency paths, and record unresolved external validation accurately.

### Validation for the additional implementation increment

- PowerShell static comparison covered all 23 H2/PostgreSQL migration pairs. V17 is schema-only; pairs align after CLOB/TEXT normalization and the deliberate V16 ALTER syntax normalization.
- PowerShell parser passed for the H2/PostgreSQL backup/restore tools, release checker, and performance scripts.
- H2 helper smoke check copied/restored synthetic placeholder files in a temporary directory and verified the paired upload file; the temporary directory was removed. No H2 database was opened.
- Added backend integration assertions for dual writes and exact enrichment-run lineage, plus unit coverage for routing, import limits and migration pairing. Maven remains unavailable, so those tests were not executed.
- PostgreSQL backup/restore, real database migrations, application startup, full compatibility, and GitHub release checker were not executed.

### Implementation-completeness review follow-up — 2026-11-30

- The detailed Phase 5–9 criterion classifications above describe source status only. Any “Implemented in source” item remains unaccepted until its associated runtime/integration criteria are executed; `BASELINE-STATUS.md` tracks acceptance separately.
- Phase 5 remains partially implemented pending complete entity/schema compatibility review and clean H2 plus real PostgreSQL execution. The reported current-checkout ApplicationContext failure has not been reproduced or resolved by runtime evidence.
- Phase 6 remains acceptance-open. No migration, backfill, parity scan, cutover, or rollback rehearsal was executed. Do not migrate the developer H2 or retire `finding_observation`.
- Phase 7 includes four-snapshot service/query/UI source, but cross-scope SQL behavior, lifecycle sequences, checkpoint recovery, and UI workflows have not been integration/UAT tested.
- Phase 8 code bounds chunks and request concurrency, but 300K–400K processing, query counts/plans, resource ceilings, and throughput remain unmeasured. These are not capacity guarantees.
- Phase 9 procedures and scripts exist, but fresh-clone/second-machine and real database-plus-upload restore drills remain external acceptance.
- Found a tooling defect: `generate-synthetic-report.ps1` truncated existing fixtures despite README saying generators refuse overwrite. It now uses exclusive `CreateNew` and rejects existing paths.
- Found a Phase 5 profile gap: PostgreSQL inherited H2's protective Flyway target V16, which would leave the current entity schema short of later migrations. PostgreSQL now requires an explicit `VAPT_FLYWAY_TARGET` instead of inheriting V16 or silently selecting a later target; H2 development remains at V16 and storage routing still defaults to `legacy`.
- Checks executed for this increment: generated a 3-row report fixture; verified repeat generation was refused and the existing file SHA-256 stayed unchanged; generated an INTERNAL CMDB fixture and verified 3 rows in each inventory file. No database was used. Backend/database tests remain unexecuted because Maven and DB services are unavailable.
- Next implementation task: finish the source-level PostgreSQL/H2 entity/schema review and add focused consistency tests, then continue addressing verified source gaps. Keep comprehensive backend/database/performance/UAT validation deferred to the agreed consolidated cycle.

## H2/PostgreSQL entity and SQL compatibility review — 2026-11-30

### Source reviewed

- Inspected all 26 actual `@Entity` classes across audit, users, report sections, ingestion, CMDB, enrichment, and finding lifecycle/comments/observations. Compared field types and annotations (`UUID`, identity-generated `Long`, `Instant`, `LocalDate`, boolean, integer/long, enum strings, lengths, `Length.LONG32`, nullable flags, relationships) against the current V1–V23 schema definitions. Static review also covered primary/foreign keys, uniqueness, index declarations, and identifier naming. Large JSON payloads are persisted as text (`CLOB` on H2, `TEXT` on PostgreSQL), not database JSON types.
- Inspected all 28 repository source files and query-bearing flows: JPQL repository methods, Data/Comments native pagination and aggregate queries, report reconciliation and four-snapshot CTEs, backfill keyset/parity queries, CMDB lookup queries, and import/history queries. Dynamic observation table names resolve through the fixed registry; Data sort columns are selected from an allowlist. Query forms found use constructs common to H2 and PostgreSQL (`CASE`, `COALESCE`, `CONCAT`, `CAST`, `LIMIT/OFFSET`, `FOR UPDATE`, `CURRENT_TIMESTAMP`, and `IS DISTINCT FROM`). This is source review, not runtime proof.
- Reviewed migration versions V1–V23 in both `classpath:db/migration` and `classpath:db/migration-postgresql`. Versions are paired and contiguous. The only normalized SQL differences are the expected `CLOB`→`TEXT` mapping and V16's H2/PostgreSQL `ALTER COLUMN` syntax. V17 remains schema-only; no migration drops `finding_observation`; H2 defaults to target V16, PostgreSQL requires an explicit target, and the default observation route remains `legacy`.

### Defects and changes

- Found that `application-test.yml` used `MODE=PostgreSQL`, so automated H2 runs were not testing normal H2 semantics. Removed compatibility mode; the test datasource now uses plain in-memory H2. This does not alter the file-backed development H2 configuration.
- Added `EntitySchemaCompatibilityAssertions` plus an isolated plain-H2 `@SpringBootTest` profile. It checks JPA entity table/column presence, UUID/Instant/DATE/boolean/integer/enum mappings, large text types, mapped non-null constraints, declared string widths, identity-generated keys, six observation-table shape, and key schema defaults against Flyway-created schema metadata.
- The PostgreSQL-gated integration test now invokes the same entity/schema metadata assertions and exercises a long `TEXT` value, UUID observation key, timestamp retrieval, a native paginated query, Comments creation, and remediation on the real PostgreSQL profile. Corrected its Comments POST to use the existing section-scoped API.
- Extended migration safety tests to detect duplicate/gapped versions, exact H2/PostgreSQL version pairing, isolated Flyway locations, target/routing defaults, absence of destructive legacy observation drops, and V17's schema-only behavior.
- Extended the H2 integration fixture to persist/read a long CLOB, UUID, and `Instant` through the Data repository.
- No production persistence entity or applied migration was changed. Static inspection did not confirm an additional production entity/schema type mismatch; runtime metadata tests still need execution to settle this.

### Validation and blockers

- Static PowerShell Flyway audit passed: 23 unique, contiguous, paired versions; expected dialect differences only; V17 has no `INSERT`; no `finding_observation` table drop; H2 target V16, explicit PostgreSQL target, and legacy routing defaults confirmed.
- `git diff --check` passed after the test/config changes.
- Backend tests were not run: Maven and the wrapper are unavailable. The entity metadata tests, default-H2 query suite, gated PostgreSQL tests, and large-text/UUID/timestamp round trips are added but unverified. No application was started, no database connected/migrated, and no backfill/cutover was run. The previously reported ApplicationContext error remains unresolved by runtime evidence.
- The valuable developer H2 remains untouched. Its previously known V16 schema is not safe for current V23 entity validation; do not start the current checkout against it. Use disposable database copies for the consolidated cycle.

### Consolidated validation execution plan — Phases 5–9

1. Restore Maven/wrapper availability from the approved repository state; record tool versions. Do not restore deleted wrapper files from assumptions or use the valuable H2 as a test target.
2. Run the complete backend suite on fresh plain in-memory H2. Include the entity/schema metadata test and full import/Data/Comments/reconciliation query tests. Reproduce and fix the ApplicationContext failure before recording H2 acceptance.
3. Create an empty disposable PostgreSQL database, explicitly set `VAPT_FLYWAY_TARGET=23` and `VAPT_PG_TEST=true`, then run PostgreSQL migrations, entity metadata checks, repository/query compatibility tests, comments/remediation, activation and batch publication. Record database/server/driver versions.
4. Complete Phase 1–4 manual workflow and authorization UAT against test data. Record each browser/history/scope criterion separately.
5. Only after Phase 1–5 gates pass, clone the developer database and uploads with the backend stopped; rehearse V17–V23, bounded backfill, interruption/restart, full parity, dual-write checks, and rollback against the clone. Keep the original H2 and legacy observation table intact; no automatic cutover.

## Mandatory observability increment — 2026-11-30

The developer has superseded the prior H2 preservation policy: the old local H2 database is disposable and can be recreated for clean V1–V23 validation. The configured relative URL resolves to the repository-root `data/vaptdb.mv.db` in this checkout (130,768,896 bytes with a companion trace file); uploads exist under `data/storage/uploads`. These files were inspected by name/metadata only and were not opened, deleted, or altered. Maven and the Maven wrapper remain unavailable (`Get-Command mvn` returned no executable; tracked wrapper files are already deleted in the existing working tree).

### Existing instrumentation inspected

- Reused the existing `PerformanceTimer`, Micrometer, `CorrelationIdFilter`, Logback rolling file appender, `ImportBatchStage`, `EnrichmentRun`, and `FindingReconciliationRun` durable checkpoint model. No persistence table or dependency was added.
- The import controller already logs upload acceptance/failure summaries and the ingestion state machine already records durable stages. Enrichment already accumulated stage durations and counters. Reconciliation already persists restart checkpoints; the worker lacked bounded chunk summaries. No `@Async`, application executor, thread-pool executor, or `CompletableFuture` flow was found in backend source; streamed export handlers already copy the correlation ID.
- Before this increment, `PerformanceTimer` measured callables with wall-clock subtraction, emitted no UTC start/end instants or trace/run context, and did not include a failure stack trace. The correlation filter accepted arbitrary unbounded caller-supplied correlation text and had no trace ID. Log rotation existed but its path and retention were fixed in XML.

### Implemented source and tests

- `PerformanceTimer` now uses `System.nanoTime()` for callable elapsed duration, emits UTC `Instant` start/completion values and structured operation/stage/status/context fields, clamps negative supplied durations, and logs exception type plus sanitized stack traces without exception messages or causes.
- `CorrelationIdFilter` now validates both `X-Correlation-ID` and `X-Trace-ID` against a bounded safe character set, generates/reuses safe identifiers as needed, returns both headers, and restores previous MDC values after the request.
- Logback timestamps now render in UTC and log directory/name/retention/size cap can be configured through environment properties. Defaults retain the current local `./logs` and 30 day/2 GB policy.
- The global exception handler no longer logs business exception text or unsanitized generic exception messages/causes, which could contain request or database values; sanitized stack frames are retained for generic failures.
- `ReportFileParser` logs detection and parse lifecycle events with format, report type, row count and elapsed time; it does not log paths or row contents. Ingestion stage durations now use monotonic elapsed time and validation summaries include parsed/valid/rejected/skipped counters.
- Enrichment logs execution start, bounded chunk summaries, final durable counters, and aggregate input-key count/call count/duration per CMDB dataset and pinned version. Reconciliation service logs start, completed results and retryable pause context; worker logs persisted observation chunk targets/counts/duration and durable checkpoints. Four-snapshot comparison emits scoped snapshot/count/page/duration success and sanitized failure summaries. Observation backfill and parity emit per-chunk timings and retryable failure events.
- Added a timer unit test for success/failure timing, trace/correlation fields, non-negative duration, stack trace presence, and uploaded-content redaction; extended the application test for generated/preserved trace IDs and unsafe header replacement.
- Added `OBSERVABILITY-OPERATIONS.md` and updated this plan with the revised DB testing policy and mandatory logging acceptance requirement.

### Verification and remaining gaps

- Executed source inspection (`rg`/PowerShell) of pipeline logging, request filters, stage/run entities, reconciliation chunk commits, logback settings, executor/async declarations and data paths. Confirmed Java/Javac exist and Maven does not.
- Focused JUnit tests were added but not executed because Maven is unavailable. JDK 21 `javac` successfully compiled the 13 changed backend main Java sources in one focused pass and the added sanitized exception/global handler pair in a second pass; the focused `VaptApplicationTests`/`PerformanceTimerTest` sources also compiled against cached jars and existing target classes. A broader compile including the already-dirty `ReportToCmdbEnrichmentIntegrationTest` exposed two errors in that file (missing `observations` variable near line 284 and outdated `dashboard` argument count near line 944); it was already modified before this increment, and those lines were not changed here. Separately, a temporary genuinely empty plain-H2 file database under `%TEMP%` was used with cached Flyway 12.4.0/H2 2.4.240 jars and the JDK 21 installation. Direct migration-only Flyway validation applied exactly 23 migrations, reported current version 23, and `validate()` succeeded. The temporary source/class/database artifacts were removed. This did not start Spring Boot, validate Hibernate/entity mappings, test actual observation routing, or touch the existing `data/vaptdb` or uploads. PostgreSQL and browser checks remain unrun.
- `recordDuration` callers supply elapsed durations; some non-import call sites may still source those durations from wall-clock arithmetic, and these logs reconstruct a start instant from the supplied duration. The `record(Callable)` API is the strict monotonic timer path. Per-dataset CMDB durations are aggregate lookup operation time by dataset/version; they do not split database query execution from index/cache work. Observation failures are logged as retryable and backfill progress is durable, but no automatic retry surrounds observation writes; actual recovery logging must be verified through failure/restart tests.
- Full cross-thread context propagation is not applicable to an identified async pipeline today; it must be added and tested if an async executor is introduced. Existing streaming exports carry correlation only, not execution batch context.
- H2 clean V1–V23 migration, PostgreSQL compatibility, ApplicationContext startup and six-table upload routing are still external validation blockers. Legacy observation code/table remains intact; no cutover was performed.

### Next actions

1. Restore Maven/wrapper tooling from the approved repository state or a developer Maven installation; do not reconstruct deleted wrapper files from assumptions. JDK 21 is available via `%JAVA_HOME%`; the `javapath` shim is broken, so invoke the JDK binaries directly if using command-line Java.
2. Run the complete backend tests and Spring Boot startup/entity validation against a separate new plain-H2 database. The migration-only V1–V23 gate passed. Reproduce/fix the current ApplicationContext issue and exercise real upload, persistence, retrieval and section routing. Keep the existing disposable H2 and uploads intact until an application-level test can replace them safely, if replacement is needed.
3. Run equivalent tests on a separately provisioned disposable PostgreSQL database with explicit target V23.
4. Extend instrumentation tests through upload, dataset-specific CMDB lookup, observation persistence routing, retry/interruption/resume and comparison; check redaction and rotation from captured logs. Only then proceed to synthetic legacy backfill/parity/rollback acceptance. Do not cut over automatically.

## Hibernate V22 schema validation failure — 2026-11-30

### Root cause and correction

- The reported startup failure names `cmdb_lookup_index_progress`, mapped by `CmdbLookupIndexProgress` and created by H2/PostgreSQL migration V22.
- The active H2 target in `application.yml` was still V16, so Flyway intentionally stopped before creating this table while Hibernate `ddl-auto: validate` validated the current entity set. This is a real configuration mismatch, not an entity/table naming mismatch.
- Changed the H2 default Flyway target to V23, matching the current entity schema; `VAPT_FLYWAY_TARGET` remains configurable. PostgreSQL continues to require an explicit target. Updated the migration safety test and operational docs.
- V17 remains schema-only; observation mode remains `legacy`. Applying V17–V23 does not backfill observations or cut over reads/writes.

### Checks and remaining validation

- Applied V17–V23 (7 migrations) to a temporary copy of the repository-root H2 database that started at V16. Flyway completed at V23 and validated successfully. The original `data/vaptdb.mv.db`, trace file, and `data/storage/uploads` were not modified.
- The prior empty plain-H2 migration check had also applied V1–V23 successfully. These are migration-only checks; neither invoked Spring Boot or Hibernate.
- `ObservationMigrationSafetyTest` now asserts the V23 H2 default and that V22 creates the table named by the entity. Test source was not run because Maven/wrapper are unavailable. `git diff --check` and Logback XML parsing passed in this increment.
- The ApplicationContext failure is not yet verified as resolved: once Maven is available, run the backend startup/integration suite with the default dev profile, confirm Flyway reaches V23 and Hibernate validates `cmdb_lookup_index_progress`, then verify observation reads still use `finding_observation` (legacy mode). If `VAPT_FLYWAY_TARGET=16` is explicitly set in the developer environment, remove it or set it to 23 for current-entity startup.
6. Exercise Phase 7 synthetic lifecycle sequences, full vs partial missing-identity behavior, failure/retry checkpoints, four same-section snapshots, field history, and scope boundaries on disposable DBs.
7. Run Phase 8 synthetic workloads at 10K, 100K, and 300K–400K; capture correctness, throughput, stage timings, API p95/p99, heap/GC, DB/index size, disk, query plans, and bounded concurrency. Tune only from these results.
8. Run Phase 9 fresh-clone/second-machine setup and paired database-plus-upload backup/restore drills. Complete GitHub secret/data review and preserve evidence/results.
9. Update acceptance status only from inspected output and developer UAT. Production readiness remains unclaimed until the entire consolidated cycle passes.

## Phase 2 checkpoint — 2026-12-06

**Status: in progress; approval gate not reached.** See `CHANGES.md` for behavior decisions and the current duplicate-UID rule. Phase 2 work has begun on canonical report identifiers, Flyway baseline configuration, shared workbook handling, extraction requirements, NULL/NA handling, AppTags and hostname behavior. Legacy migrations have been removed. Persistence and request flow still require a full per-report schema refactor; the current entities/repositories are not compatible with the approved baseline. No backend tests or application startup were run because Maven and its wrapper are unavailable. Preserve this status as incomplete; do not advance to Phase 3 until the full Phase 2 checklist and targeted verification are complete.

### Phase 2 continuation — 2026-12-06

- Maven is available from the installed Maven 3.10.0 distribution; JDK 21 is installed. Backend main-source compile completed with tests skipped after resolving source-level rename errors.
- `V1__baseline.sql` ran successfully through H2 2.4.240 `RunScript` against a fresh in-memory database after the two developer-approved constraint-name corrections. This verifies SQL execution only; Hibernate validation, Spring startup, repository queries, and PostgreSQL compatibility are not yet verified.
- Began moving backend report-scoped route templates to `/api/reports/{reportType}/...`. Controller implementation still uses `ReportSection` persistence and legacy IDs internally; this is transitional and not yet end-to-end canonical.
- Import lifecycle still depends on `import_batch`, `source_file`, and `report_section`; findings/workspace/reporting still use shared `finding` and `finding_observation`; comments/events/workflows and CMDB still map legacy shared tables. No obsolete persistence entity has been removed, and the new V1 schema is not yet Hibernate compatible.
- Remaining Phase 2 gates: migrate finding/workflow and comparison queries to independently scoped per-report tables; migrate import batches/stages and SHA-256 hash locks; replace legacy CMDB persistence with approved inventories and `cmdb_import_batch`; retain lineage/diagnostics; migrate every controller/native query; validate workbook edge cases; re-establish security and feature parity; run full H2 and disposable PostgreSQL validation. No frontend or Phase 3 work has started.

### Runtime validation update — 2026-12-06

- Clean Maven `test-compile` passed: 158 main sources and 30 test sources compile. Focused `ReportSectionRegistryTest` passed 5/5 checks for canonical ReportType keys and kebab route slugs. The specifically requested GoldenMasterCaptureTest was not run.
- Spring Boot test on isolated `jdbc:h2:mem:vapt_test` applies V1, then fails Hibernate `ddl-auto=validate` on missing legacy `cmdb_dataset`. Static `@Table` comparison identifies 22 mapped tables absent from V1. This is a model migration blocker; no V1 table was reintroduced and no constraint was weakened.
- Maven is therefore available; the earlier checkpoint statement that tooling was unavailable is superseded. No PostgreSQL runtime was attempted because entity/schema compatibility has not yet been addressed. The Phase 2 approval gate remains open.
- PostgreSQL tooling check found no `psql`, Docker, or Podman executable in this environment. Provisioning a separate disposable PostgreSQL instance remains a validation dependency; the available H2 baseline is the only database checked so far.
- All report-scoped backend route templates now expose the placeholder `{reportType}` and resolve canonical kebab slugs; enrichment remains ADMIN-only after moving its report-scoped endpoints under `/api/reports`. Main/test compilation passed after this route increment. Frontend URLs are deliberately untouched for the requested backend-only phase.
- CMDB persistence increment: `CmdbVersion` now maps `cmdb_import_batch`; service dataset catalog/active selection use `CmdbDatasetType` plus batch status/stage; records are stored as typed JDBC rows in the three approved inventory tables; the old dataset, generic-record, field-profile, lookup-index, index-state, and index-progress entity mappings are gone. A bounded projection cache is built from inventory rows. Activation and pinned snapshot capture lock dataset batches in stable order. SHA-256 hash lock is prechecked, constraint protected, and released for FAILED batches.
- Verification for this increment: all main and test sources compile (149 main, 30 tests), and the focused lookup-cache test passes 1/1. Application/Hibernate startup remains blocked by the remaining report/finding/import entities; this CMDB increment has not yet been integration-tested against H2.
- Latest verification: `mvn clean compile` passed (149 main sources). `VaptApplicationTests` ran 8 test methods but all errored because Hibernate validation failed during context startup. After mapping the `cmdb_import_batch` TEXT payloads as VARCHAR (V1 unchanged), validation advanced and now stops at missing legacy `enrichment_run`. Remaining mapped legacy report/finding/import/enrichment tables still need conversion. GoldenMasterCaptureTest was not run: it creates/writes expected files, so running it would violate the instruction to validate golden tests without regenerating expected output; a read-only comparator is not currently present. No PostgreSQL service/tool is available. Phase 2 remains incomplete and unapproved.
- Import persistence increment: report batch and stage repositories now route by canonical ReportType and write to the six paired `import_<r>_batch` / `import_<r>_batch_stage` tables. `PerReportImportBatchRepositoryTest` passed 2/2 on disposable H2, covering scope, timeline, unique content hash lock and release on failure; `TypedCmdbInventoryRepositoryTest` passed 1/1. Main and test source compilation succeeded. Raw row staging and reconciliation still use `report_import_record`; old finding/import/enrichment JPA relationships remain, so import and application conversion are incomplete.
- The import adapter also writes `heartbeat_at`, tracks `rows_done`, supports the previously approved CANCELLED terminal state, and releases its hash lock for FAILED/CANCELLED. A fresh clean main/test compile passed before the last progress-field patch; the subsequent focused Maven run recompiled all 149 main and 32 test sources and passed both batch repository tests. V1 remains unchanged.
- API compatibility is now resolved without schema change: `sourceFileId` is an alias for `batchId` and frontend source consumers do not use a distinct file identifier. The existing unused `diagnostics` text stores detected MIME type; type is now determined from stored bytes, not the declared multipart type or filename suffix. Focused tests pass 3 batch/hash cases plus 1 media-type case, including concurrent uploads, renamed content, FAILED/CANCELLED release and successful retry. Fresh H2 ApplicationContext was rerun and fails at `EnrichmentRun.importBatch` targeting the non-JPA ImportBatch class; this must be migrated before context startup can advance.
- Enrichment run summaries now serialize into the owning report batch `diagnostics`; per-row output writes into `<r>_enrichment_lineage` and restores existing run/result API fields. Source row API IDs are deterministic from batch plus source row. Focused disposable-H2 import/content/enrichment-lineage tests passed 5/5. After the report event repository conversion, fresh Spring/H2 startup now reaches the next legacy relationship: `FindingObservation.importBatch` still targets non-JPA `ImportBatch`. Finding/current-state, four-snapshot presence/change storage, and comment/remediation/RCA conversions remain outstanding.

### Phase 2 status update (2026-12-07)
- Per-report reconciliation events now have a JDBC repository; current reconciliation repository test is failing on H2 check-constraint evaluation for `CHK_INTERNAL_VA_EVENT_TYPE`. Inspection confirmed the generated allow-list contains the inserted `BASELINE` value. Exact cause remains open; approved V1 was not modified.
- Fresh `VaptApplicationTests` on test-profile H2 applied V1, then failed Hibernate startup at the legacy `FindingObservation.importBatch` relationship. Eight test methods errored before context startup. Current finding/observation entities and dependent workflow persistence still need migration to V1.

### Reconciliation event test correction (2026-12-07)
- Confirmed historical event vocabulary from prior V7/V18/V20 migrations and the current worker/workflow. Added a typed enum with the same 13 accepted values and exercised all values through the report reconciliation JDBC repository on disposable H2 (1 test passed).
- Root cause of the prior apparent check failure was the JDBC test's replaced datasource closing during constraint evaluation, followed by a missing finding FK fixture once the configured datasource was retained. Neither parameter binding nor approved V1's event allow-list was defective. V1 remains unchanged.
- Core finding/observation persistence is still shared/legacy; runtime application startup continues to fail at `FindingObservation.importBatch` targeting non-entity `ImportBatch`.

### Finding persistence dependency inventory (2026-12-07)
- Current active blockers after batch/enrichment/event JDBC work: shared `Finding` entity/table; `FindingObservation` entity/table and its `ImportBatch`/`ReportImportRecord` relations; JPA `ReportImportRecord`; shared finding/reconciliation/comment/remediation/RCA entities; and native workspace/export/dashboard/four-snapshot SQL against the old tables.
- AppSec identity still flows through the old shared `source_uid`; target must route it to `record_id`. Existing duplicate identity rows are marked `UNMATCHED_IDENTITY` with `DUPLICATE_UID` and excluded from finding selection/update, but the path remains backed by persisted raw records.
- Do not unregister those entities until finding repositories, history, workflows, dashboard, export, and import handoff are converted together. Phase 2 remains incomplete; no frontend/Phase 3 work has started.

### Finding persistence vertical slice — 2026-12-07 (supersedes the inventory's current-state note)

- Replaced the active reconciliation write path with `ReportFindingRepository`, using the report-specific finding table and identity column. Added per-report presence, tracked-field change, and reconciliation event writes. The 13 approved event values are unchanged.
- Replaced report raw-row entity persistence with six enum-routed transient stage tables. Upload parsing/enrichment/reconciliation read those stage rows; successful imports delete them. Duplicate identities are excluded from finding selection/update, recorded as `DUPLICATE_UID` in batch diagnostics, and scrubbed of source payloads.
- Converted comment/revision, remediation, RCA, event, and reconciliation checkpoint persistence to report-specific repositories, and lifecycle close/context checks to the finding and batch-presence records. Run checkpoints now persist through per-batch diagnostics, preventing repeat processing of a completed source chunk.
- `Finding` is a read-only union view of the six current-finding tables for compatibility reads; all finding writes go through the report-specific JDBC repository. `FindingObservation` and `ReportImportRecord` are no longer mapped JPA entities.
- Verification: `mvn -DskipTests test-compile` passed; fresh `VaptApplicationTests` against `jdbc:h2:mem:vapt_test` passed 8/8 with V1 applied and Hibernate validation enabled; focused stage/finding/lineage/event tests passed 7/7; one full GCP/internal/AppSec upload→enrichment→reconciliation integration test passed; four focused upload cases (all-six path through report fixtures, AppSec Record Id, duplicate UID, and 600-row transient-stage cleanup) passed 4/4. GoldenMasterCaptureTest was not run.
- Remaining dependency: `FindingWorkspaceService`, `SectionObservationRepository`, and parts of dashboards, exports, four-snapshot comparison, field history, and API history still query legacy observation/shared table names. This slice is implemented, but the entire backend is not yet ready for Phase 2 approval. Continue converting those read consumers in the next increment. V1 is unchanged; no frontend changes, staging, or commits were made.

### Backend read-side and validation follow-up — 2026-12-07

- Supersedes the read-side dependency note above. Renamed the migrated reader to `FindingReadRepository`; workspace, dashboards, comment grouping, current findings, point-in-time history, and field history now use canonical per-report finding/presence/change/remediation storage. Exports consume the migrated read path. CMDB and enrichment read-side paths use the approved inventory, diagnostics, and lineage structures.
- Fixed resolution as-of logic for the four-snapshot chart and chronological missing-batch selection. Added a direct H2 SQL test that derives all six chart metrics from per-report presence and reconciliation events.
- Latest full command: `mvn test -Dtest=!GoldenMasterCaptureTest` passed 177 tests, 0 failures, 0 errors, and 3 skipped. The immediately preceding clean run compiled 147 production and 35 test sources and passed all existing tests. Focused four-snapshot/migration tests passed 5/5 after the final test addition.
- Fresh H2 Spring contexts applied the single V1 baseline and passed Hibernate validation; entity/schema compatibility passed. Both application configurations retain the approved Flyway root+vendor locations and `ddl-auto: validate`. V1 is unchanged. Golden capture was not executed.
- Production source scan has no active shared observation/backfill/report-row persistence references. PostgreSQL execution is unverified because no disposable instance is available; the integration checks were skipped. Frontend code remains untouched and is out of this backend phase. Phase 2 is still awaiting review; do not start Phase 3.
# Latest runtime evidence — interrupted 150k-row upload (2026-12-10)

- The supplied H2 log records a 144,205,995-byte Internal VA CSV: 150,000 parsed/valid rows, zero rejected; parsing took 53.1 s and staging 65.6 s.
- Enrichment processed 23,000 rows in 92 chunks of 250 over 383.5 s (~60 rows/s). `SERVER_MATCH` took 369.4 s. The app was stopped before enrichment completed; reconciliation did not begin. Linear extrapolation suggests roughly 35 minutes to process the remaining rows at the observed rate, but this is not a benchmark.
- The H2 database closed while enrichment fetched the next staged chunk. Failure status and cleanup also could not persist. Batch recovery state is unverified; enrichment retry/checkpoint support remains an open implementation item. See `HANDOFF.md` and `BUGS.md`.
- No source performance fix or verification is claimed from this log review. User handles testing after optimization; large-report throughput and PostgreSQL runtime remain unverified.

