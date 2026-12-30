# VAPT Management Platform — Bug Tracking

**Last Updated:** 2026-12-26
**Status** — Application review fixes implemented. Local scale and recovery checks passed on synthetic data. Deployment checks remain open.

## Executive date, read latency and deck follow-up

The executive export had invalid table cell XML that POI could read. The new regression checks body properties and validates each table text body. The date picker now enforces the same time boundary as the backend. Earlier synthetic tests omitted the upgrade case where V20 totals tables are empty. V22 backfills them. See HANDOFF.md for timings and remaining desktop validation.

## Weekly workflow validation

- The compiler failures, dashboard/export visibility mismatch and AppSec access gap were corrected. The assigned CM5 now reviews each reopen event. The owner directory is a derived view, with explicit grants remaining in user_scope.
- A simulated delivery test caught an SQL alias collision that selected unrelated accounts. The corrected test verifies the exact three recipient IDs, excludes plan owners, removes ambiguous names and rechecks scope after reassignment. No external mail was sent.
- The high-cardinality dashboard returned one tag per finding in a 150,123-row fixture. The summary groups singleton tags on reports above 1,000 rows, with paginated bar charts. Data and Excel retain individual values. See HANDOFF.md for the measured results and rollout checks.
- The generated deck and snapshot require real-file SLA and exposure validation. Certificate sign-in and Graph delivery require enterprise configuration. Admin overrides are audited and require reasons. The application does not automatically email recurring reminders.

## HTTP load benchmark follow-up

- The eight-thread repeat stalled in the follow-up missing-findings anti-join. A live PostgreSQL sample showed active temporary-file reads. The earlier eight-thread follow-up committed with the same fixture. This query is a separate database performance issue from enrichment worker count.
- A 50-user mixed test exhausted the 20-connection pool just after the first large snapshot published. The client received 100 transport failures, and the benchmark verification timed out obtaining a connection. The published report had committed. The separate thread and HTTP runs isolate this capacity limit. Every 100-user sweep had HTTP client failures. The six-thread case still showed two active connections 90 seconds after the 100-user sweep. A live sample of the isolated HTTP sweep showed PostgreSQL spending connections on scoped Data counts and dashboard aggregates. See [handoff](HANDOFF.md).

## PostgreSQL write and checkpoint follow-up

- Report ingestion and enrichment now use transaction-bound PostgreSQL COPY. Enrichment reuses its executor, primes only the datasets the section reads, and avoids repeatedly decoding the same CMDB record within one chunk.
- The live benchmark showed the previous wide enrichment update running for more than three minutes during publication. V16 stores a narrow association for each source row and preserves the original lineage SELECT interface for old and new batches.
- V15 removes unused non-unique indexes from private candidate and rollback tables. The public report tables keep their indexes. The benchmark records WAL bytes and requested checkpoints per upload.

## Ingestion performance follow-up

- Embedded PostgreSQL now uses the same JDBC insert batching as external PostgreSQL. Staging uses larger bounded batches and writes counters less frequently during fast imports.
- First-report publication skips the missing-findings phase and reports baseline creation in upload progress. The ordered checkpoint query reads only the enrichment values needed to build each finding.
- Follow-up staging could spend minutes running a duplicate scrub UPDATE against a unique file. The worker now checks duplicate identities first and updates only affected rows.
- Publication logs the time spent writing findings and history, linking lineage, and removing candidate rows. It clears private candidate tables transactionally and falls back to row deletion for database roles without TRUNCATE access. See [handoff](HANDOFF.md) for the timings from the supplied log.

## Local startup follow-up

- Selecting Spring `dev` alone left the embedded library off the Maven classpath. The [launcher](start-vapt.ps1) supplies both profiles and supports external test and production databases.
- The embedded library enabled directory cleanup by default even with an explicit path. Development now keeps its cluster across shutdowns. Test instances retain cleanup.

## Scale and concurrency follow-up

- A queued report could be described as already reconciled. The controller now uses the committed-date check for that message. The service serializes admission and returns HTTP 409 for contending uploads and obsolete rollback requests. A genuinely completed duplicate date still fails validation.
- The report dashboard labelled an IST timestamp as UTC. The label now relies on the timezone displayed by the formatter.
- Added regression checks for the Excel queue with 150,123 records, parallel requests, multipart precedence, rollback and recovery from a failed chunk. See [the validation results](HANDOFF.md).

## Application review follow-up

The numbers below refer to [the original 16 findings](APPLICATION_REVIEW.md). The numbered user request to display enriched data early remains deferred. Finding 8 here concerns progress tracking.

| Review items | Changes in this working tree |
| --- | --- |
| 1–3 | Compare missing identities after combining partials. Hold ambiguous or high-impact snapshots for review, serialize review and publication, and keep candidate writes private. |
| 4 | Apply Data filters to the server preview and confirmation. Reject a changed selection or action revision. |
| 5–7 | Normalize public section names for export jobs, comments and resume. Support AppSec record comments and atomic remediation notes. |
| 8–11 | Poll the accepted batch ID, support cancellation, replay abandoned staging, resume checkpoints and share cleanup and owner provisioning. CMDB records chunk progress and supports operator cancellation after interruption. |
| 12 | Explicit development profile and embedded dependencies. Hikari settings apply to the embedded pool. |
| 13–14 | Show partial executive totals and history failures. Page import history, finding notes and AppSec independently. |
| 15–16 | Index reconciliation run lookups. Check HTTP 202 before deterministic dispatch and assert the persisted outcome. |

Additional work includes one-generation report rollback, same-date finalization, data-only XLSX streaming, the missing-date KPI, and lifecycle chart alignment. See [the current handoff](HANDOFF.md) for verification limits. Older entries below describe earlier builds.

## Production review fixes — 2026-12-23

Implemented in source after the architecture review:

- Login account reads now take a pessimistic row lock. Expected authentication failures commit failed-attempt counters and audit events instead of rolling them back with the returned auth exception.
- The legacy group-comments route now filters rows using the same current-finding owner/scope predicate as other comment reads and hides soft-deleted comments.
- XLSX export runs under repeatable-read isolation, rejects data beyond the Excel row limit, and requeues a claimed job if its report import is already active. Expiry marks jobs expired before deleting their files.
- Anonymous protected API requests now receive a JSON 401 response; authenticated authorization failures remain 403.
- The UI asks administrators to confirm before submitting a complete snapshot that can automatically resolve absent findings.

Still open: server-side large-drop hold and approval, durable import resume, cluster-wide sessions/cache/import coordination, and the release validation listed in [PRODUCTION_READINESS_REVIEW.md](PRODUCTION_READINESS_REVIEW.md). No build, tests, or migrations were run for these changes per the workspace instructions.

## Go-live implementation pass — 2026-12-23

Implemented fail-closed production profile selection, secure production session cookies, explicit dev-only embedded PostgreSQL dependencies, versioned/author-controlled comments with idempotent creation, locked remediation writes, atomic RCA review, standard 4xx/409/429/507 API envelopes, and durable XLSX job publication with `SKIP LOCKED`, heartbeats, partial-file rename, ownership checks, and expiry. Added PostgreSQL migration V12 for comment and export-job schema updates. AppSec source parsing now preserves an optional Public Facing Application column.

Outstanding release gaps: SLA policy values and false-positive SLA behavior are not defined; AppSec Yes/No exposure mapping is not approved; the combined executive deck has no approved PowerPoint template; the current PPT endpoint is still a per-report streaming export; and performance targets have not been measured. Active imports still recover as failed because their reconciliation checkpoint is only durable at the end of the outer transaction. V12 has not been applied, and no compile/runtime/test validation was run in this pass.

## Durable jobs, export, and admin visibility — 2026-12-21

Implemented in this pass:

- Imports are persisted before processing and dispatched by a scheduled background worker; uploads return `202 Accepted` with a batch ID.
- Queued imports are dispatched after restart. Active stages stale for 15 minutes are marked failed with an actionable message; safe automatic replay of an interrupted active stage is still not supported.
- Excel export now contains only the filtered `Data` sheet.
- Executive section summaries populate independently and report their own errors.
- Admin user management shows recent audit events and supports removing explicit user scopes.
- XLSX exports now use persistent job records with queued/running/completed/failed states and owner-checked status/download endpoints.
- Single-finding remediation writes use the latest action ID as an optimistic version and return HTTP 409 when the editor is stale.
- Executive Summary loads latest committed lifecycle/reconciliation trend points independently for each report section.

Known limitation: an interrupted active import stage is marked failed for safe re-upload; only durable queued `RECEIVED` imports are automatically dispatched after restart. Safe replay of partially staged/enriched/reconciled work is not supported.

Frontend production build passed. Backend compile/runtime validation and all user-run tests remain pending. PowerPoint tasks are deferred per user direction.

## Executive read-only role and loading path — 2026-12-20

Added an `EXECUTIVE` account role for department HODs. Executives can open Executive Summary and every report section dashboard; Comments, Data, export, upload, administration, and finding workflow endpoints remain blocked. Report dashboard summaries now load independently from reconciliation details so summary metrics can render first. The Executive Summary requests cached summary-only data, and Data filter options are fetched only when a permitted user opens Data. The Environment KPI's asset-type selector is limited to Internal VA.

The first committed report still needs baseline finding, presence, and event rows. It does not need a comparison against an earlier report. The baseline path now skips previous-finding and remediation-action lookups and writes baseline findings/presence directly in batches. The log reviewed before this change showed a 150,000-row first Internal VA report spending 809.5 seconds in reconciliation; this optimization has not been measured, so no latency reduction is claimed yet. Maven is unavailable in this environment; backend compilation and runtime validation remain pending.

## Excel export follows the Data view and Comments pivot — 2026-12-20

Excel export now carries the Data view's IP, application, AppTag, risk, severity, compliance, environment, search, and sort selections into the export query. The Data sheet contains every matching row across server pages, uses the report's mapped columns, and includes remediation status/date and latest comment details. A `Comments Pivot` sheet uses the same IP/application/AppTag rows, severity counts, comments, and remediation summary as the Comments view. Sheets have frozen headers, filters, readable widths, and styled rows. Frontend build is required; backend compile/runtime validation remains pending because Maven is unavailable.

## Bulk comment and remediation updates — 2026-12-20

The Comments pivot now offers a bulk action for each IP/application/AppTag/risk group with more than one open finding. Users can apply a comment only, a remediation date only, or combine a comment with a remediation action. Bulk comments are saved against every finding in the group so the originating pivot reflects them and per-finding comment history remains available. Existing single-finding comment and remediation actions remain available. Bulk status changes still require the group to have a consistent current remediation state; mixed-state groups can still receive comments and dates. The backend resolves the target findings through the existing user/admin scope checks.

Source implementation is complete; runtime validation is pending. No tests or benchmarks were run, consistent with the project instructions.

## Current workspace review — 2026-12-20

Fixed in the current working tree:

- Data and Comments views now show open findings only, so findings absent from the latest complete report no longer appear as current rows or groups.
- The compliance donut can filter null or blank compliance values as “Unspecified”; the active label and count match that selection.
- Dashboard cache entries are invalidated after scope assignment/removal and remediation updates.
- Login rotates the session ID, report-date validation uses the application’s IST business date, and first-start admin provisioning no longer has a checked-in default password.
- Upload copy matches the configured 1 GiB file limit. The report Data table keeps AppSec’s own columns and orders the two sticky columns first for other report types. Unused progress styles were removed.
- Import staging reduces write/progress round trips, enrichment processes bounded pages, and reconciliation batches action lookups and missing-finding lifecycle writes.
- The six previously requested UI fixes and associate-email scope path remain in the working tree; owner scope uses the email resolved from CMDB mapping rather than the display-only `OwnedBy` name.

Still open by design or requiring a separate architecture decision:

- Upload processing remains synchronous with the upload request; proxy timeouts and restart recovery need an asynchronous job design.
- Reconciliation still uses a long outer transaction. Its saved chunk position is not durable until that transaction commits.
- A mistaken “complete snapshot” can close absent findings; a confirmation/hold workflow is not implemented.
- Failed uploads do not have a general retry path, and multi-file partial snapshots do not have a finalize-set operation.
- The frontend TypeScript/Vite build passed and synced the Spring static bundle. ECharts uses modular imports and lazy loading; the initial JS chunk is 222.60 kB, with dashboard/chart engine/renderer chunks of 14.27/381.65/176.95 kB. Vite no longer warns about chunks above 500 kB. Backend compilation was unavailable because Maven is not installed. No tests or benchmarks were run. Existing test evidence below describes an earlier run and must not be treated as validation of the current working tree.

## User review findings — 2026-12-20

- The Data table is now contained by the report card and its own scroll region. The first two columns stay frozen while the remaining columns scroll inside the table viewport.
- Bulk actions now live in the Comments and Remediation columns for the whole IP/application/AppTag group. Opening a risk count leads to a filtered Data view with a bulk action for that risk group. Individual rows in Data also offer comment actions; comment creation uses the finding's own IP/application identity so it does not depend on Comments-tab navigation state.
- Import progress is now section-specific. Stage progress is shown inside the upload dialog, so ENRICHING and RECONCILING progress remain visible while the dialog is open. The default application limit is one active import; the UI identifies the busy report and blocks another upload, and the API returns a report-specific 429 message. No upload queue or scheduling workflow exists yet.
- Log review for Internal VA batch `e443be1a-f44d-4a10-a92b-2e9c7f3dc462` found a successful 150,000-row run: validation 0.093 s, staging 39.466 s, enrichment 40.086 s, reconciliation 809.515 s, total import 889.213 s (about 14m49s), upload request 895.269 s. Enrichment processed all rows (36,601 matched, 59,682 unmatched, 53,717 ambiguous). Its backend progress stage existed; the modal covered the page-level progress display. Reconciliation is the dominant stage. Concurrent Wiz dashboard summaries took 5.162–6.458 s, with aggregate queries around 2.27 s and the configured 2 s threshold exceeded. Backend compile/runtime verification was unavailable because Maven is not installed; frontend production build passed. No tests were run.

## Current audit and implementation status — 2026-12-10

This status supersedes stale proposed code snippets and root-cause claims in the historical sections below. The pasted bug report describes older repository/entity APIs that are not present in this codebase.

| Item | Current finding | Implementation status |
|---|---|---|
| BUG-001 — large-report enrichment throughput (reproduced) | Latest log: 150,000-row Internal VA CSV staged in 65.6 s; enrichment processed 23,000 rows in 92 × 250-row chunks over 383.5 s (~60 rows/s), then H2 was closed during a forced app stop. `SERVER_MATCH` accounted for 369.4 s. Reconciliation did not start. The log shows failure-status and cleanup writes could not persist after DB closure; the batch may be left `ENRICHING` with staged/partial enrichment data. Internal VA runs target resolution across three CMDB inventories per chunk, yielding many database lookups. | Critical, confirmed on real run. Optimize lookup round trips and add durable enrichment checkpoint/retry. No 3–5 minute target claim until measured. Linear remaining-time extrapolation (~35 minutes) is indicative only, not a benchmark. |
| BUG-001 — enrichment | `ReportToCmdbEnrichmentService` uses `EnrichmentRunCache` for target and field lookups, including cached misses. CMDB normalized lookup indexes are now built before a new CMDB version becomes active, moving cold index work out of report imports; index build duration and row count are logged. Candidate records are loaded in batches and enrichment writes use JDBC `batchUpdate()`. | Cold-path work shifted to CMDB activation; 50k timing target remains unmeasured. |
| 500-row throughput concern | The supplied log includes a 565,757-byte CSV with 500 rows and 8,721 ms total import time. Enrichment took 706 ms and reconciliation 708 ms. The reported 7,068 ms `file.parsing` duration includes its row-consumer callback, which synchronously persists staging chunks; it is not parser-only time. A timing reset also caused the STAGING stage to omit most parse-and-persist time. Stage boundaries are corrected, and new logs split parser work from row callbacks and row preparation from JDBC batch time. The full parse/enrich/reconcile pipeline currently runs synchronously in the upload HTTP request, and reconciliation holds one transaction up to two hours. No 50k/500k benchmark or deployment-capacity evidence exists, so a three-to-five-minute large-report target cannot yet be claimed. | Measurement correction implemented; next representative large-data run is required to identify and optimize the dominant stage. |
| BUG-002 — dashboard/chart mismatch | The trend is one point per committed upload, not a monthly aggregate. A full report resolves prior identities absent from it; a partial/filtered report leaves absent identities unchanged. Accepted rows per upload and current open findings are separate metrics. | Report-to-report trend and full/partial behavior implemented; runtime validation pending. |
| SLA totals | The compliance donut groups the imported `Compliance Status` field and its center total counts findings in the current dashboard population. No SLA policy/threshold or calculated due-date logic exists; these values must not be presented as a computed SLA total. | UI relabeled to identify source compliance values; computed SLA remains a product requirement gap until rules are defined. |
| Upload limit and resume action | Spring multipart and local storage default to 1 GiB (1,073,741,824 bytes), with a 1,100,000,000-byte request allowance; the upload dialog now reports the same 1 GiB limit. Import history offers retry for `RECONCILING` batches for all six report types and prevents duplicate clicks. The whole reconciliation remains one atomic transaction, so an abrupt server stop rolls back uncommitted work and retry replays from the durable initial checkpoint. | Upload limit text matches the configured cap; resumable history action is available. Runtime validation remains pending. |
| BUG-003 — slow pages | Workspace data and point-in-time history use bounded JDBC DTO projections; comments hierarchy is database-paged; dashboard startup uses the combined `/dashboard/full` endpoint. The finding read path does not load JPA entity graphs for these views, and no eager relationships were found in the audited code. | Implemented; page-load targets remain unmeasured. |
| BUG-005 — archive migrations | H2 and PostgreSQL V4 migrations create the archive tables and historical union views used by the service. The suggested generic `finding_archive` / `comment_archive` tables do not match this application's report-specific schema. Review found and fixed a real retention bug: `NOT IN` could suppress all reconciliation archival when the RCA subquery contained a NULL reopen event ID. The service now uses correlated `NOT EXISTS` predicates. | Migration support exists; NULL-safe archival selection is implemented. Runtime migration/retention testing remains with the user's testing pass. |
| BUG-004 — scale | Composite indexes, archival, and PostgreSQL pool/batch settings are implemented. | Load and PostgreSQL runtime validation remain pending. |

No test suite or benchmark was run during this implementation pass, consistent with the user's plan to handle testing after optimization work is complete.

## Logic and frontend audit — 2026-12-10

Static source review of the additional findings. “Confirmed” means the code path supports the finding; no runtime tests were run.

### Confirmed and corrected in this review

| Finding | Result |
|---|---|
| BUG-LOGIC-002 — failed export audit can be silently lost | Confirmed in XLSX and PPTX failure handlers: audit persistence exceptions were swallowed. Both handlers now emit structured error logs with format, section, action, correlation ID, and exception type. A failed audit database write still cannot create a durable audit row, but it is no longer silent. |
| BUG-LOGIC-003 — enrichment failure status fallback | The failure path already attempts a `REQUIRES_NEW` status update without audit after the audited failure transaction fails. A second persistence failure was swallowed; it now emits a separate `status=UNRECORDED` structured error. The broader lack of a retry endpoint for failed ingestion/enrichment is confirmed and remains open: failed uploads are terminal and their staged rows are removed; the enrichment rerun API only accepts committed imports. |
| BUG-FRONTEND-001 — CSRF bootstrap may wait indefinitely | Confirmed: the initial CSRF request had no timeout, and auth loading only ended after it settled. `Shell` now bounds bootstrap to 10 seconds, aborts outstanding startup requests, falls back to offline/login state, and suppresses updates after unmount. |
| BUG-FRONTEND-002 — dashboard requests may update after unmount or overwrite newer filters | Confirmed for dashboard and snapshot-comparison requests. They now use abort signals and ignore aborted results; changing filters/snapshots or unmounting cancels prior requests. |
| Reconciliation transaction/checkpoint semantics | Confirmed design risk: service methods wrap the complete chunk loop in a 7,200-second transaction, and worker transactions join it. Chunk logs say “COMMITTED,” but chunk state is not durable until the outer transaction commits; on failure the transaction rolls back and retry starts from the durable initial checkpoint. `resumeAndActivate` checks RUNNING status but does not validate checkpoint invariants. Malformed checkpoint JSON now logs `decode_failed` but still decodes as absent. This requires a transaction/publication design decision before changing chunk boundaries, because committing partial current findings could expose an incomplete report. |

### Not confirmed or already covered

| Finding | Source review |
|---|---|
| BUG-LOGIC-001 — reconciliation lock race/map leak | Not reproduced by the normal path. The service uses JVM locks keyed by canonical report type (a fixed six-section set), so the map is bounded. The coordinator and worker also lock the relevant report batch rows with `FOR UPDATE`; coordinator creation checks for an existing RUNNING run while holding those locks. |
| BUG-LOGIC-004 — AppSec duplicate timing | Not reproduced through the supported upload path. The parser checks IDs within each chunk, queries persisted earlier chunks before saving, and the pipeline processes one upload batch sequentially. The staging table also constrains `(batch_id, source_row_number)`. Concurrent duplicate processing of the same internal batch is not exposed by a controller route. |
| Internal VA multi-inventory agreement | The code queries SERVER, Network, and GCP independently as required. If more than one inventory has a unique hit, it marks the row ambiguous. The mapping specification does not define whether cross-inventory hits should be reconciled or retained as multiple results, so no “agreement” rule can be validated from current requirements. |
| CMDB version deleted mid-enrichment | Enrichment pins version IDs and prepares their indexes before processing. No normal CMDB version deletion endpoint was found; row cleanup is used for failed upload rollback. |
| Cache diagnostics omit datasets on failure | Partially false: failure handling logs per-dataset partial lookup calls, input-key counts, durations, and pinned version IDs. Cache hit/miss counters remain aggregate rather than per dataset. |
| Report completeness and missing identities | Filtered exports may be partial. Uploads declare full vs partial and default to partial. Only a file explicitly marked full automatically closes prior open UIDs/Record Ids absent from it. Partial files leave missing identities unchanged. Multiple partial files are currently reconciled as individual uploads, not one combined snapshot set. |
| Multi-file report sets | When several filter-specific files collectively form one day's complete report, upload each as partial to avoid false closures. Current import history and trend treat them as separate files, and there is no finalize-set operation that compares their combined identity union. Partial files are now excluded from four-snapshot comparison to avoid false lifecycle counts. A parent snapshot set with add-parts/finalize semantics is the recommended follow-up. |
| Empty report edge case | Covered: ingestion rejects a report with zero non-empty data rows using `NO_DATA_ROWS`. |
| BUG-FRONTEND-003 — extension parsing | Not a functional defect in the supported path. The browser checks the final suffix, and backend storage independently validates allowed extensions and content signature. |
| Bundle size, generic accessibility/UX, component size | Quality/maintenance follow-ups, not verified functional defects in this review. |

No tests or benchmarks were run. See [HANDOFF.md](HANDOFF.md) for the transaction, retry, and deferred validation risks.

---

## Critical Performance Bugs (Production Blockers)

### BUG-001: Report Enrichment Takes 25 Minutes ⏱️🔴

**Priority:** CRITICAL  
**Status:** ⏳ **NOT VERIFIED** - Run-scoped caching and batch paths implemented; performance validation pending
**Affects:** Report upload and processing workflow  
**Impact:** System unusable for weekly production uploads  

**Current Behavior:**
- Uploading and enriching a report with 50k records takes approximately 25 minutes
- Each of 200 chunks (250 records each) performs redundant CMDB lookups
- Same CMDB records fetched repeatedly instead of cached
- Individual database queries instead of bulk operations

**Expected Behavior:**
- Report enrichment should complete in < 3 minutes for 50k records
- CMDB data loaded once at enrichment start, then cached
- Bulk database queries for record loading
- JDBC batch operations for result persistence

**Root Cause Analysis:**
1. **N+1 Query Pattern:** Each record triggers individual CMDB lookups (SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, APPLICATION_INVENTORY)
2. **No Caching:** CMDB lookup indexes rebuilt for every 250-record chunk
3. **Redundant Queries:** Same CMDB records fetched multiple times across chunks
4. **Row-by-Row Persistence:** JPA `persist()` loop instead of JDBC batch insert
5. **Complexity:** O(n*m) instead of O(n+m)

**Technical Details:**
- File: `vapt-management-web-service/src/main/java/com/company/vapt/enrichment/service/ReportToCmdbEnrichmentService.java`
- Method: `execute()` - processes chunks sequentially
- Current chunk size: 250 records
- Estimated queries per record: ~10-15 database round-trips

**Implementation Plan:**

✅ **Task 1: Enrichment Run Cache** (Week 1, Day 1-2)
- Create `EnrichmentRunCache` class
- Implement `primeServerLookups()`, `primeOwnerEmailMappings()`, `primeApplicationInventory()`
- Refactor `ReportToCmdbEnrichmentService.execute()` to use cache
- Replace `findById()` with bulk `findAllById()`
- Implement JDBC batch insert in `EnrichmentResultPersistenceService`
- **Test:** Enrichment < 3 minutes for 50k records

**Validation Criteria:**
- [ ] Enrichment completes in < 3 minutes for 50k records
- [ ] Cache statistics logged (hits, misses, records loaded)
- [ ] Integration test passes with 50k synthetic data
- [ ] No regression in reconciliation logic (existing tests pass)

**References:**
- Bugfix spec: `.kiro/specs/vapt-performance-optimization/bugfix.md` (Requirements 2.1.1-2.1.5)
- Design: `.kiro/specs/vapt-performance-optimization/design.md` (Section 1)
- Tasks: `.kiro/specs/vapt-performance-optimization/tasks-consolidated.md` (Task 1)

---

### BUG-002: Dashboard vs Report Trend Data Mismatch 📊🔴

**Priority:** HIGH  
**Status:** Per-upload trend and full/partial missing-identity behavior implemented; runtime validation pending
**Affects:** Dashboard summary statistics and report snapshot trend  
**Impact:** Data inconsistency undermines user trust in metrics  

**Current Behavior:**
- The trend shows accepted rows separately for each committed upload. Missing identities are resolved only for uploads explicitly declared full; a filtered partial upload does not infer resolution.
- In the supplied log, report 1 accepted 500 rows and report 2 accepted 510 rows. The second report had 480 carried identities, 30 new identities, and 20 previously open identities absent; under the clarified policy, the expected current open count is 510.

**Expected Behavior:**
- Dashboard aggregations for the same current finding population and filter/scope must agree; `DashboardConsistencyValidator` checks this and logs drift.
- The graph must remain upload-to-upload; it must not aggregate report rows by month or imply the values are SLA totals.

**Root Cause Analysis:**
1. **Different populations:** The report trend counts accepted rows in each import; dashboard totals count current findings.
2. **Inconsistent Filter Logic:** Filters applied at different query stages
3. **Lifecycle Interpretation:** Current state vs historical observation differences
4. **User Scope Timing:** Scope filters applied before vs after aggregation

**Technical Details:**
- Dashboard query: `FindingWorkspaceService.dashboard()` → `FindingRepository.getDashboardMetrics()`
- Report trend: `ReportReconciliationService.reconcile()` → committed imports, one point per report
- Both query `finding` and `finding_observation` tables but with different JOINs

**Implementation Plan:**

✅ **Task 4: Unified Service Layer** (Week 2, Day 3; historical implementation record)
- Create `FindingFilterSpecification` class with builder pattern
- Implement `toSpecification()` method for consistent JPA criteria
- Create `UnifiedDashboardService.getFullDashboard()`
- Keep the report trend labeled as accepted rows per committed report
- Create `DashboardConsistencyValidator` component
- **Validation:** Compare dashboard grouped metrics to lifecycle totals under matching filters/scopes. Accepted rows per report remain a separate metric.

**Validation Criteria:**
- [ ] Runtime validation of dashboard population consistency remains pending
- [ ] USER and ADMIN scope consistency remains pending runtime validation
- [ ] Integration test validates consistency for 10 different filter scenarios
- [ ] Validation logs catch future regressions

**References:**
- Bugfix spec: Requirements 2.2.1-2.2.4
- Design: Section 4 (Dashboard Consistency Fix)
- Tasks: Task 4

---

### BUG-003: Page Loading Exceeds 10 Seconds 🐌🔴

**Priority:** HIGH  
**Status:** ⏳ **NOT VERIFIED** - Paged query and consolidated dashboard paths implemented; performance validation pending
**Affects:** All tabs (Dashboard, Data, Comments, Import History)  
**Impact:** Poor user experience, system feels slow and unresponsive  

**Current Behavior:**
- Dashboard tab: 15+ seconds to load with 100k findings
- Data tab: 10+ seconds to display first page of results
- Comments tab: 8+ seconds to show IP/Application hierarchy
- Import History: 5+ seconds to load batch list

**Expected Behavior:**
- Dashboard: < 2 seconds for 100k records
- Data tab pagination: < 1 second per page
- Comments hierarchy: < 1.5 seconds
- Import History: < 1 second

**Root Cause Analysis:**
1. **Entity Graph Loading:** JPA loads full entities with all relationships
2. **No True Pagination:** Fetches all records, then applies LIMIT/OFFSET in memory
3. **N+1 Queries in Comments:** Separate queries for IP → Application → AppTag → Counts
4. **Multiple API Calls (historical finding):** The dashboard previously made separate summary and reconciliation requests; the current full-dashboard endpoint combines the initial summary and four-snapshot comparison.
5. **Eager Fetching:** JPA relationships configured with EAGER instead of LAZY

**Technical Details:**
- Dashboard: current initial load uses `/dashboard/full`; paged four-snapshot comparison requests remain separate as needed.
- Data tab: `findAll()` loads complete entities → maps to DTOs → frontend filters
- Comments: N+1 pattern for each level of hierarchy
- Entities: `Finding`, `FindingObservation`, `FindingEvent`, `RemediationAction`, `Comment`

**Implementation Plan:**

✅ **Task 3: DTO Projection Queries** (Week 2, Day 1-2)
- Create DTOs: `DashboardMetricsDto`, `FindingDataRowDto`, `CommentsHierarchyDto`, etc.
- Implement database-level projections (SELECT new DTO(...))
- Apply LIMIT/OFFSET at database level
- Configure JPA fetch strategies to LAZY
- **Test:** Data tab < 1 second for 100k records

✅ **Task 5: Consolidated Dashboard API** (Week 2, Day 4)
- Create `GET /api/reports/{reportType}/dashboard/full` endpoint
- Return all dashboard data in single response
- Update frontend to use consolidated endpoint
- **Test:** Dashboard < 2 seconds for 100k records

**Validation Criteria:**
- [ ] Dashboard loads in < 2 seconds (100k records)
- [ ] Data tab pagination in < 1 second
- [ ] Comments hierarchy in < 1.5 seconds
- [ ] Integration tests with synthetic 100k dataset pass
- [ ] Browser performance metrics logged

**References:**
- Bugfix spec: Requirements 2.3.1-2.3.6
- Design: Section 3 (DTO Projections), Section 5 (Consolidated API)
- Tasks: Task 3, Task 5

---

### BUG-004: System Unusable Beyond 40k Records 📈🔴

**Priority:** CRITICAL  
**Status:** ⏳ **NOT VERIFIED** - Composite indexes, lineage archival, and PostgreSQL settings implemented; scale validation pending
**Affects:** System scalability to production data volumes  
**Impact:** System cannot handle target production scale (150k-500k findings)  

**Current Behavior:**
- System performs acceptably with 20k-40k findings
- Performance degrades exponentially beyond 40k records
- Query times exceed 30 seconds with 100k findings
- Database file size grows unbounded with historical data
- H2 file-based database becomes bottleneck

**Expected Behavior:**
- System handles 500k findings with query times < 3 seconds
- Dashboard and data queries remain fast regardless of total database size
- Historical snapshots archived after retention period
- PostgreSQL production database with proper indexing

**Root Cause Analysis:**
1. **Missing Composite Indexes:** Only single-column indexes exist
2. **Full Table Scans:** Queries filter by (report_type, lifecycle_state, risk_rating) without composite index
3. **Unbounded Growth:** No archival strategy; all historical data remains in active tables
4. **H2 Limitations:** File-based H2 not optimized for large datasets
5. **Query Complexity:** Joins on large observation/event tables without proper indexes

**Technical Details:**
- Current schema has separate finding, reconciliation, and batch-presence tables for each report family.
- The current optimization migration adds report-table indexes over lifecycle/risk/time, last-seen batch/state, reconciliation batch/event/time, and finding/batch/classification.
- Growth rate: ~50k new observations per weekly upload.

**Implementation Plan:**

✅ **Task 2: Composite Indexes** (Week 1, Day 3)
- Add H2 and PostgreSQL V3 migrations under `db/migration/h2` and `db/migration/postgresql`.
- Index report-specific finding lifecycle/risk/update time and last-seen batch/state; index reconciliation batch/event/time and finding/batch/classification lookups.
- Migration names differ only where the dialect label or SQL requires it.
- **Test:** Query plan analysis shows index usage

✅ **Task 7: Data Archival** (Week 3, Day 1-2)
- Create archive table migrations (`*_finding_archive`, `*_observation_archive`, `*_event_archive`)
- Implement `FindingArchivalService` with scheduled job
- Configure retention period (default: 365 days)
- **Test:** Active tables remain under 100k rows after archival

✅ **Task 8: PostgreSQL Migration** (Week 3, Day 3-4)
- Add HikariCP connection pool configuration
- Maintain separate H2 and PostgreSQL V1–V4 migrations for the current schema
- Run migrations on a PostgreSQL test instance (not available in this environment yet)
- Execute EXPLAIN ANALYZE on key queries
- Load test with 500k synthetic findings
- **Test:** PostgreSQL performance meets targets

**Validation Criteria:**
- [ ] Query times < 3 seconds for 500k findings
- [ ] Composite indexes verified with EXPLAIN ANALYZE (H2 and PostgreSQL)
- [ ] Archival job runs successfully, moves data without loss
- [ ] Active tables stay under 100k rows with 12-month retention
- [ ] PostgreSQL load test passes with 500k synthetic data
- [ ] Connection pool handles concurrent requests efficiently

**References:**
- Bugfix spec: Requirements 2.4.1-2.4.6
- Design: Section 2 (Indexes), Section 6 (Archival), Section 7 (PostgreSQL)
- Tasks: Task 2, Task 7, Task 8

---

## Implementation Tracker

### Week 1 - Critical Path ⚡

| Task | Priority | Status | Owner | Estimated | Actual |
|------|----------|--------|-------|-----------|--------|
| **Task 1:** Enrichment cache | CRITICAL | ✅ Implemented; validation pending | Codex | 2 days | Run-scoped cache and batch persistence wired |
| **Task 2:** Composite indexes | HIGH | ✅ Implemented; migration validation pending | Codex | 1 day | H2/PostgreSQL V3 migrations added |
| **Task 9:** Regression tests | CRITICAL | ⚠️ Test run complete; failures documented | User | 2 days | Full suite exposes cache, import response, view fixture, golden fixture, and profile/migration issues |

**Week 1 Goal:** Fix BUG-001 (enrichment speed) and prevent regressions

**Task 1 implementation (2026-12-09):** Added run-scoped memoization around target, owner, and application batch lookups, wired bulk CMDB record loading through the cache, and added run-end cache statistics. The enrichment lineage repository already uses JDBC `batchUpdate()` for result persistence. Performance targets and regression behavior remain unmeasured for the user validation pass.

---

### Week 2 - Query Optimization 🚀

| Task | Priority | Status | Owner | Estimated | Actual |
|------|----------|--------|-------|-----------|--------|
| **Task 3:** DTO projections | HIGH | ✅ Implemented; validation pending | Codex | 2 days | Paged DTO SQL now selects only mapped columns |
| **Task 4:** Dashboard consistency | HIGH | ✅ Implemented; validation pending | Codex | 1 day | Shared dashboard filters and population validator |
| **Task 5:** Consolidated API | MEDIUM | ✅ Implemented; validation pending | Codex | 1 day | New full dashboard endpoint wired to report UI |
| **Task 6:** Performance monitoring | MEDIUM | ✅ Implemented; validation pending | Codex | 1 day | Configurable slow-operation thresholds |

**Week 2 Goal:** Fix BUG-002 (data consistency) and BUG-003 (page speed)

---

### Week 3 - Production Readiness 🎯

| Task | Priority | Status | Owner | Estimated | Actual |
|------|----------|--------|-------|-----------|--------|
| **Task 7:** Data archival | MEDIUM | ✅ Implemented; validation pending | Codex | 2 days | Scheduled archival, archive views, admin API |
| **Task 8:** PostgreSQL prep | HIGH | ✅ Implemented; database validation pending | Codex | 2 days | HikariCP and pgjdbc batch/prepared statement settings |
| **Task 10:** Documentation | LOW | ✅ Implemented | Codex | 1 day | Architecture, config, runbook, validation guide updated |

**Week 3 Goal:** Fix BUG-004 (scalability) and prepare for UAT

**Implementation record (2026-12-09):** Task 1 now memoizes batch resolver results per pinned dataset/version for the full enrichment run, including misses, reuses CMDB records loaded by `findAllById`, and logs cache statistics. `ReportRecordEnrichmentRepository.saveAll()` already uses JDBC `batchUpdate()`. This is run-scoped incremental caching; it does not materialize the full CMDB inventory at run start. Task 2 added report-specific indexes for dashboard, last-seen, reconciliation timeline, and presence access. Task 3 narrows paged data/history projections. Task 4 centralizes dashboard filter values and logs population mismatches among dashboard aggregations. The “Accepted report rows by snapshot” chart measures imports, not the same population as current dashboard finding counts, so it must not be treated as a finding-count consistency check. Task 5 adds `/api/reports/{reportType}/dashboard/full` and uses it for the initial report dashboard load. Task 6 adds configurable slow-operation thresholds. Task 7 archives old event/change/presence rows with combined read views and administrator archive access. Task 8 configures PostgreSQL HikariCP and pgjdbc prepared statement/batch options. Task 9's full regression suite has now run; follow-up failures are itemized in the test evidence below. Performance benchmarks and PostgreSQL migration measurements remain unperformed.

---

## Testing Strategy

### Execution Order
1. Resolve test contract and fixture failures listed under Latest Test Evidence before treating the backend suite as a reliable regression gate.
2. Run unit and integration regression checks against clean H2 databases, including reconciliation, enrichment cache behavior, import response/activation semantics, data scope, archives, and exports.
3. Apply and validate all migration versions against both H2 and a disposable PostgreSQL database; verify archive union reads before and after archiving.
4. Measure 10k, 50k, 100k, and 500k datasets with the success criteria below. Capture dataset shape, warm/cold cache, query count, elapsed time, and memory so runs are comparable.
5. Only report BUG-001 through BUG-004 as resolved when the stated targets are met and the regression suite is green.

### Unit Tests (Per Task)
- Each new class gets unit tests
- Mock external dependencies
- Cover edge cases (null values, empty collections, etc.)
- Target: > 80% code coverage for new code

### Integration Tests (Per Phase)
- Test with synthetic data (10k, 50k, 100k, 500k records)
- Measure actual performance against targets
- Use in-memory H2 for fast test execution
- Validate on real PostgreSQL instance before migration

### Regression Tests (Task 9 - Critical)
Write tests verifying these behaviors are UNCHANGED:
- [ ] Reconciliation classifications (NEW, EXISTING_OPEN, REOPENED, etc.)
- [ ] User scope restrictions (USER sees only assigned IPs/applications)
- [ ] Transactional integrity (failed enrichment doesn't leave partial data)
- [ ] CMDB version consistency (enrichment uses correct pinned versions)
- [ ] Data tab columns (all 26/25/10 columns display correctly)
- [ ] Filter preservation (filters maintained across tab navigation)
- [ ] Comment audit trail (actor, timestamp recorded correctly)
- [ ] Excel export structure (correct sheet order and columns)
- [ ] Import failure handling (diagnostics retained, batch not activated)
- [ ] Streaming file parsing (large files processed without full load)
- [ ] Duplicate UID detection (flags identity issues correctly)
- [ ] CMDB version history (activation history preserved)

### Performance Benchmarks
Create synthetic datasets:
- **Small:** 10k findings (baseline, quick validation)
- **Medium:** 50k findings (enrichment target)
- **Large:** 100k findings (dashboard/query target)
- **Stress:** 500k findings (production scale target)

Measure and log:
- Enrichment duration (target: < 3 min for 50k)
- Dashboard load time (target: < 2 sec for 100k)
- Data pagination (target: < 1 sec)
- Per-report trend query (target: < 1.5 sec)
- Comments hierarchy (target: < 1.5 sec)

---

## Rollback Plan

Each task is designed to be rollback-safe:

**Database Migrations:** Additive only
- New indexes added, old ones preserved
- New archive tables created, active tables unchanged
- Can be rolled back via Flyway if needed

**Code Changes:** Incremental
- New classes added alongside old ones
- Old code paths remain functional during transition
- Feature flags control new optimizations

**Rollback Steps:**
1. Revert code to previous commit
2. Keep database migrations (they're additive and safe)
3. Remove feature flags enabling new optimizations
4. Restart application

**Data Safety:**
- Original uploaded files always retained
- Enrichment runs preserve CMDB version references
- Audit trail maintains complete history
- Failed operations logged with correlation IDs

---

## Success Metrics (Target vs Actual)

| Metric | Current | Target | Actual | Status |
|--------|---------|--------|--------|--------|
| Enrichment time (50k) | 25 min | < 3 min | Pending user validation | ⏳ Not measured |
| Dashboard load (100k) | 15 sec | < 2 sec | Pending user validation | ⏳ Not measured |
| Data page query | 10 sec | < 1 sec | Pending user validation | ⏳ Not measured |
| Dashboard consistency | Mismatched | 100% match | Pending user validation | ⏳ Not measured |
| Scalability ceiling | 40k records | 500k records | Pending user validation | ⏳ Not measured |
| Backend tests passing | 147/147 baseline | All tests green | 175 passed; 15 failed; 4 errors; 3 skipped | ❌ Regression issues remain |

**Update this table as tasks complete!**

### Latest migration and test evidence — 2026-12-09

The current migration chain is a redesigned current-schema V1 baseline plus V2 normalized CMDB lookup, V3 performance indexes, and V4 historical archives. H2 and PostgreSQL have separate migration directories. Do not restore the retired V1–V23 schema chain as the active schema: it does not match the current table model. The old local H2 database was only inspected and was not modified.

Backend production and test sources compile. A clean migration-focused run passed 4 tests: H2 V1–V4 applied to clean in-memory databases, the application schema validated, and the H2/PostgreSQL script parity assertions passed. The earlier full Maven suite ran 197 tests: 175 passed, 15 failed, 4 errored, and 3 skipped. Follow-up items from that run:

1. **Import response contract:** 7 `ImportControllerIntegrationTest` cases expect `COMMITTED`, while the current asynchronous reconciliation path returns `RECONCILING`.
2. **Cache test drift:** 7 failures and 2 errors in `EnrichmentRunCacheTest`; those tests stub the former repository-based preloading flow and old cache statistics/bulk retrieval behavior. Confirm whether to update the tests for the new implementation or restore compatibility where the contract remains required.
3. **Archive view fixture:** `FourSnapshotComparisonRepositoryTest` creates only live tables, but the query now reads `wiz_va_batch_presence_all`; its standalone fixture needs the V4 union view or the migration.
4. **Golden-master fixture:** `GoldenMasterCaptureTest` expects three asset datasets, but its unchanged-app fixture currently exposes zero.
5. **Profile/migration mismatch — fixed:** the H2 console test now explicitly uses H2 migrations while retaining the `prod` security profile. It passed in the focused rerun.

Frontend validation passed: `npm test` (10/10) and `npm run build`. Vite reports the generated JS bundle at 1.27 MB (418 KB gzip), above its 500 KB advisory threshold. The PostgreSQL migration scripts were compared statically against H2, including the PostgreSQL-native `gen_random_uuid()` default, but no PostgreSQL server was available for live execution. No 50k/500k load test or performance benchmark was run; BUG-001 through BUG-004 remain unverified against their production targets.

---

## Related Documentation

**Specifications:**
- Bugfix spec: `.kiro/specs/vapt-performance-optimization/bugfix.md`
- Design doc: `.kiro/specs/vapt-performance-optimization/design.md`
- Tasks (detailed): `.kiro/specs/vapt-performance-optimization/tasks.md`
- **Tasks (consolidated):** `.kiro/specs/vapt-performance-optimization/tasks-consolidated.md` ⭐

**Project Docs:**
- `HANDOFF.md` - Current system status
- `PRD.md` - Product requirements
- `ARCHITECTURE.md` - Technical architecture
- `README.md` - Setup instructions

**Code Locations:**
- Enrichment: `vapt-management-web-service/src/main/java/com/company/vapt/enrichment/service/`
- Finding: `vapt-management-web-service/src/main/java/com/company/vapt/finding/`
- Migrations: `vapt-management-web-service/src/main/resources/db/migration/`

---

## Notes

- All 4 bugs are **production blockers** - must be fixed before UAT
- Specifications are complete and trustworthy
- Task 1 (Enrichment cache) provides the biggest performance gain
- Task 9 (Regression tests) protects against breaking existing functionality
- PostgreSQL migration happens after H2 optimizations are validated
- Phase 10 (Documentation) is safe and can be done last

**Last verified:** 2026-12-09  
**Next review date:** After completing Week 1 critical path  

---

**Keep this file updated as implementation progresses!**
