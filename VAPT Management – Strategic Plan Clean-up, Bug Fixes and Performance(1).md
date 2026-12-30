# VAPT Management — Strategic Plan v2

**Scope:** ingestion, reconciliation, Dashboard, Comments, Data tabs, refresh behaviour, and the supporting codebase clean-up.

**Status:** proposed implementation plan. This document is not evidence that any code or database change has already been applied.

**Planning basis:** the supplied backend/frontend source review and the current application direction discussed after that review. The application was not executed as part of preparing this revision. Findings about code paths, timings, and schema must therefore be revalidated against the current branch before implementation.

---

## 0. Executive direction

The immediate problem is not simply that the upload chunk size is too small. The observed 20–30 minute reconciliation time for roughly 150,000 rows, slow Dashboard/Comments/Data tabs, and stale UI after upload point to three connected areas:

1. **Ingestion and reconciliation:** expensive per-row work, missing or mismatched indexes, repeated database lookups, write amplification, and a long-running transaction.
2. **Read paths:** queries reading more rows/columns than the active report needs, repeated aggregates, expensive comments grouping, and broad filtering/pagination.
3. **Application lifecycle:** a long synchronous HTTP request and refresh logic that does not notify every tab or other users when a report becomes active.

The plan is deliberately ordered around correctness first. **Do not introduce independently committed reconciliation chunks until readers are guaranteed to see only a complete, committed snapshot.** An `is_active` flag alone is not enough if chunk processing mutates rows that current readers can already query.

### Recommended delivery order

| Order | Workstream | Outcome |
|---|---|---|
| 0 | Baseline and safety | Reproducible tests, timings, query plans, known behaviour |
| 1 | Correctness contracts | Snapshot semantics, AppSec identity, current Dashboard behaviour, authorization |
| 2 | Low-risk query/index fixes | Remove verified avoidable scans and repeated work |
| 3 | Snapshot-safe reconciliation design | Partial work remains invisible; activation is atomic |
| 4 | Durable asynchronous import | Upload returns quickly; progress, retry and recovery work |
| 5 | Reconciliation optimization | Fewer round trips and writes; bounded memory |
| 6 | Read-model and tab optimization | Fast Dashboard, Comments and Data queries |
| 7 | Frontend refresh and consistency | All tabs and other users converge on the active snapshot |
| 8 | Cleanup, observability and release | Maintainable code, operational runbook, measured UAT release |

This sequence intentionally moves the original “quick chunk commits” proposal later. Index-only improvements can be delivered earlier, but transaction-boundary changes depend on the snapshot-isolation design.

---

## 1. Current project assumptions and source of truth

Treat these as working assumptions from the supplied source review, not as a substitute for checking the latest branch:

- The application uses a per-report schema for six report types, with report-specific staging, finding, presence, reconciliation, change, comment, remediation, RCA and enrichment-lineage tables, plus shared tables.
- `Finding` and `ReportSection` were identified as read-only SQL projections (`@Subselect`) in the reviewed source, not necessarily physical tables. Recheck their current mappings and usages before changing them.
- AppSec identity is **Record Id / `record_id`**. The other report types use their configured UID identity. Do not generalize AppSec to UID matching.
- The **current Dashboard implementation and the newer Dashboard/AppSec decisions are authoritative**. Older Markdown specifications may be stale. In particular, do not reintroduce old two-snapshot selectors, old comments-pivot layouts, or SLA views merely because an older spec mentions them.
- The current AppSec Dashboard displays Severity. Preserve this current behaviour unless a newer, explicit product decision changes it.
- Existing H2-based local development and PostgreSQL UAT/production are different database environments. H2 PostgreSQL mode is useful for local feedback, but it is not proof of PostgreSQL query-planner, locking, JSON, index, or transaction behaviour.

### Mandatory behaviour contract before implementation

Create or update `docs/requirements/current-behaviour.md` from the running application and current product decisions. It must define:

- The current Dashboard cards, metrics, filters, chart dimensions, comparison/snapshot behaviour and report-specific differences.
- AppSec-specific identity, severity aggregation, access restrictions and any report-specific display rules.
- Comments tab hierarchy, grouping keys, comment counts, latest-comment behaviour and drill-down levels as currently intended.
- Data tab columns, detail payload, sorting, filters and pagination.
- What makes an uploaded file a complete snapshot versus a partial/incomplete upload.
- Which data is expected to remain historical and which data is considered current.
- User-scope and role rules for every tab, export, search, comparison and background-job status endpoint.

**Exit check:** product behaviour is written down and reviewed. No performance refactor is allowed to silently change Dashboard/AppSec semantics.

---

## 2. Performance goals and measurement rules

The following are **target goals**, not guarantees:

- Import approximately 150,000 rows in under 5 minutes.
- Import approximately 500,000 rows in under 15 minutes.
- First useful page of Dashboard, Comments and Data in approximately 1 second at 500,000 rows.
- When an import is committed, every open tab eventually displays the new active snapshot without a manual page reload.

The reported current reconciliation baseline is approximately 20–30 minutes for 150,000 rows. Therefore, the 5-minute target requires roughly a 4–6x improvement against that baseline. We must not describe a smaller improvement as meeting the target.

### Benchmark definition

Every benchmark must record:

- Dataset row count, report type, duplicate identity rate, null/invalid identity rate, changed-row ratio and CMDB match ratio.
- Hardware/CPU/RAM, JVM version and heap, application build, database version/configuration and database location.
- Cold versus warm run, concurrent users/imports, and whether caches are populated.
- Per-stage duration: upload/save, parse, stage insert, enrichment, identity matching, reconciliation, history/presence writes, activation and summary generation.
- API p50/p95/p99 and response size for Dashboard, Comments, Data and reconciliation comparison endpoints.
- Query plans and actual rows scanned/returned for the slowest queries.

Use synthetic data only. Keep a repeatable 150k and 500k dataset generator and fixed seeds so before/after results are comparable. Record results in `docs/perf-baseline.md` and `docs/perf-results/`.

**Database validation:** run fast feedback tests on H2. Run PostgreSQL integration/performance validation in approved CI or UAT. H2 compatibility mode is not a substitute for PostgreSQL validation. If PostgreSQL is unavailable locally, do not claim that a query plan or transaction design is production-verified.

**Exit check:** the baseline can be repeated by another developer and produces comparable measurements.

---

## 3. Findings to validate before optimizing

The source review identified the following likely bottlenecks. Treat each as a hypothesis until confirmed on the latest branch with SQL logging, profiling or an execution plan.

### 3.1 Ingestion and reconciliation

1. **Enrichment-lineage lookup/update may scan a batch repeatedly.** `linkFindings` was reported to update lineage by `(batch_id, source_row_number)`, while the existing indexes appeared to use other column combinations. Verify the actual SQL and indexes for every report table.
2. **Stage identity counting may scan the batch.** `countIdentities` was reported to filter by `batch_id` plus identity (`source_uid`, or `record_id` for AppSec). Verify indexes and generated SQL.
3. **The reconciliation transaction may cover the entire run.** The reviewed implementation appeared to use a long outer transaction and worker methods with default `REQUIRED` propagation. If confirmed, chunk checkpoints are not independently durable and locks may be held for the full run.
4. **Upload processing may be synchronous.** The reviewed controller appeared to parse, enrich and reconcile inside the HTTP request. Confirm the latest endpoint flow and timeout settings.
5. **Write amplification may be high.** The reviewed path appeared to update findings even when business values had not changed, track large `source_values` JSON in change history, and write presence/event rows for every input row. Measure writes per input row before changing semantics.
6. **CMDB enrichment may issue repeated lookup queries.** Internal VA was reported to make approximately 24 inventory lookup queries per 250-row chunk. Confirm the current query count and inventory size.
7. **Do not assume staging batch inserts are missing.** The reviewed implementation already appeared to use JDBC batch inserts. Measure batch size, flush frequency, driver behaviour and actual insert throughput before proposing a replacement.

### 3.2 Dashboard, Comments and Data reads

1. **Current-snapshot semantics may be unclear in read queries.** Some queries were reported to read all finding rows, including older snapshots. Confirm whether each endpoint intentionally returns current data, history, or a comparison. This is both a performance and correctness concern.
2. **Optional filters may prevent index use.** Predicates such as `lower(column) = lower(:value)` combined with `(:value is null OR ...)` can produce poor plans. Verify actual plans on the target database before adding helper columns or changing predicates.
3. **Dashboard may run many independent aggregates.** The reviewed service appeared to call nine column aggregates plus lifecycle and remediation aggregates. Confirm which cards/metrics are still present in the current Dashboard and count actual queries.
4. **Comments grouping may multiply rows.** The reviewed pivot appeared to join comments to findings, use multiple `COUNT(DISTINCT ...)` expressions and correlated subqueries. Re-check against the current Comments tab design before replacing it.
5. **Reconciliation comparison may repeat the same CTE work.** The reviewed repository appeared to rebuild a pivot for counts, identity count and page retrieval. Verify whether the current four-snapshot comparison still uses this path.
6. **Data tab may fetch wide rows.** The reviewed query appeared to select `f.*`, including large JSON/result columns, and count all matching rows on every page. Confirm current projection and payload requirements.
7. **Text search over JSON may be expensive.** Verify the actual search use cases and whether users need substring search across arbitrary source values or only structured field filters.

### 3.3 Refresh and stale UI

The reviewed frontend had several likely gaps:

- The Reconciliation card did not appear to receive the same refresh signal as other Dashboard cards.
- Some Dashboard refreshes depended on the upload HTTP request returning `COMMITTED`.
- Data and Comments did not appear to refresh consistently after upload.
- A different user/session could continue seeing stale data because there was no shared active-snapshot version check.

Confirm the latest component tree and API contracts. The desired behaviour is defined in Phase 7 below.

---

## 4. Phase 0 — Safety net and baseline

**Estimated effort:** 1–2 days, depending on existing test health.

### Learn first

A performance change is only useful if it improves a reproducible workload without breaking correctness. A baseline also prevents optimizing the wrong layer.

### Apply

1. Run the full backend test suite and frontend tests/build on the current branch. Save the exact commands, environment and failures.
2. Verify application startup on the supported local H2 profile. Resolve or document startup blockers before refactoring.
3. Check Flyway locations and migration history in each profile. Do not delete or merge migration folders until the active locations, version history and SQL differences are verified.
4. Generate fixed synthetic 150k and 500k datasets for each important report shape, including AppSec `record_id` identity cases.
5. Run the benchmark defined in Section 2. Record import stage timings and API p50/p95/p99.
6. Capture query plans for the slowest ingestion and read queries on H2. Capture PostgreSQL plans in approved CI/UAT when available.
7. Add correctness fixtures for duplicate IDs, missing IDs, partial snapshots, complete snapshots, changed/unchanged rows, reopen/resolution and authorization scope.

### Exit criteria

- Baseline report committed.
- Test/build status known.
- Current behaviour contract from Section 1 reviewed.
- No unexplained migration/startup issue hidden by proceeding to later phases.

---

## 5. Phase 1 — Low-risk correctness and query/index fixes

**Estimated effort:** 2–4 days after baseline; actual order depends on measured bottlenecks.

### Learn first

A composite index is useful when its leading columns match the query predicates. It is not automatically beneficial: indexes consume disk and slow inserts/updates. Add only indexes supported by measured query plans.

### Apply

1. For each report type, verify the lineage update SQL and add an index matching its actual lookup predicate. The candidate from the review is `(batch_id, source_row_number)` on each report's enrichment-lineage table.
2. Verify the stage identity lookup and add a composite index matching `(batch_id, identity_column)`. Use `record_id` for AppSec and the configured UID column for other report types.
3. Check index selectivity, uniqueness requirements and existing overlapping indexes. Do not add duplicate or redundant indexes.
4. Use a new Flyway migration for any schema change that may already have been applied in a shared environment. Never edit an applied migration. Confirm the correct dialect-specific migration location first.
5. Replace avoidable N+1 CMDB lookups only if profiling confirms them. A bounded per-run lookup cache or preload map is a low-risk first option when inventory data is small and can be read consistently.
6. Fix isolated frontend refresh wiring only where it does not depend on a new import lifecycle; the full cross-tab refresh is Phase 7.

### Verification

- Compare query plans and rows scanned before/after.
- Re-run import and read benchmarks.
- Verify all six report types, especially AppSec identity.
- Confirm insert/update performance did not regress materially.

### Exit criteria

The targeted query no longer performs the avoidable batch-wide scan, and measurable improvement is visible without changing lifecycle or snapshot behaviour.

---

## 6. Phase 2 — Design snapshot-safe reconciliation before chunk commits

**Estimated effort:** 3–5 days for design/prototype and tests; implementation effort depends on current schema.

**Critical dependency**

### Why this phase comes before chunk transactions

A long transaction has drawbacks, but it provides one important property: readers do not observe half of its uncommitted writes. If we split it into independently committed chunks and those chunks update the same finding rows used by current reads, users can see a mixture of old and new data. Flipping an `is_active` flag at the end does not solve that if the data itself was already modified in-place and read queries do not isolate by version.

### Required design outcome

Reconciliation must build a **pending snapshot/version** that is invisible to normal read APIs until the entire import passes validation. At activation, a small atomic transaction changes the report's active snapshot/version pointer. Readers resolve that pointer and consistently query only that version.

Preferred design direction to evaluate against the existing schema:

- Treat each imported report batch as a versioned snapshot.
- Keep batch-scoped staging and reconciliation output isolated from the currently active snapshot.
- Represent snapshot membership explicitly, potentially by extending/reusing the existing batch-presence model if its semantics support it.
- Make read queries use one resolved `active_batch_id` / snapshot version for the full request.
- Atomically update the active pointer only after all chunks, validation, required summaries and reconciliation checks succeed.
- Preserve stable finding identity for user-owned data such as comments, RCA and remediation actions. Do not duplicate or orphan user-entered data merely because a new snapshot is created.
- Define how missing findings, partial uploads, failed uploads and rollback to the previous active snapshot behave.

The exact table design must be selected only after reviewing the current schema and foreign keys. Do not blindly add a second finding table or assume existing `_batch_presence` already provides complete isolation.

### Transaction model after isolation is proven

1. Create a durable import/reconciliation run record.
2. Process a bounded chunk in a separate Spring bean/transaction (`REQUIRES_NEW` only where the transaction boundary is intentional and tested).
3. Persist the chunk checkpoint in the same transaction as that chunk's output.
4. Make every chunk idempotent so retrying a completed chunk cannot duplicate events or presence rows.
5. Validate counts, identity uniqueness, completeness and required business rules.
6. Build/refresh the pending snapshot's read summaries.
7. In one short transaction, switch the active snapshot pointer and mark the batch committed.
8. If any step fails before activation, leave the previous snapshot active and mark the pending batch retryable/failed. Cleanup pending data asynchronously under a retention policy.

### Tests that must pass before enabling chunk commits

- A reader during an in-progress import sees only the old complete snapshot.
- A reader after activation sees only the new complete snapshot.
- A crash between chunks leaves the old snapshot active.
- A crash after all chunks but before activation leaves the old snapshot active and allows safe retry.
- A crash/exception during activation cannot produce two active snapshots.
- Retrying a chunk does not duplicate reconciliation events, presence records or change history.
- A partial snapshot never resolves/closes findings that are absent from that partial file.
- A complete snapshot applies the intended missing-finding lifecycle rules.
- Comments, RCA and remediation actions remain attached to the correct stable finding identity.
- Scoped users cannot read another scope's data through any snapshot-aware endpoint.

### Exit criteria

An architecture decision record (`docs/adr/`) documents the selected model, and automated tests prove snapshot isolation and atomic activation. **Do not proceed with independently committed chunks until this exit check passes.**

---

## 7. Phase 3 — Durable asynchronous import lifecycle

**Estimated effort:** 3–5 days.

### Learn first

HTTP requests are a poor place to run work that can take minutes. The request should create a job and return; a worker should own the lifecycle. A background thread alone is not durable: process restart can lose in-memory work.

### Backend design

1. Change the upload endpoint to validate and persist the upload, create a job/batch in `QUEUED`, and return `202 Accepted` with a `batchId` and status URL.
2. Use a bounded `TaskExecutor`; enforce the agreed concurrency rule (initially one active import per report type unless product/DB testing supports more).
3. Store job state in the database. At minimum: `QUEUED`, `RUNNING`, `COMMITTING`, `COMMITTED`, `FAILED_RETRYABLE`, `FAILED_FINAL`, and `CANCELLED` where cancellation is supported.
4. Persist current stage, rows processed/total when known, timestamps, attempt count, last error category and checkpoint.
5. Claim jobs atomically so multiple application instances cannot process the same job concurrently. Use a lease/heartbeat with expiry and owner identity if workers can crash.
6. On startup, recover expired `RUNNING` jobs safely. Do not blindly mark every running job failed if another instance may still own a valid lease.
7. Add retry rules, max attempts, idempotency keys/checksum handling and cleanup/retention for uploaded files and abandoned pending snapshots.
8. Secure job-status endpoints with the same report scope and role checks as the underlying data. A user must not learn another user's upload filename, row counts or error details.

### Frontend design

1. After upload, retain the `batchId` and poll its status endpoint (initial interval around 2–3 seconds; backoff when appropriate).
2. Display current stage, progress when reliable, terminal state and a safe error message.
3. Do not infer completion from HTTP upload completion. Only the backend's committed state means the active snapshot has changed.
4. Browser closure must not cancel the server job.
5. Prevent duplicate submissions while the same file/job is already active, unless the product explicitly permits parallel imports.

### Exit criteria

- Upload request returns promptly (target under 2 seconds for job creation, excluding unavoidable file transfer).
- Browser disconnect does not stop the job.
- Restart recovery and retry tests pass.
- Duplicate submissions are safely handled.
- Progress/status is correctly scoped and does not leak sensitive data.

---

## 8. Phase 4 — Reconciliation throughput optimization

**Estimated effort:** 1–2 weeks; prioritize by measured stage duration.

### Learn first

The main cost at scale is often repeated work: many database round trips, repeated parsing/normalization, and writes that do not change business state. Set-based database operations can help, but only when their semantics match the existing lifecycle rules.

### Apply in measured increments

1. **CMDB enrichment:** if inventories are small, bounded and stable for the duration of a run, load only the required normalized keys into maps once per run. Normalize IP/host/FQDN consistently. Track inventory version/time so a run is reproducible. If inventories are too large, use batched database joins/lookups instead of unbounded heap maps.
2. **Row hashing:** use the existing `row_hash` only after defining canonical business fields and normalization. Exclude volatile timestamps, import metadata and fields whose change must still trigger lifecycle/audit work. Hash equality must not bypass presence/last-seen updates or required audit records.
3. **Skip unchanged writes:** for unchanged business content, avoid rewriting large JSON and change-history payloads. Still update snapshot membership/presence and last-seen semantics required by the model.
4. **Set-based reconciliation:** evaluate `INSERT ... SELECT` / joins for NEW, CARRIED, REOPENED and MISSING classification. First write truth-table tests for current lifecycle behaviour; retain Java processing where rules are complex or dialect portability is poor.
5. **History volume:** write change events for meaningful business transitions, not every unchanged row. Preserve audit requirements and do not remove events needed by downstream consumers.
6. **Large JSON history:** avoid copying full `source_values` into every change record unless the audit requirement explicitly needs it. Prefer a documented set of business-field diffs or a reference to immutable snapshot data.
7. **Batch insert path:** measure the existing JDBC batching before changing it. Tune batch size and flush cadence. Validate JDBC driver behaviour. PostgreSQL `reWriteBatchedInserts=true` may be used in PostgreSQL configuration if supported, but it must not be assumed to affect H2.
8. **XLSX parsing:** retain streaming/SAX parsing. Confirm no intermediate list holds all 500k parsed rows. Bound parser buffers and reject pathological cell/file sizes safely.
9. **Memory and backpressure:** define maximum upload size, row count, concurrent jobs and per-job heap budget. Avoid loading entire source files or unbounded CMDB data into memory.
10. **Chunk sizing:** benchmark several sizes rather than assuming 250/500/1000 is best. Measure transaction duration, heap, GC, DB round trips and lock time.

### Exit criteria

- Stage timings identify where the improvement came from.
- 150k/500k imports meet agreed targets on the benchmark environment or have a documented gap and next bottleneck.
- No lifecycle, audit, identity or snapshot-isolation regression.
- Peak heap remains bounded and repeatable.

---

## 9. Phase 5 — Read-path architecture for Dashboard, Comments and Data

**Estimated effort:** 1–2 weeks, split into small endpoint-specific PRs.

### Shared read principles

- Resolve the active snapshot once per request and pass that version through all repository queries. Avoid reading a different active version halfway through one response.
- Always apply authorization scope in the database query, not only in the frontend.
- Select only columns required by the current screen. Fetch large JSON/detail payloads only when the user opens a record.
- Use stable sorting with a unique tie-breaker.
- Add indexes based on actual filters, sort order and query plans; avoid indexing every column.
- Keep current-state queries separate from historical/audit queries so the meaning is explicit.

### 9.1 Dashboard

1. Inventory every metric/card in the **current Dashboard**, including report-specific behaviour. Do not use the old spec as a replacement for the live design.
2. Record the SQL/API calls made for one Dashboard load and identify duplicated scans.
3. If profiling confirms repeated aggregates, calculate compatible metrics in fewer grouped queries or maintain a versioned `dashboard_summary` for the active snapshot.
4. Build summaries from the pending snapshot before activation, then switch the active pointer and summary version atomically. A Dashboard must never combine summary data from one batch with finding data from another.
5. For filtered Dashboard views, compare a grouped query against summary tables/materialized aggregates. Cache only when the cache key includes report type, active snapshot, user scope and all filters.
6. Preserve the current AppSec Severity chart/aggregation and any AppSec-only rules. Add tests that fail if AppSec accidentally uses UID identity or another report's grouping logic.
7. Avoid a single generic query if report types have materially different semantics. Share code only where the data contract is genuinely the same.

### 9.2 Comments

1. Confirm the current three-level drill-down and grouping keys from the running UI/current decision.
2. Separate finding/group aggregation from comment aggregation when this prevents row multiplication.
3. Aggregate comment counts in one query at the required grouping level.
4. Fetch latest comment with a tested window-function query or maintain denormalized `latest_comment_*` fields on comment writes. Compare portability and write complexity before choosing.
5. Keep comment author, timestamp, scope and permission checks correct. A read optimization must not expose comments from out-of-scope findings.
6. Add tests for findings with zero comments, multiple comments, deleted/edited comments if supported, and duplicate grouping values.

### 9.3 Data tab

1. Replace broad `SELECT f.*` projections with explicit list-page columns.
2. Fetch `source_values`/large results only for the record detail view or when the user explicitly expands a row.
3. Use keyset pagination for deep/high-volume lists where possible. The cursor must contain the complete sort key plus a unique tie-breaker; `id > :lastId` is valid only when the list is sorted by that ID.
4. Keep a stable filter/sort contract. If arbitrary page-number navigation is required, document the trade-off and consider a capped offset strategy.
5. Avoid an expensive exact `COUNT(*)` on every request if the UI can use a cached/versioned count or `hasNext`. If an exact count is required, compute/cache it by active snapshot + filter + scope and invalidate on activation.
6. Replace `%q%` over serialized JSON only after defining the search requirement. Prefer indexed structured columns for common filters. If true arbitrary substring search is required, evaluate a dedicated search strategy with database-specific support and a fallback for H2.

### 9.4 Repository/service structure

Refactor only as the relevant query is changed. Candidate separation from the reviewed code:

- `DashboardQueryRepository` for Dashboard aggregates.
- `CommentQueryRepository` / `CommentPivotRepository` for Comments aggregation.
- `FindingSearchRepository` for Data list/detail search.
- A dedicated comparison repository for the current reconciliation comparison card.

Do not perform a large package/class rename before the baseline and query behaviour tests exist.

### Exit criteria

- Each tab has endpoint-level p50/p95/p99 and query-count measurements.
- Current UI behaviour and authorization tests pass.
- First-page responses do not transfer large JSON unnecessarily.
- Active snapshot consistency is proven across all queries in a tab response.

---

## 10. Phase 6 — Frontend refresh and cross-user consistency

**Estimated effort:** 3–5 days.

### Desired lifecycle

1. Upload creates a batch/job and returns its identifier.
2. Uploading user polls job status.
3. Worker completes validation and pending snapshot preparation.
4. Backend atomically activates the new snapshot and marks the batch `COMMITTED`.
5. The committed response/event exposes a monotonically increasing `activeSnapshotVersion` (or equivalent) for that report type.
6. The uploading user's Dashboard, Comments, Data and reconciliation comparison queries invalidate/refetch together.
7. Other users detect the changed active version on window focus or a low-frequency status poll (initially 30–60 seconds) and refetch the same report's data.

### Implementation guidance

- Use one shared report-level query/cache key and invalidation strategy. TanStack Query is a reasonable option if already in the stack; otherwise a small shared hook/context is sufficient.
- Avoid independent `refreshKey` state in every card if a shared query cache can provide consistent invalidation.
- Include active snapshot version in query keys or response metadata to prevent stale cache reuse.
- Ensure Reconciliation comparison, Dashboard cards, Comments and Data all refresh from the same committed version.
- Cancel or ignore stale in-flight responses when a newer snapshot version is activated.
- Do not refresh to a pending/in-progress batch.
- Use polling initially. Consider SSE/WebSocket only if measured user needs justify the additional operational complexity.

### Exit criteria

- After commit, all tabs show the new snapshot without manual reload.
- A second logged-in user sees the new version within the agreed polling/focus interval.
- Failed or pending imports do not change displayed active data.
- No stale response overwrites data from a newer active snapshot.

---

## 11. Phase 7 — Edge cases, security and regression coverage

Start these tests in Phase 0 and complete them before release.

### File ingestion

- Missing required columns; reordered, extra or duplicate headers.
- BOM, encoding, CSV delimiter/quote/escape cases.
- Excel dates stored as serial numbers; formulas if supported; blank rows.
- Very long text cells, malformed files, corrupt XLSX, oversized file and decompression-bomb protections.
- Duplicate file/checksum, same file uploaded twice and idempotent retry.

### Identity and lifecycle

- Duplicate identity within one file; blank identity; malformed identity.
- AppSec `record_id` and non-AppSec UID matching.
- Same identity with changed IP/host/application between snapshots.
- Finding disappears and reappears; partial versus complete snapshot; NEW/CARRIED/REOPENED/MISSING/resolved/closed rules.
- RCA approval and remediation transitions; remediation actions on closed findings.
- Ensure unchanged row hash does not skip required presence, last-seen or audit updates.

### Concurrency and recovery

- Two uploads for the same report; uploads for different reports; worker concurrency limit.
- Process restart during parsing, staging, reconciliation, summary creation and activation.
- Retry after an expired worker lease; duplicate worker claim; retry of an already completed chunk.
- Disk full, database unavailable, transaction timeout and cleanup of abandoned temporary files.
- Previous active snapshot remains readable throughout every failed/pending run.

### Security

- Scoped user cannot read another scope through Dashboard, Comments, Data, search, export, comparison, counts or job status.
- AppSec admin-only restrictions are enforced server-side.
- CSRF protection on every state-changing endpoint.
- Upload type/size validation, safe error messages, no stack traces or sensitive source values in logs.
- Background workers use the correct tenant/user/report scope and do not bypass authorization assumptions.

### Exit criteria

All critical tests run in CI. PostgreSQL-specific transaction, migration and query behaviour is exercised in approved PostgreSQL CI/UAT, not inferred from H2 alone.

---

## 12. Phase 8 — Repository cleanup and maintainability

**Estimated effort:** 2–4 days, performed in small PRs after safety tests exist.

Cleanup is intentionally late and incremental. Do not mix broad refactoring with transaction or query changes.

### Candidates from the source review — verify before deletion

- Compare root/H2/PostgreSQL Flyway migrations byte-for-byte and inspect each profile's active `locations`. Keep separate dialect folders if SQL differs. Do not assume duplicate baselines are harmless or safe to remove.
- Keep generated frontend build output out of Git only after confirming the build/sync pipeline recreates it reliably in local, CI and packaging workflows.
- Verify `FindingReconciliationFinalizer.java` has no usages, reflection references, Spring bean discovery implications or tests before deletion.
- Remove empty directories only when they are truly empty and not required by tooling.
- Audit `ReportSection` view/repository usages before removing anything. An enum may be the source of report types, but SQL views can still serve valid query/reporting use cases.
- Remove legacy group-comment branches only after confirming no supported data or migration path depends on them.
- Rename tests by behaviour only when the migration/refactor they describe is complete and their purpose remains covered.
- Move `CHANGES.md` into `docs/` only after preserving relevant operational and migration history.
- Add/refresh root README, `.gitignore`, H2 setup notes, architecture overview, ADRs and runbook if missing.

### Suggested structure (target, not a mandatory mass move)

```text
README.md
.gitignore
docs/
  requirements/
  architecture.md
  adr/
  perf-baseline.md
  perf-results/
  runbook.md
vapt-management-web-service/
  src/
  scripts/perf/
vapt-management-web-app/
  src/
  tests/
```

Keep feature-oriented packages. Separate import orchestration, parsing, enrichment, reconciliation, snapshot activation and read queries by responsibility, but move code only when a concrete change needs it.

### Exit criteria

No behaviour change is hidden inside cleanup PRs; tests/build pass after each small change; repository documentation matches the actual build and runtime setup.

---

## 13. Phase 9 — Observability, UAT and release

**Estimated effort:** 2–3 days plus UAT scheduling.

### Instrumentation

Capture structured metrics for:

- Import job queue wait, total duration, stage durations, rows/sec, rows skipped/changed, retry count and failure category.
- Per-chunk duration, batch size, DB round trips, lock/transaction duration and heap/GC pressure.
- Dashboard/Comments/Data/comparison API latency p50/p95/p99, query count, returned rows and response bytes.
- Active snapshot version, activation duration and summary freshness.

Avoid logging raw uploaded row values, credentials, tokens or sensitive comments. Use correlation IDs (`jobId`, `batchId`, request ID) to connect logs safely.

### Release sequence

1. Run backend/frontend tests and static checks.
2. Run synthetic 150k/500k performance tests.
3. Run PostgreSQL migration/integration tests in approved CI/UAT.
4. Deploy to UAT and capture the same metrics under representative conditions.
5. Verify activation, rollback to previous active snapshot, retry, authorization and all-tab refresh.
6. Compare before/after ratios and absolute UAT timings. Document any gap against targets.
7. Release progressively with a rollback plan and a clear owner for monitoring.

### Operational runbook

`docs/runbook.md` must explain how to:

- Find a queued/running/failed import and inspect its safe diagnostics.
- Identify an expired worker lease and retry safely.
- Confirm the active snapshot version.
- Roll back the active pointer to the previous validated snapshot.
- Clean up abandoned pending batches without deleting active or user-owned data.
- Diagnose slow stages and slow read endpoints.

---

## 14. Key design decisions and trade-offs

### Why not simply increase chunk size?

A larger chunk may reduce commit/round-trip overhead but can increase heap use, lock duration, rollback cost and database pressure. Measure several chunk sizes after snapshot isolation is designed.

### Why not commit each chunk immediately?

Chunk commits make progress durable and reduce transaction size, but they can expose partial data if readers share mutable rows. They are acceptable only after pending snapshot isolation and atomic activation are proven.

### Why asynchronous import?

It frees the HTTP request thread and supports progress/retry after browser closure. It adds job state, worker coordination, leases and operational recovery. An in-memory executor alone is not durable.

### Why polling before WebSockets?

Polling is simpler and usually sufficient for administrative workflows. It adds periodic requests and update latency. SSE/WebSocket can reduce latency but add connection, proxy and multi-instance concerns.

### Why precompute Dashboard summaries?

It shifts repeated aggregation cost from every page load to snapshot activation. It adds summary maintenance and consistency requirements. Summary data must be versioned with the active snapshot and switched atomically.

### Why keyset pagination?

It avoids scanning/discarding many rows for deep offsets. It requires stable ordering and a cursor containing every sort column plus a unique tie-breaker; arbitrary page-number jumps become harder.

### Why not use H2 results as final proof?

H2 is useful for fast local development, but its planner, locking, JSON and SQL behaviour are not identical to PostgreSQL. Use H2 for feedback and PostgreSQL CI/UAT for final validation.

---

## 15. Delivery plan and realistic sequencing

A rough schedule for one developer working part-time; Phase 0 findings may change it.

| Timebox | Focus | Deliverable |
|---|---|---|
| Week 1 | Phase 0 + behaviour contract | Baseline, test status, current Dashboard/AppSec contract |
| Week 2 | Phase 1 | Verified indexes and low-risk query fixes |
| Week 3 | Phase 2 | Snapshot isolation ADR, schema prototype and failure/retry tests |
| Week 4 | Phase 3 | Durable async job lifecycle and progress API/UI |
| Weeks 5–6 | Phase 4 | Reconciliation improvements measured by stage |
| Weeks 7–8 | Phase 5 | Dashboard, Comments and Data query/read-model improvements |
| Week 9 | Phase 6 + Phase 7 | Cross-user refresh, edge-case/security coverage |
| Week 10 | Phase 8 + Phase 9 | Cleanup, runbook, UAT performance validation and release readiness |

Do not use the calendar as a reason to skip an exit criterion. If snapshot isolation takes longer, delay chunk commits rather than accepting mixed-snapshot reads.

---

## 16. Open decisions to resolve during Phase 0–2

1. What is the exact current schema and active-snapshot mechanism in the latest branch? Does the existing batch-presence model provide enough isolation, or is a versioned finding/read model required?
2. Which environments have already applied each Flyway migration? Confirm with Flyway history before changing migration files or locations.
3. What is the exact definition of a complete snapshot, and how is a partial upload identified?
4. Which history must remain queryable, and for how long? What is the retention/cleanup policy for old snapshots and uploaded source files?
5. Which PostgreSQL CI/UAT environment can run migration, query-plan and performance validation?
6. What are the supported upload concurrency limits and maximum file/row sizes?
7. Confirm the latest Dashboard and AppSec behaviour with the current UI/product decision. Older specs should be updated to match, not used to overwrite the current implementation.
8. Confirm whether comments, RCA and remediation actions are attached to a stable finding identity across snapshots and what their retention rules are.

---

## 17. Definition of done

The strategic work is complete only when all of the following are true:

- The 150k/500k benchmark is reproducible and its environment is documented.
- Ingestion runs asynchronously with durable job state, safe retry and restart recovery.
- Reconciliation chunks are independently durable **and** invisible until atomic activation.
- Partial snapshots cannot accidentally resolve/close missing findings.
- AppSec uses `record_id`; other report types use their configured identity.
- Dashboard, Comments, Data and reconciliation comparison use one consistent active snapshot version per request.
- Current Dashboard/AppSec behaviour is preserved and covered by tests.
- All tabs refresh after commit for the uploader and other users within the agreed interval.
- User scope and role restrictions are enforced in every API and background-job path.
- Performance targets are measured on H2 and validated on PostgreSQL UAT/CI; any remaining gap is documented honestly.
- Runbook, ADRs, benchmark results and repository documentation match the shipped implementation.

**Implementation rule:** one small PR per independently reviewable change; each PR states the problem, evidence, behaviour preserved, migration impact, tests run, before/after measurements and rollback plan.
