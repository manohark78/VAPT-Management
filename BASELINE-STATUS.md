# VAPT Management — Baseline Check

**Baseline source:** Current extracted working copy, originally from `VAPT-Management-Source-with-Master-Plan.zip`.

**Baseline SHA-256:** see `BASELINE-SHA256.txt`.

## Repository and toolchain

- Backend: Java 21, Spring Boot parent 4.1.2, Spring Data JPA, Flyway.
- Frontend: React 18, TypeScript, Vite 6, ECharts.
- Original baseline H2 Flyway history: V1–V16. The implementation worktree also contains unexecuted forward migrations V17–V23; no claim is made that they have run against H2 or PostgreSQL.
- PostgreSQL-specific Flyway migrations are isolated under `db/migration-postgresql`.
- Backend tests present: 19 test source files.
- The current working tree has extensive staged, unstaged, and untracked work. Preserve it; do not reset or commit it as part of baseline work.
- Java 21 and Node 26/npm 11 are available in this execution environment.
- Maven and the Maven wrapper are unavailable in this environment; the wrapper files are currently deleted in the working tree.

## Build/test baseline

### H2 application startup

- The developer manually verified that the application starts and runs with the H2 development profile; this is a user-reported manual result.
- Flyway V16 was previously confirmed working by the developer.
- A later user-provided log reports an ApplicationContext failure while Hibernate processes `@BatchSize` for `FindingObservation.finding`. Source inspection currently finds `@BatchSize(size = 100)` only at the `Finding` and `ReportImportRecord` entity types, not on that association. Reproduce and resolve this startup error before claiming current startup acceptance; the earlier manual startup result remains valid for its tested checkout.

### Frontend

- `npx tsc --noEmit`: passed.
- `npx vite build`: passed; Vite warned that the minified JavaScript chunk exceeds 500 kB.
- The full `npm run build` wrapper was not run to completion because its final sync script removes and replaces existing backend static assets that already contain working-tree changes. TypeScript and Vite production bundling were run separately without touching those assets.
- Dependency-free Node route and column-definition tests: 5 passed, 0 failed.

### Backend

- Automated tests are pending because Maven is unavailable in this environment and the wrapper files are absent from the current working tree.
- Do not treat tests as passed based on the manual startup verification.

## Comments/remediation source map

- API controller: `backend/src/main/java/com/company/vapt/finding/controller/FindingWorkspaceController.java`
- Workflow service: `backend/src/main/java/com/company/vapt/finding/service/FindingWorkflowService.java`
- Workspace/pivot service: `backend/src/main/java/com/company/vapt/finding/service/FindingWorkspaceService.java`
- Finding observation queries: `backend/src/main/java/com/company/vapt/finding/repository/FindingObservationRepository.java`
- Comment repository/entity: `FindingCommentRepository.java`, `FindingComment.java`
- Remediation entity/repository: `FindingRemediationAction.java`, `FindingRemediationActionRepository.java`
- UI: `frontend/src/features/reports/ReportSectionPage.tsx`
- Current schema origins: Flyway V8 and V13.

## Current Comments/Data inspection

- Comments currently follows IP → application → AppTag pivot → individual finding navigation and keeps Comment state in its own URL parameters.
- The developer manually tested the Comments IP → Application transition and confirmed it works; later levels and browser history have not been marked as manually verified.
- Sidebar switching previously reused a single `ReportSectionPage` instance, carrying the old Comments breadcrumb/notice/modal into the next report section while its new section-scoped request loaded. Navigation now writes a clean section URL and remounts the page so report UI state is isolated; browser UAT is still pending.
- The pivot query supplies active finding-specific comment counts and the latest saved text preview; the UI shows `No comment yet` when empty.
- Native pivot comment previews explicitly convert JDBC `Clob` values to their text content; this avoids showing H2 locator strings in the UI. Pivot remediation summaries now report current per-finding action/date counts for the displayed AppTags.
- The individual-finding Comments rows now receive the latest active comment text, actor display name and timestamp alongside the paginated finding rows, and render that summary inline. Adding/editing/deleting refreshes it. The backend batch query constrains comments by both section ID and finding IDs.
- Comment DTOs and revision DTOs expose a resolved display name, and the UI displays it with a fallback to the actor ID.
- Remediation uses the agreed four-action single-selection picker; approval is ADMIN-only, and only the date action requires a selected date. No remediation owner/name is part of application behavior. The V15 owner column remains unused and has not been removed.
- The Data table has server-paginated rows, a horizontally scrollable wrapper, sticky headers, wrapped values, and column-specific widths.
- Data column definitions now have regression coverage for exact approved order/counts across Internal VA, all four general VA/PT reports, and AppSec.
- Risk score, rating/severity/compliance, dates, IP, UID/Record Id, and Application ID receive type-appropriate alignment/width styling; long descriptive fields retain wrapping.
- AppSec Comments remains restricted; keep the policy unchanged.
- Static Data API inspection confirmed SQL-side filtering/paging, an allowlisted sort field, a unique `o.id asc` order tie-breaker, complete matching-row counts, and identical scope predicates in row and count queries.
- Frontend requests only paginated data (25 rows per Data page and 25 per finding list); it does not fetch the full finding set for filtering/sorting/paging.
- Backend integration assertions now cover comment actor display names, tied-sort page continuity, full filtered totals, invalid sort rejection, and attempts to access out-of-scope Comments/Data rows. Execution is pending because Maven is unavailable.
- Hibernate batch fetching (size 100) is configured on the `Finding` and `ReportImportRecord` entity types used by lazy associations during Data row mapping; an integration statement-count assertion intended to verify bounded query growth remains unexecuted.
- The earlier attribute-level `@BatchSize` mapping caused the developer-reported Hibernate ApplicationContext failure and has been removed. The corrected entity-level mapping still needs startup verification.
- Lazy finding and source-row association reads were identified in Data DTO mapping and now use Hibernate batch fetching (100 per batch); an integration query-count assertion was added but not executed.
- Browser refresh/Back/Forward and real authenticated scope behavior remain unverified in this environment; perform the manual steps recorded at the end of the acceptance checkpoint.

## Phase 6 continuation snapshot (2026-11-29)

- Phase 6 is partially implemented in the working tree: V17 H2/PostgreSQL DDL files, fixed section-to-table registry, section-routed repository reads/writes, and a restartable chunk-copy service are present.
- The export comment query was found still using the legacy repository and now routes through the section-specific observation repository. A unit test for the six table mappings and unknown-section rejection was added.
- The PostgreSQL V17 large-text type mismatch (`CLOB`) was corrected to `TEXT`; a static comparison confirms the PostgreSQL script otherwise matches the H2 script after this dialect conversion.
- Backfill chunks are bounded to 1–1,000 rows and each chunk uses a separate transaction. Parity now checks counts, missing legacy IDs, and critical finding/import/source/classification lineage; all report value columns still need equality checks.
- Latest-observation lookup ordering now includes the observation UUID as a tie-breaker for duplicate timestamps.
- Frontend route/column tests: 5 passed, 0 failed; `npx tsc --noEmit`: passed; `npx vite build`: passed with the existing >500 kB chunk warning; `git diff --check`: passed with line-ending warnings. Backend tests remain pending because Maven is unavailable. The Python migration verifier could not start because its Windows Store launcher was inaccessible.
- This earlier V17 risk was addressed in the Migration safety checkpoint below: the automatic copy statements were removed from both dialect scripts, and progress-tracked bounded copy/parity is an explicit service operation.

## Phase 7 continuation snapshot (2026-11-29)

- The reconciliation worker now detects whether a report section has any committed snapshot. Its first valid report observations are classified `BASELINE`, with baseline counts stored separately from `NEW` counts.
- Added H2 and PostgreSQL V18 migrations to add the counter and extend classification checks for baseline observations/events. These scripts were not run; they depend on the still-unverified V17 migration.
- Added integration assertions for first baseline classification and partial snapshot safety; updated integration cleanup and observation reads for the six-table routing in the current worktree. Maven tests remain unexecuted.
- Reconciliation remains one long transaction, and the run has no durable chunk cursor. Four-snapshot field comparison is not implemented; current UI offers two snapshots and keeps all comparison identity sets in memory. Phase 7 is therefore in progress, not accepted.
- No V17 migration/backfill was run. No database cutover or six-table parity result is claimed. Existing Phase 1/2 backend/manual acceptance gates remain pending.
- Backend execution of newly added tests remains unavailable because Maven and the checked-in wrapper scripts are unavailable in this worktree. No frontend files were changed in this continuation.

## Phase 8 continuation snapshot (2026-11-29)

- Added `backend/scripts/performance/run-api-baseline.ps1`: bounded/warmup API GET sampling with per-target mean/p50/p95/p99 latency, status and response-body byte reporting; optional JVM process memory/CPU snapshots; optional bearer token is read from an environment variable and omitted from output.
- Added `backend/scripts/performance/postgresql-footprint.sql` for table/index footprint and a representative read-only PostgreSQL `EXPLAIN` plan. Added usage and scope limitations in `backend/scripts/performance/README.md` and ignored generated result files.
- PowerShell parser validation passed. `git diff --check` passed.
- No performance run or database query was executed. There is no measured performance baseline yet; synthetic scale, PostgreSQL plan execution, ingestion throughput, concurrency, browser rendering, heap/GC and disk growth remain unverified. Maven/PostgreSQL are unavailable and Phase 6/7 database gates remain open.

## Phase 9 continuation snapshot (2026-11-29)

- README now documents the currently available prerequisites and direct Maven commands (the wrapper files are deleted in this worktree) and links the PostgreSQL and second-laptop guides.
- Added `SECOND-LAPTOP-SETUP.md` documenting clone/setup, the default `backend/data/` H2 database and upload root, safe paired backup/restore steps, PostgreSQL `pg_dump`/`pg_restore` examples, and explicit restore checks.
- Root `.gitignore` now excludes PostgreSQL data directories and common dump artifacts in addition to existing local DB/data, uploads, secrets, logs, dependency and build exclusions.
- No backup/restore or fresh-clone build was performed. Procedures are documented but unverified; actual H2 and PostgreSQL restore drills remain outstanding.

## Safety

The original ZIP remains unchanged. Implementation work is being performed in a separate extracted working directory.

## Current implementation and verification status — 2026-11-30

- Phase 5: all 23 H2/PostgreSQL migration pairs were statically compared; they match after CLOB/TEXT and expected V16 type syntax normalization. H2 startup and Flyway from the current checkout, real PostgreSQL migration/tests, and the reported ApplicationContext issue are unverified. The known valuable developer H2 is protected by the V16 Flyway target and has not been migrated during this work.
- Phase 6: schema-only V17, V23 enrichment-run lineage, section routing, bounded restartable backfill, all-column parity, gated parity runner, and `legacy`/`dual`/`section` mirrored-write rollback modes are present. No six-table migration, backfill, cutover, or destructive cleanup has been run. Keep `finding_observation` intact.
- Phase 7: durable bounded reconciliation, retry endpoint, partial/complete snapshot behavior, and four chronological same-section SQL comparison are implemented in source. Backend tests and actual database SQL behavior remain unverified.
- Phase 8: streaming ingestion, distinct-key CMDB lookup, bounded/indexed persistence, server-side dashboard aggregation, import admission/pool bounds and performance scripts are present. TypeScript and frontend tests passed; no scale benchmark or database plan was executed.
- Phase 9: setup docs, guarded paired H2/PostgreSQL backup/restore scripts, and a release safety checker/checklist are present. PowerShell syntax and temporary placeholder-file H2 backup/restore smoke check passed. Fresh-clone, second-laptop and real database restore drills are unverified.
- Fixture safety review found that `generate-synthetic-report.ps1` could overwrite an existing fixture; it now uses create-new semantics and refuses existing paths. A 3-row report fixture, overwrite refusal/file-hash preservation, and 3-row-per-inventory CMDB fixture smoke check passed in a temporary directory.
- Detailed Phase 5–9 source classifications and remaining validation boundaries are recorded in `IMPLEMENTATION-PROGRESS.md`. Source presence is not acceptance; Phases 5–9 remain acceptance-open.
- PostgreSQL Flyway no longer inherits the H2 V16 default: it now requires an explicit `VAPT_FLYWAY_TARGET`. No database was started or migrated; H2's default migration barrier remains V16, and observation reads remain `legacy` by default.
- Compatibility review inspected 26 JPA entities, 28 repository files, and both V1–V23 migration locations. All migration versions are paired/contiguous with expected CLOB/TEXT and V16 syntax differences; static safety checks confirmed schema-only V17 and preservation of the old observation table. No application/database was started.
- `application-test.yml` now uses plain H2 instead of `MODE=PostgreSQL`. Added H2 and PostgreSQL-gated entity/schema metadata checks plus long-text, UUID, timestamp, migration-location/version and safety assertions. These backend tests were not executed because Maven/wrapper are unavailable.
- Current source expects post-V16 schema changes; the V16 developer H2 must not be used for startup. Resolve the reported ApplicationContext issue and run the new tests on disposable H2/PostgreSQL databases during consolidated validation.
- Frontend `npx tsc --noEmit`: passed. Frontend Node tests: 7 passed, 0 failed. Static migration checks V17–V23: passed. `git diff --check`: exit 0 with line-ending warnings.
- Maven is unavailable and `backend/mvnw.cmd` is absent/deleted in the existing dirty tree. Backend tests were not run. No application startup, Flyway migration, H2/PostgreSQL connection or browser UAT was run for this checkpoint.
- The working tree contains extensive pre-existing staged, unstaged and untracked work. No reset, cleanup, staging or commit was performed.

## Migration safety checkpoint — 2026-11-29

- Active H2 Flyway path is `classpath:db/migration`; active PostgreSQL path is `classpath:db/migration-postgresql`. The dev profile's H2 URL is file-backed (`./data/vaptdb` relative to the process working directory).
- A temporary read-only copy of the workspace H2 database reported successful Flyway V1–V16 and no V17. No application was started and the original H2 file was not modified for this inspection.
- Before the safety edit, pending V17 would run automatically on the next startup. Its six unbounded `INSERT … SELECT` statements have been removed from both dialect scripts; V17 is schema-only now. The default Flyway target is V16, explicitly overridable through `VAPT_FLYWAY_TARGET`; the disposable `test` profile targets V19.
- Added V19 progress metadata and changed `ObservationBackfillService` to bounded keyset chunks, per-chunk committed checkpoints, retryable failure statuses, and all-column row-level parity including missing and extra rows. This is code-level implementation only: no migration, copy, or parity run occurred. Legacy `finding_observation` remains present; no drop was added.
- Added `ObservationMigrationSafetyTest` for migration script safety and dialect parity; it has not run because Maven is unavailable. Database-backed backfill recovery/parity tests remain outstanding.
- No current H2 application startup was attempted. The prior `FindingObservation.finding` / `@BatchSize` ApplicationContext error remains unresolved by execution; static source inspection finds no `@BatchSize` on that association. Hibernate schema validation/startup against current entities also remains unverified.
- Phases 1–4 backend and remaining browser acceptance are still pending. Phase 5 H2/current-checkpoint and real PostgreSQL compatibility are also pending. Maven and PostgreSQL are unavailable here.
- Checks executed for this checkpoint: static PowerShell checks confirmed V17 has no INSERT and matches across dialects after CLOB/TEXT normalization, V19 scripts match, and `git diff --check` exited 0 with line-ending normalization warnings from existing files. Automated tests were not run. Keep six-table migration/cutover blocked until Phase 1–5 gates pass and the V17–V19 copy/recovery/parity rehearsal is accepted.

## Observability and revised database testing direction — 2026-11-30

- Developer direction now permits deleting and recreating the old local H2 database because its contents are disposable. The configured relative H2 path resolves to `data/vaptdb.mv.db` (130,768,896 bytes; companion `data/vaptdb.trace.db`); uploaded files exist under `data/storage/uploads`. Only names/metadata were inspected; these files were not opened, deleted, or modified.
- Added source instrumentation with existing SLF4J/Logback/Micrometer: safe bounded trace/correlation IDs, UTC lifecycle events and monotonic callable timing, configurable local rotation settings, parser/validation summaries, enrichment chunk/results and aggregate dataset/version lookup timing, observation persistence/backfill chunk targets/counts, reconciliation run/checkpoint/retry summaries, and scoped four-snapshot comparison summaries. Existing import stages and durable reconciliation checkpoints remain authoritative. No logging table or external dependency was added.
- Added a focused `PerformanceTimerTest` and expanded application trace/correlation header coverage. JUnit tests were not executed because Maven and the wrapper are unavailable. JDK 21 `javac` compiled 13 changed backend main sources and the focused unit/application test sources against cached jars. A broader compile exposed two errors in the already-dirty `ReportToCmdbEnrichmentIntegrationTest` (missing `observations` variable near line 284 and an outdated `dashboard` argument count near line 944); these lines were not changed. A migration-only check used cached Flyway 12.4.0/H2 2.4.240 jars on a new temporary empty plain-H2 file database: exactly 23 migrations executed, Flyway validation succeeded, current version 23. Temporary artifacts were removed. No Spring startup/entity validation, upload/routing, backfill/parity, rollback, PostgreSQL check, or log-rotation test was run.
- The old H2 database and uploads remain untouched. The `javapath` Java shim fails here; direct JDK binaries under `%JAVA_HOME%\bin` work. No async executor was found; actual retry/restart behavior, redaction/integration assertions and MDC propagation if async work is introduced remain open. No six-table cutover occurred; the legacy observation table/code remains intact.
- See `OBSERVABILITY-OPERATIONS.md` and the latest increment in `IMPLEMENTATION-PROGRESS.md` for test sequencing and acceptance criteria.

## Hibernate missing-table correction — 2026-11-30

- Root cause: H2 Flyway default target V16 did not apply V22, while current Hibernate mappings include `CmdbLookupIndexProgress` → `cmdb_lookup_index_progress`. Changed the H2 default target to V23; PostgreSQL still requires an explicit target. Updated the safety test, README and PostgreSQL setup guide. Default observation routing remains `legacy`; V17 is schema-only and no automatic backfill/cutover was added.
- Migration-only validation on a temporary copy of the repository-root H2 database starting at V16 successfully applied seven forward migrations through V23 and passed Flyway validation. The original database, trace file and upload directory were untouched. No Spring/Hibernate startup was run; Maven is unavailable, so the reported ApplicationContext issue remains unverified as resolved.
- Added a static assertion that V22 creates the mapped table and updated plan/progress handoff. Test suite remains unexecuted. Next: run backend startup/integration tests with the default dev profile, verify Hibernate validation and confirm legacy observation routing.
