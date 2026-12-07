# VAPT Management — Overall Optimization and End-to-End Implementation Plan

> **Purpose:** Give the coding agent one complete implementation brief. The agent should implement the required optimizations across the existing application, add automated functional and performance verification, and prepare one local command that runs the complete verification suite. The developer should not need to manually test each area after every individual change.
>
> **Working mode:** Implement the solution end to end. Do not stop after producing an audit, review, recommendations, or a phased proposal. Inspect relevant code just in time while implementing, make the changes, add tests, run the checks available in the development environment, and document anything that cannot be verified locally.

---

## 1. Objective

Optimize the existing VAPT Management application so that large vulnerability assessment and penetration testing reports can be uploaded, parsed, enriched, reconciled, queried, displayed, and exported reliably without excessive memory consumption or an unresponsive user interface.

The application must support reports in the **50,000–200,000+ record range**, with a repeatable way to stress-test larger datasets. Performance improvements must not change agreed business rules, finding identity, mappings, access control, historical snapshots, remediation behaviour, or report output semantics.

The target is an integrated, production-minded implementation covering:

- Report ingestion and parsing
- CMDB enrichment and lookup
- Database persistence and query performance
- Finding identity and historical reconciliation
- Dashboard and Comments aggregation
- Data-tab filtering, sorting, pagination and rendering
- XLSX and CSV export
- Frontend loading and rendering performance
- Concurrency and resource management
- Automated correctness, regression, and performance tests

Do not create a separate optimization subsystem alongside the existing application. Extend and improve the current architecture.

## 2. Existing Application Context

The latest project handoff describes the following implementation. Treat the actual repository as authoritative if it differs from this handoff, and verify current code before changing it.

- Backend: Java 21 and Spring Boot (the handoff records Spring Boot 4.1.2).
- Frontend: React, TypeScript and Vite.
- Persistence: H2 file database is used in the development setup. A PostgreSQL driver is present, but the actual production database configuration must be determined from the repository's profiles and deployment configuration. **Do not assume or switch the production database.**
- Migrations: Flyway.
- Spreadsheet/file handling: Apache POI and the existing CSV/file detection libraries.
- Charts: Apache ECharts through `echarts-for-react`.
- Existing report observations and historical data: reuse the current `FindingObservation` and report/import lifecycle.
- Existing CMDB versioning: reuse the current version snapshot and enrichment-run model.
- The previous handoff reports 144 backend tests passing with one skipped, a successful frontend production build, and a main frontend JavaScript bundle of approximately 1.27 MB. These are historical results, not proof of the current repository's performance. The skipped 100K-scale test and lack of production-scale browser testing must be addressed by this work.

The project is developed on a separate laptop. The implementation and verification must therefore be self-contained and produce local machine-readable and human-readable results. Do not depend on the developer sending logs to an external service or sharing production data.

## 3. Mandatory Engineering Principles

1. **Preserve existing architecture.** Reuse current controllers, services, repositories, entities, DTOs, report lifecycle, routing, table components, and naming conventions wherever possible.
2. **No duplicate data model without a demonstrated need.** Do not add another generic findings table, historical snapshot store, remediation store, import framework, or pagination framework if the existing implementation already supports the requirement.
3. **Bound memory use.** Do not load an entire large report, workbook, export, or database result set into application memory or the browser when a streaming, batch, aggregation, or pagination approach is appropriate.
4. **Correctness before speed.** Preserve the mapping and report rules in this document. Faster incorrect output is a regression.
5. **Atomic publication.** A partially parsed, enriched, or persisted import must never become a committed/published report snapshot.
6. **Database portability follows the existing configuration.** Do not introduce vendor-specific SQL into shared code without an appropriate dialect-specific implementation and tests. Do not silently replace H2 or PostgreSQL.
7. **Security remains server-enforced.** Every query, dashboard aggregation, export, remediation operation, and drill-down must enforce the existing authenticated user/tenant/report scope. URL parameters are filters, never authorization evidence.
8. **Safe SQL only.** Use parameterized queries and allowlisted sort fields. Never concatenate user-controlled values or SQL fragments.
9. **Bounded concurrency.** Use bounded worker pools, bounded queues and configured database connection limits. Do not create an unbounded executor or increase thread counts without measurements.
10. **No external data transmission.** Synthetic performance data and test results must stay local. Do not introduce external analytics, telemetry, hosted benchmarking, or cloud model/API dependencies.
11. **No hardcoded performance claims.** Measure on the actual machine and configured database. Establish a local baseline, then compare subsequent runs under the same environment.
12. **No audit-only result.** Code inspection is part of implementation, not a separate deliverable or a reason to stop. Continue through implementation and verification.

## 4. Business Rules and Data Contracts That Must Remain Correct

### 4.1 Supported report datasets

The existing report types include:

- Internal VA Brinqa
- GCP VA
- WIZ VA
- Verizon Network PT
- Verizon GCP PT
- AppSec Findings PT

Do not merge report types in ways that change inventory rules, output schemas, or authorization behaviour.

### 4.2 Vulnerability report source fields

For Internal VA Brinqa, GCP VA, WIZ VA, Verizon Network PT and Verizon GCP PT, extract the agreed fields:

`Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets`.

Do not extract or output `Severity` for these five datasets.

### 4.3 AppSec source fields and latest identity change

For AppSec Findings PT, retain:

- `Record Id`
- `Primary Owner`
- `Title`
- `Severity`
- `Detailed Finding Description`

**Latest requirement supersedes the older specification:** `Finding ID` and `Record Id` represent the same identity. Retain `Record Id` and remove `Finding ID` from the final output.

This is not only an export-column change. Update every dependent path to use `Record Id` as the AppSec stable finding identity, including:

- Import and parsing models
- Persisted observation identity
- Reconciliation and historical comparisons
- Dashboard reconciliation aggregation
- Comments and Data-tab queries
- Remediation persistence and retrieval
- API request/response DTOs
- Database unique constraints/indexes where applicable
- Export schema and frontend column definitions
- Tests, fixtures, documentation and sample data

Migrate existing data safely. Do not lose AppSec observations, comments, remediation history, or historical reconciliation records. If legacy rows only contain `Finding ID`, provide a safe migration/backfill strategy and verify it before removing reliance on that field. Preserve the original uploaded source file; do not rewrite it.

AppSec final output has **9 columns** after removing `Finding ID`:

1. `Record Id`
2. `Primary Owner`
3. `Email`
4. `Title`
5. `Severity`
6. `Detailed Finding Description`
7. `CM4`
8. `CM5`
9. `CM6`

### 4.4 CMDB datasets and labels

The reference datasets are:

- Server inventory (historically named SERVER Inventory)
- Network Inventory
- GCP Inventory
- TuHeadCount EE & CWR
- Application Inventory

Rename the human-facing **SERVER** label to **Server** everywhere it is presented: UI labels, user-facing messages, report labels, documentation and relevant API presentation. Preserve compatibility with already-applied Flyway migrations, persisted dataset keys and existing records. If internal identifiers need to change, use a forward migration and a compatibility/backfill strategy; do not rewrite applied migrations or break existing database contents.

Inventory fields include `Name`, `Hostname`, `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application` and `Application ID`.

Owner Email Mapping fields include `Preferred Name`, `Associated's Email`, `CM4`, `CM5`, `CM6`.

Application Inventory fields include `ApplicationId`, `Plan Application Owner 1` and `Plan Application Owner 2`.

### 4.5 Missing column versus unmapped value

Keep these outcomes distinct:

- If the source inventory file does not contain the `Application ID` column, create the output field with `NA`.
- If the source inventory file does not contain the `Public Facing Application` column, create the output field with `NA`.
- If a source column exists but a particular value is blank, invalid, unmatched or ambiguous, use the agreed row-level unmapped value `Unidentified` where the mapping contract requires a mapped value.
- Do not convert a missing source column into `Unidentified`, or an unmatched row into `NA`.

Apply this rule consistently to ingestion, CMDB version metadata, enrichment, UI and exports.

### 4.6 Header and sheet detection

The parser must identify the real table header rather than assuming the first row is the header.

- Search rows for the required header signature using the existing report-specific rules.
- Handle title rows, blank rows and introductory content before the header.
- When a workbook has multiple sheets and the expected header is not found on the first sheet, inspect subsequent sheets according to a deterministic rule.
- Once the relevant table is identified, determine the data range without accidentally treating notes, totals or unrelated tables as report data.
- Preserve sheet/header detection decisions in import diagnostics so a user can understand which sheet and row were used.
- Handle duplicate or ambiguous candidate header rows deterministically; fail with a useful validation error rather than silently importing the wrong table.

### 4.7 General mapping behaviour

- Preserve original extracted/source values. Use normalized values only for matching.
- Every mapping stage is independent. One failed lookup must not erase successful values from another mapping stage.
- Ambiguous or conflicting matches must not select an arbitrary record. Return `Unidentified` for the affected mapping.
- For Internal VA, independently look up each target in Server, Network and GCP inventories. Do not use a priority/fallback chain. A conflict between inventories must not be silently resolved by ordering.
- Internal VA `Asset` values are `Server`, `Network`, `GCP/Cloud` or `Unidentified`.
- Verizon Network PT must use Network Inventory only.
- Verizon GCP PT, WIZ VA and GCP VA must use GCP Inventory only. No Server/SERVER fallback is allowed.
- If a required inventory version is missing, preserve the existing `CMDB_VERSION_MISSING` failure behaviour.
- For applicable vulnerability reports, map `OwnedBy` to HeadCount `Preferred Name`, then retrieve email and CM4/CM5/CM6.
- Map `Application ID` to Application Inventory `ApplicationId`, then retrieve Plan Application Owner 1 and Plan Application Owner 2.
- For AppSec, map `Primary Owner` to HeadCount `Preferred Name`; do not run inventory or application-owner mapping for AppSec.

### 4.8 Hostname matching

Normalize hostname lookup keys by trimming whitespace, converting to lowercase and removing a trailing DNS dot. Preserve the source value.

- Try exact normalized Host/FQDN matches first.
- Support short-hostname/FQDN matching only when it is unambiguous.
- Do not match two different FQDNs solely because they share the same first label.
- Do not apply hostname normalization to IP addresses or unrelated target formats.
- Preserve the existing independent and strict inventory rules above.

### 4.9 AppTags decision order

Keep the agreed Excel-derived decision order. Do not reorder rules as an attempted cleanup. Handle null/blank input safely.

1. If the display name contains no colon, return its first three words.
2. Otherwise, if it starts with `CVE-`, return the text after the colon, limited to the first three words.
3. Otherwise, if it contains `Microsoft CVE-`, return `Microsoft`.
4. Otherwise, if it contains `CVE`, return the text before the colon.
5. Otherwise, return `Others`.

Use `AppTags/Findings` for Internal VA and `AppTags` for the other applicable VA/PT datasets. Do not invent an AppSec AppTag if the agreed AppSec output does not contain one.

### 4.10 Final output columns

- Internal VA: retain the agreed 26-column schema, including `Asset` and `AppTags/Findings`.
- GCP VA, WIZ VA, Verizon Network PT and Verizon GCP PT: retain the agreed 25-column schema without `Asset`, using `AppTags`.
- AppSec: use the 9-column schema listed in section 4.3, retaining `Record Id` and removing `Finding ID`.

Use one authoritative dataset-specific column definition where possible, and reuse it for APIs, frontend and exports to prevent schema drift. Do not introduce a new generic column system if the existing one already provides this capability.

### 4.11 Comments, Data and remediation rules

- VA/PT severity grouping uses `Risk Rating`.
- AppSec severity grouping uses `Severity`.
- The Comments summary groups using the existing agreed AppTag/Finding key for VA/PT and existing AppSec grouping behaviour. Do not invent a new grouping field.
- Counts must be calculated in the database at the correct finding identity grain. Joins must not inflate counts.
- A zero count is non-interactive.
- Clicking a non-zero count opens the existing Data tab with the correct report/section and filters encoded in the URL.
- Filtering, sorting, counting and pagination must be enforced by the backend, not just on the currently loaded frontend page.
- VA/PT stable finding identity is `UID`.
- AppSec stable finding identity is now `Record Id` (latest requirement), not `Finding ID`.
- Remediation is per individual finding, never per AppTag group or row position.
- Supported statuses are exactly `FALSE_POSITIVE_RAISED`, `FALSE_POSITIVE_APPROVED` and `REMEDIATED`. `REMEDIATION_DATE` is a separate date field. Do not add `Not Applicable`.
- Preserve existing authorization policy. The previous handoff records AppSec Data as ADMIN-only and AppSec Comments unavailable because the scope/grouping policy had not been defined. Do not broaden access or silently invent a new AppSec scope policy.
- Historical reconciliation may mark findings resolved only when the newer committed snapshot is a complete snapshot. Preserve current committed-snapshot semantics.
- Dashboard SLA remains derived from `First found (UTC)` and agreed risk-rating thresholds; do not overwrite source `Compliance Status`.

---
## 5. Required Optimization Implementation

Implement the following as one integrated solution. The agent may sequence its internal work however necessary, but should deliver the complete change set before asking the developer to perform manual acceptance testing.

### 5.1 File ingestion and parsing

1. Replace whole-file/whole-workbook materialization with streaming or event-based parsing where supported by the file format and current libraries.
2. CSV parsing must process rows incrementally.
3. XLSX parsing should use Apache POI's event/SAX model for large workbooks where practical. Do not use the full in-memory workbook model for large files without a documented, measured reason.
4. For legacy XLS, use the most memory-efficient supported POI event/record path that preserves required cell types and formatting. If a format cannot safely use streaming, document the limitation and keep the processing bounded where possible.
5. Detect file type using the existing file detection approach. Validate extensions and actual file content consistently.
6. Implement header and multi-sheet detection from section 4.6.
7. Use bounded, configurable processing batches. Do not hardcode a single batch size as universally optimal. Provide a safe default and a configuration override.
8. Avoid retaining raw rows, parsed rows and enriched rows for the whole file simultaneously.
9. Validate required headers and row shape before publication. Record row-level validation errors without corrupting successful rows or hiding the import failure state.
10. Keep the original uploaded file unchanged.
11. Track import progress and meaningful diagnostics using existing import status entities/APIs where possible.
12. A failed parse/enrichment/persistence operation must leave the previous committed report snapshot intact and must not expose partial new data.

### 5.2 CMDB enrichment and lookup

1. Reuse the active CMDB version snapshots and existing lookup projection/resolver architecture.
2. Build or load lookup indexes once per required CMDB version, not once per report row.
3. Normalize keys once and preserve source values.
4. Within each report batch, collect distinct targets and resolve them in bulk. Reuse results for duplicate targets in that batch and, when safe, across batches for the same immutable CMDB version.
5. Avoid one database query per finding for host, ownerEmailMapping or application-owner lookups.
6. Keep independent inventory lookups and ambiguity detection for Internal VA.
7. Keep strict Network-only and GCP-only inventory selection for the other report types.
8. Map owner/ownerEmailMapping and application-owner attributes independently.
9. For large inventories, do not blindly load every lookup column into heap. Measure the index footprint. If needed, use a bounded cache or database staging-table/join strategy that fits the existing persistence architecture.
10. Any cache must be keyed by immutable CMDB version and lookup type, have a bounded lifecycle, and be invalidated when the corresponding version changes. Do not serve stale results after a CMDB import.
11. Preserve `CMDB_VERSION_MISSING` and all `Unidentified`/`NA` semantics.

### 5.3 Batch persistence and transaction boundaries

1. Use bounded batch inserts/updates and appropriate Hibernate/JDBC batching supported by the actual configured database.
2. Avoid one `save()`/flush/commit round trip per finding.
3. Avoid a single enormous transaction that holds locks and persistence-context objects for the entire import.
4. Use controlled chunk transactions/staging plus a final atomic publish/commit boundary. The user-facing committed snapshot must be all-or-nothing.
5. Clear or detach persistence-context state at safe batch boundaries where required to prevent Hibernate's first-level cache from growing with the entire import.
6. Avoid N+1 entity loading and accidental eager collection fetching.
7. Keep generated IDs, unique identities, foreign keys and remediation preservation correct.
8. Ensure a failed batch can be retried or the entire uncommitted import can be cleaned up without damaging the last committed snapshot.

### 5.4 Database access, indexes and query execution

1. Review query patterns as part of implementing each affected feature; do not perform a separate audit-only stage.
2. Add indexes only for real filters, joins, unique identities and orderings used by the application. Avoid indexing every column.
3. Consider composite indexes for commonly combined predicates, with column order based on actual filter/selectivity patterns.
4. Ensure indexes support report/snapshot ID, section/report type, scope/tenant, stable finding identity, severity/risk rating and common date/status filters where those fields are actually queried.
5. Update database-specific DDL/migrations safely for the configured databases. Do not assume H2 query plans are representative of PostgreSQL.
6. Replace repeated per-row queries with set-based joins, projections, batch reads or database aggregation.
7. Select only required columns for summary and table APIs; avoid loading complete entities when only a small projection is needed.
8. Apply filters before pagination in the database.
9. Use a stable deterministic order for pagination, including a unique tie-breaker to avoid duplicated or skipped rows between pages.
10. Use bounded page sizes and validate requested values. Do not allow an API request to retrieve an unlimited number of rows.
11. Return total count and page metadata that use the same report snapshot, filters and authorization scope as the page query.
12. Use keyset/cursor pagination only where deep-offset measurements show a real issue and it integrates cleanly with the existing API. Do not add a second pagination framework pre-emptively.
13. Keep all user-controlled filter values parameterized and all sort fields allowlisted.
14. Use database `EXPLAIN`/query-plan diagnostics in local performance verification where supported. Do not make correctness tests depend on brittle exact plan text.

### 5.5 Reconciliation and historical snapshots

1. Reuse the current reconciliation worker and committed report snapshot model.
2. VA/PT identity remains `UID`; AppSec identity changes to `Record Id` everywhere.
3. Prefer set-based SQL/database operations for comparing current and prior snapshots rather than loading all identities into Java collections.
4. Avoid repeated queries for each finding or each prior snapshot row.
5. Preserve new, existing, resolved and reintroduced finding semantics.
6. Do not mark records resolved from an incomplete or failed snapshot.
7. Ensure report versions are selected chronologically and remain within the correct section, report type and authorized scope.
8. Preserve observation history and existing remediation state when the same stable identity appears in a later import.
9. Add safe data migration/backfill for legacy AppSec identities before using `Record Id` as the sole canonical key.

### 5.6 Dashboard and Comments aggregation

1. Perform dashboard and Comments grouping/count aggregation in the database.
2. Avoid loading the full findings dataset into Java or React just to calculate counts.
3. Count distinct findings at the correct identity grain so enrichment joins cannot inflate totals.
4. Use `Risk Rating` for VA/PT and `Severity` for AppSec.
5. Reuse the current selected report/snapshot semantics and authorization scope.
6. Ensure dashboard counts, Comments counts and Data-tab drill-down represent the same selected committed snapshot.
7. Make zero-count cells non-interactive.
8. Preserve existing SLA calculations and avoid modifying source `Compliance Status`.
9. Keep AppSec restrictions described in section 4.11 until an explicit product policy changes them.
10. Add or optimize indexes and query projections based on these actual aggregation queries.

### 5.7 Data tab and table APIs

1. The frontend must request only one bounded page at a time.
2. Filtering, sorting and pagination must happen server-side over the full matching result set.
3. The Data API must return the selected report/snapshot, page rows, total count and pagination metadata.
4. Validate page number, page size, filter operators and sort fields.
5. Use parameterized filters and allowlisted sort fields.
6. Avoid per-row API requests for enrichment or remediation data. Fetch required values in the page projection/join or a bounded batch query.
7. Maintain URL state for section, report, AppTag/Finding grouping and severity. AppSec must use its `Severity` filter, not a VA/PT `Risk Rating` filter.
8. Refresh and browser Back/Forward must retain expected filter behaviour.
9. A filter that produces no rows must show the existing empty state, never unrelated data.
10. Keep all finalized columns accessible. Preserve horizontal scrolling, readable wrapped values and sticky headers. Do not permanently truncate values.
11. Use row virtualization only if it works with variable row heights and complete wrapped values; do not introduce clipping or overlap just to virtualize.
12. Add a deterministic tie-breaker to sorting so paging remains stable.

### 5.8 Export pipeline

1. Avoid materializing every finding and every spreadsheet cell in memory.
2. Use Apache POI SXSSF or the existing supported streaming writer for large XLSX output.
3. Use streaming output for CSV.
4. Preserve exact report-specific column order and all mapping values.
5. Preserve supported date, numeric and text formatting, including special characters and values that resemble formulas. Prevent spreadsheet formula injection for untrusted text according to the existing application's export policy.
6. Use controlled temporary-file storage and clean up files on success, cancellation and failure.
7. Do not let exports consume all worker threads, DB connections or heap needed by interactive queries.
8. For very large exports, use a background job only if it fits the existing application model. Provide status and a secure download path, and enforce authorization again at download time.
9. Do not silently export an incomplete or uncommitted import.

### 5.9 Frontend performance

1. Keep React/TypeScript/Vite and the existing routing/table architecture.
2. Lazy-load report pages and independent heavy tabs where practical.
3. Lazy-load chart libraries/components so users who do not open dashboards do not pay their full initial bundle cost.
4. Split large bundles using the existing Vite configuration and verify the resulting chunks.
5. Avoid unnecessary rerenders of large tables and chart collections.
6. Memoize only where it reduces measured work; avoid complex state/cache layers without a demonstrated need.
7. Keep table rendering bounded to the current server page.
8. Cache requests only with complete keys that include section, report, committed snapshot/version, filters, sort, page and page size.
9. Invalidate the affected report's data after a successful import; do not clear unrelated report caches unnecessarily.
10. Cancel or ignore stale requests when the user switches reports, tabs or filters rapidly.
11. Handle loading, error, empty and stale-data states consistently.
12. Keep the full dataset accessible through pagination and filters; do not hide columns permanently to reduce rendering cost.
13. Verify accessibility and normal laptop viewport behaviour after splitting/lazy loading.

### 5.10 Concurrency and resource protection

1. Use bounded executors for import, enrichment and export work.
2. Configure queue capacity, worker count and rejection/backpressure behaviour.
3. Prevent conflicting imports from publishing competing versions for the same report/section.
4. Allow independent report work to proceed where the existing data model supports it safely.
5. Avoid starving interactive dashboard/Data APIs while imports or exports are running.
6. Respect configured database connection pool size. Do not allow application workers to exceed available connections without a reasoned strategy.
7. Ensure cancellation, timeout and failure paths release temporary files, streams, transactions and worker capacity.
8. Avoid holding large mutable data structures across asynchronous tasks.
9. Add tests for concurrent import, report reads during imports, and exports while the application remains active.

### 5.11 Local diagnostics and observability

Add lightweight local diagnostics sufficient to understand performance without sending data outside the machine.

Capture, at minimum:

- File size, file type, selected sheet and header row
- Total source rows, accepted rows, rejected rows and processed rows
- Parsing duration
- Validation duration
- Enrichment duration
- Persistence duration
- Reconciliation duration
- Total import duration and rows/second
- Batch count and configured batch size
- Peak/periodic heap usage where available
- Garbage collection time/count where available
- Query count and slow-query duration for benchmark scenarios where practical
- Dashboard/Data API latency and returned page size
- Export duration, output size and record count

Do not log sensitive source values, vulnerability details, credentials, tokens, or full report rows. Diagnostics should contain aggregate counts/timings and safe identifiers only.

---
## 6. One-Run Local Verification System

This is a core deliverable. The developer wants to implement first and then run the full verification process in one go, not manually execute separate test steps after every individual change.

### 6.1 Required single entry point

Create a repository-root verification command appropriate for the Windows development environment, preferably:

```powershell
.\scripts\verify-all.ps1
```

Also provide a Bash equivalent only if it can be maintained without duplicating complex logic. The PowerShell script is the required entry point.

The script must orchestrate all available checks in a deterministic order and stop with a non-zero exit code when a required check fails. It must:

1. Validate required local tools and report their versions.
2. Run backend compilation and the complete automated backend test suite.
3. Run database migration/integration tests against isolated test databases.
4. Run the frontend type check and production build.
5. Run report mapping, import, reconciliation, dashboard, Comments, Data, remediation and export regression tests.
6. Run deterministic synthetic-data performance tests at configured dataset sizes.
7. Run concurrency/resource tests that are safe for the local development machine.
8. Generate a consolidated verification report.
9. Clearly distinguish **PASS**, **FAIL**, **SKIPPED** and **NOT AVAILABLE**. A skipped test must never be shown as passed.
10. Preserve raw test outputs and machine-readable metrics under a predictable local output directory.

Use the project's actual Maven/npm commands, wrapper scripts and configuration. Do not hardcode paths or tool versions that conflict with the repository. Do not make Docker mandatory if the project can run the relevant tests with its existing local database setup. If PostgreSQL is configured as a production target but unavailable locally, report that PostgreSQL verification was not performed; do not pretend H2 results prove PostgreSQL performance.

### 6.2 Suggested output structure

Create output under a git-ignored directory such as:

```text
artifacts/verification/
  latest/
    summary.html
    summary.json
    environment.json
    backend-tests.txt
    frontend-build.txt
    migration-tests.txt
    functional-tests.json
    import-benchmark.json
    query-benchmark.json
    reconciliation-benchmark.json
    export-benchmark.json
    concurrency-benchmark.json
    memory-metrics.json
```

Adapt names if an existing test/report convention is already present. Do not commit generated large test data or local benchmark artifacts.

### 6.3 Synthetic test data

Generate deterministic, realistic synthetic report/CMDB data locally. Do not use production records or real vulnerability details.

The test dataset generator must support at least:

- 1,000 rows for fast functional coverage
- 50,000 rows
- 100,000 rows
- 200,000 rows
- Optional 500,000+ stress run

Generate matching and non-matching hostnames, FQDNs, short hostnames, ambiguous names, duplicated targets, missing values, different risk ratings, different finding identities, ownerEmailMapping matches, application-owner matches and unresolved mappings. Include both successful and error cases.

Use a fixed seed so the same test input produces the same expected counts and mapping results. Clean up generated test files and temporary database state after the run, unless the user explicitly configures retention for diagnostics.

### 6.4 Performance measurements

Measure and report, rather than guessing:

- Import total time and rows/second
- Parsing, enrichment, persistence and reconciliation time separately
- Peak heap and memory/GC indicators available to the JVM
- Number of database queries or a safe query-count proxy
- Dashboard aggregation latency
- Comments aggregation latency
- Data API page latency, page size and total count
- Reconciliation latency
- XLSX/CSV export duration, file size and record count
- Concurrent workload latency and failure count

Report at least p50/p95/p99 for repeated API/operation samples where meaningful. For one-off import/export operations, report total and component durations rather than inventing percentile values.

### 6.5 Baseline and regression comparison

- On the first run, save a local baseline for the current machine, JDK, application build, database engine/version and relevant configuration.
- On later runs, compare against the saved baseline only when the environment is materially comparable.
- Make correctness gates strict: missing rows, duplicate identities, incorrect mappings, data leaks, broken migrations or incorrect export columns are failures.
- Make performance regression limits configurable. Avoid brittle universal millisecond thresholds that are unrelated to the developer's laptop.
- Flag meaningful regressions in runtime, memory, query count and bundle size.
- Do not fail a run simply because a different machine has different absolute timing. Environment metadata must accompany every report.
- Do not overwrite a known-good baseline automatically after a regression. Require an explicit baseline update option or documented process.

### 6.6 Database verification

- Determine database targets from the repository's real profiles and deployment configuration.
- Use isolated temporary test databases; never run destructive performance tests against real or shared databases.
- Run migrations from an empty test database and test upgrade from the supported previous schema where practical.
- Verify indexes and constraints on every supported configured database.
- Run representative query-plan diagnostics on the target production database engine when available.
- If H2 is the only available local engine, complete functional verification on H2 and clearly mark production-engine performance verification as unavailable rather than inferred.

---

## 7. Required Automated Test Coverage

The final automated test suite must cover the following. Reuse existing tests and add only what is missing; do not delete or weaken tests to make the suite pass.

### 7.1 Extraction and file handling

- Correct fields for every supported report type.
- No `Severity` for the five vulnerability report datasets.
- AppSec retains `Record Id` and does not output `Finding ID`.
- CSV, XLS and XLSX handling.
- Header row after introductory/title rows.
- Header on a later sheet when not present on the first sheet.
- Blank rows, repeated headers, malformed rows, duplicate header candidates and missing mandatory fields.
- Correct handling of dates, numbers, blank values and long text.
- Original uploaded file remains unchanged.
- Large files do not cause whole-file heap growth.

### 7.2 Mapping and enrichment

- Exact hostname match.
- Short hostname/FQDN match when unambiguous.
- Ambiguous shared short labels do not match arbitrarily.
- Trailing DNS dot and case normalization.
- IP addresses are not treated as hostnames.
- Internal VA independently checks all three inventories.
- Conflicting inventory results become `Unidentified`.
- Network PT uses Network only.
- GCP VA, WIZ and Verizon GCP PT use GCP only.
- Missing required inventory produces `CMDB_VERSION_MISSING`.
- Owner Email Mapping and application-owner mapping remain independent.
- Missing source columns produce `NA` as specified.
- Existing source column with unresolved row-level value produces `Unidentified` as specified.
- AppTags rule order and edge cases.
- Exact output schemas and column orders for every report type.

### 7.3 Identity, reconciliation and remediation

- VA/PT uses UID.
- AppSec uses Record Id as the canonical stable identity.
- Legacy AppSec records are safely migrated/backfilled where necessary.
- Repeated imports preserve identity and remediation.
- New, existing, resolved and reintroduced findings are correctly classified.
- Incomplete/failed snapshots cannot mark records resolved.
- Duplicate identities are detected and handled according to current business rules.
- Same identity in different scopes/report types does not share state.
- Only the intended finding's remediation changes.
- Supported remediation statuses are exactly the three agreed values.
- Remediation date is stored separately.
- `Not Applicable` is rejected/not offered.

### 7.4 Dashboard, Comments and Data

- VA/PT uses Risk Rating; AppSec uses Severity.
- Aggregated counts match distinct finding identities.
- Duplicate joins do not inflate counts.
- Selected snapshot/report and authorized scope are consistent.
- Zero counts are non-interactive.
- Drill-down URL filters are encoded and initialized correctly.
- AppSec uses Severity filters, not Risk Rating filters.
- Backend filtering occurs before pagination.
- Sorting works over the complete filtered dataset.
- Stable pagination has no duplicated/skipped rows for a fixed snapshot.
- Total count equals the filtered result count.
- Refresh and browser history preserve filters.
- Empty results do not display unrelated rows.
- AppSec access restrictions remain enforced.
- No API returns lakhs of rows for a normal table request.

### 7.5 Export

- CSV and XLSX output.
- Correct final schema and column order per report type.
- Record count matches selected committed snapshot and filters.
- Long text and special characters are preserved.
- Dates and numeric values are correctly represented.
- Untrusted values cannot execute as spreadsheet formulas under the export policy.
- Large exports use bounded memory.
- Temporary files are cleaned up after success and failure.
- Authorization is enforced for export and download.

### 7.6 Concurrency and failure recovery

- Simultaneous imports of different reports.
- Conflicting imports of the same report are coordinated safely.
- Dashboard/Data queries remain available during a large import.
- Export during import/query activity does not exhaust all resources.
- Cancellation and timeout release resources.
- Import failure leaves the previous committed snapshot usable.
- Retry/cleanup does not duplicate observations or corrupt the registry.

### 7.7 Frontend verification

- TypeScript check and production build.
- Lazy-loaded routes/tabs load correctly.
- Chart components load when needed.
- Table renders only a bounded page.
- Rapid filter/report changes do not show stale responses as current data.
- URL/filter state synchronizes correctly.
- Complete values remain readable with horizontal scrolling and wrapping.
- Normal laptop viewport and larger viewport remain usable.
- Bundle-size report is generated and meaningful chunk warnings are addressed where practical.

---

## 8. Definition of Done

The implementation is complete only when all applicable conditions below are met:

1. All agreed business rules and final output schemas are preserved, including the AppSec `Record Id` identity change.
2. Large-file ingestion uses bounded/streaming processing appropriate to the format.
3. CMDB enrichment does not issue one lookup cycle per finding and correctly handles duplicates and ambiguity.
4. Persistence uses controlled batching and prevents partial snapshot publication.
5. Dashboard and Comments counts are database-side and correct.
6. Data filtering, sorting and pagination are database-side and return bounded pages.
7. Reconciliation uses stable identities and does not mark findings resolved from incomplete snapshots.
8. Export is memory-conscious and preserves the exact output contract.
9. Frontend rendering is bounded and heavy components are loaded only when needed where practical.
10. Concurrency is bounded and failure paths clean up resources safely.
11. Existing tests still pass; new functional/regression tests pass.
12. The single verification script runs the complete suite and generates the local HTML/JSON report.
13. The 50K, 100K and 200K synthetic scenarios complete with correct record counts and no uncontrolled memory growth or application failure. Record actual performance rather than promising specific machine-independent times.
14. The optional 500K+ test is available and clearly marked if not run by default.
15. The target production database has been tested when it is available. If it is not available, the report explicitly records this limitation.
16. No user/tenant scope or authorization regression is introduced.
17. Documentation and the project handoff are updated with implemented changes, commands, test results, performance measurements, environment details and limitations.
18. No test is described as passed if it was skipped or unavailable.

---

## 9. Agent Execution Instructions and Final Deliverables

The coding agent must:

1. Read the current repository and existing project documentation/handoff files.
2. Identify the existing architecture and extend it rather than building parallel systems.
3. Implement all required changes described in this brief. Do not stop after writing a plan or audit report.
4. Add safe forward-only Flyway migrations for required schema/index/identity changes. Never edit migrations that may already have been applied.
5. Add/update functional, integration, migration, concurrency and performance tests.
6. Implement the single local verification runner.
7. Run all checks available in the agent's environment and fix failures caused by its changes.
8. Inspect and summarize any skipped/unavailable tests honestly.
9. Update the project handoff/README with the final architecture, important configuration, commands and actual results.
10. Avoid changing unrelated features or performing broad cosmetic refactoring.
11. Do not delete existing functionality or weaken tests to improve benchmark numbers.
12. Do not ask the developer to provide logs from another machine as a prerequisite for implementation. The generated local verification report is designed to capture those measurements on the development laptop.

### Final response expected from the coding agent

At completion, provide:

- A concise summary of implemented optimizations.
- The main files/classes/migrations changed and why.
- Any compatibility or data migration considerations, especially AppSec identity migration.
- The one command the developer must execute to run full verification.
- The location of the generated HTML and JSON reports.
- Actual test/build/performance results from the environment in which the agent ran them.
- Explicit PASS/FAIL/SKIPPED/NOT AVAILABLE status for major test categories.
- Any limitation that still requires the developer's local database, hardware or browser environment.

Do not claim that performance is proven on the developer's laptop until the local one-run verification has actually been executed there.

---

## 10. Developer's Final Test Run

After the coding agent completes implementation and hands over the changes, the developer should be able to run one command from the repository root:

```powershell
.\scripts\verify-all.ps1
```

The command should run the full functional, regression, build, migration and configured performance checks, then produce a consolidated local report. The developer can inspect `summary.html` first and open the individual JSON/text reports only when a failure or regression needs investigation.

**Important:** One command is the desired developer experience, not a reason to combine all application tests into one enormous unit test. The runner should orchestrate separate, correctly isolated test suites and report each result clearly.
