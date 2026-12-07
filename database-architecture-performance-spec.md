# Database Architecture and Performance Optimization Specification

## 1. Objective

Refactor the VAPT Management application's persistence and data-access
design so it can handle hundreds of thousands of findings and scale
further without changing existing business behaviour.

The application will use: - **H2** for local development and testing. -
**PostgreSQL** in the deployed production environment.

The design must support multiple report types, immutable original
uploads, historical imports, stable finding identity, inventory
enrichment, remediation state, Comments-tab pivot drill-down, and
efficient querying.

This document is a target architecture and implementation specification.
It is not permission to rewrite unrelated modules or change existing UI
behaviour.

## 2. Non-negotiable behaviour to preserve

### 2.1 Comments tab to Data tab

Preserve the existing Comments tab UI, pivot layout, grouping and
interactions. Do not replace the current UI with a new pivot format.

When a user clicks a pivot value, the Data tab must retain every
currently active filter and add the clicked pivot value as an additional
filter.

Example: - Existing filters: Application = App A, Environment =
Production, Asset Type = Server. - User clicks Risk Rating = Medium. -
Resulting filters: Application = App A AND Environment = Production AND
Asset Type = Server AND Risk Rating = Medium.

The pivot aggregation and Data-tab drill-down must use the same report
scope, import/snapshot scope, authorization scope and filter semantics.
Their counts and results must agree.

The Data tab must return every matching record through pagination.
Pagination must not change the total count or omit records.

### 2.2 Finding identity

-   AppSec: retain **Record ID** as the source identity. Finding ID was
    removed because it duplicated Record ID.
-   Do not use Finding ID for AppSec identity.
-   For other report types, inspect the current implementation and
    confirm the established stable identifier (for example, UID where
    applicable). Do not assume every report type uses the same
    identifier.
-   Use an internal database primary key independently of source
    identifiers.
-   Enforce uniqueness using report type and the validated source
    identity, with explicit handling for missing or invalid identifiers.

### 2.3 Import and source-file behaviour

Preserve these requirements: - If Application ID is absent from the
source inventory, include it in the normalized output with displayed
value `NA`. - If Public Facing is absent, include it in the normalized
output with displayed value `NA`. - Detect the actual header row; do not
assume it is the first row. - Detect table/data boundaries. - If the
expected table/header is not found on the first worksheet, inspect
subsequent worksheets. - Rename SERVER to Server throughout the agreed
application scope: UI, backend constants/enums, mappings, filters,
exports, tests and persisted values/migration implications. - Do not
silently merge tables across worksheets unless existing requirements
explicitly support it.

For typed database fields, store missing values as SQL `NULL` where
appropriate and render/export `NA` at the presentation boundary. Do not
store literal `NA` in numeric, date, Boolean or other typed columns.

## 3. Database environment strategy

### 3.1 H2 development and testing

-   Keep H2 for local development and automated tests.
-   Keep database configuration profile-specific.
-   Avoid H2-only SQL in application code that must run on PostgreSQL.
-   Add PostgreSQL integration tests (for example, Testcontainers if
    supported by the project) for PostgreSQL-specific migrations,
    constraints, JSONB behaviour and query plans.

### 3.2 PostgreSQL production

-   Use PostgreSQL in the deployed server environment.
-   Configure it through environment variables/secrets; never commit
    production credentials.
-   Keep a single migration source of truth where practical. If
    database-specific migrations are necessary, organize and document
    them explicitly.
-   Do not assume successful H2 tests prove PostgreSQL compatibility.
-   Validate migrations and startup against the exact supported
    PostgreSQL version before deployment.

### 3.3 Migration discipline

-   Use the migration tool already established in the project (Flyway if
    that is the current choice).
-   Do not rely on Hibernate `ddl-auto=update` in production.
-   Prefer additive, backward-compatible schema changes.
-   For destructive or data-transforming changes, provide a tested
    migration and recovery plan.
-   Never drop/recreate existing user data as a shortcut.
-   Inspect current entities, repositories, migrations and stored data
    before deciding which tables or columns to add.

## 4. Recommended logical data model

Use a **hybrid relational design**:

1.  Original uploaded files are immutable files in controlled file
    storage.
2.  The database stores file metadata and import lineage.
3.  Parsed findings are stored in typed relational tables.
4.  Each successful import creates historical finding snapshots.
5.  Enrichment relationships use foreign keys where stable and
    well-defined.
6.  Uncommon source-specific attributes may be retained in JSON/JSONB,
    but frequently filtered, sorted, joined or aggregated fields remain
    typed relational columns.
7.  Remediation and other user-managed state are separate from imported
    snapshot values.

Do not use one ever-growing table for every source-specific and
application-managed attribute. Do not use a pure Entity-Attribute-Value
(EAV) model for core finding attributes.

### 4.1 `report_type`

Represents supported report categories such as Internal VA, GCP VA, WIZ
VA, AppSec, Verizon Network PT and Verizon GCP PT.

Suggested fields: - `id` --- primary key. - `code` --- stable unique
code. - `display_name` --- user-facing name. - `active` --- whether the
report type is enabled.

Use stable codes internally, not mutable display labels.

### 4.2 `source_file`

Stores metadata for the exact uploaded file. Normally store file bytes
in controlled file storage, not in the findings table.

Suggested fields: - `id` --- primary key. - `original_filename`. -
`storage_key` --- opaque application-managed storage identifier. -
`content_type` / `file_extension`. - `file_size_bytes`. -
`sha256_checksum`. - `uploaded_by`. - `uploaded_at`.

Storage requirements: - Keep files outside publicly served static
directories. - Retrieve files only through authenticated and authorized
backend operations. - Validate file type, size and upload permissions. -
Use generated storage keys; never trust a supplied filename as a
filesystem path. - Define retention and deletion policies. - Back up
original-file storage separately from PostgreSQL and document
coordinated recovery.

PostgreSQL supports `BYTEA` and Large Objects, but do not introduce
database-backed file storage by default. Prefer file storage plus
metadata unless measured requirements justify another approach.

A PostgreSQL `pg_dump` is a database backup/export; it is not a
substitute for retaining original Excel/CSV uploads.

### 4.3 `import_batch`

One row represents one processing attempt/import batch.

Suggested fields: - `id` --- primary key. - `report_type_id` --- foreign
key. - `source_file_id` --- foreign key. - `status` --- explicit
lifecycle such as RECEIVED, PROCESSING, VALIDATING, STAGING, ENRICHING,
COMPLETED, FAILED. - `is_complete_snapshot` --- whether this import
represents a complete report snapshot. - `started_at`, `completed_at`. -
`uploaded_by`. - `parser_version`. - `mapping_version`. -
`detected_sheet_name` and `detected_header_row`, where relevant. -
`total_rows_detected`, `valid_rows`, `rejected_rows`,
`persisted_rows`. - Structured error code/details sufficient for
diagnostics.

A failed or partial import must not be treated as a complete snapshot
and must not cause findings to be marked resolved.

Publish a batch as the active report version only after parsing,
validation, enrichment, persistence and consistency checks succeed.

### 4.4 Staging

Use a staging step/table or equivalent bounded processing mechanism to
validate parsed rows before publishing them.

Requirements: - Keep staging isolated from user-facing queries. - Avoid
loading an unbounded workbook or all findings into heap memory. -
Process large files in controlled chunks. - Validate required
identifiers and field types before final persistence. - Record rejected
rows and reasons rather than silently discarding them. - Use batch
inserts/updates where appropriate. - Make retries idempotent. - Define
cleanup rules for staging data after success/failure.

Do not add a permanent staging table if the existing architecture
already has a reliable streaming/batch staging mechanism. Inspect and
reuse existing components.

### 4.5 `finding`

Represents the stable logical identity of a finding across imports.

Suggested fields: - `id` --- internal primary key. - `report_type_id`
--- foreign key. - `source_key` --- validated source identifier. -
`created_at`.

Candidate uniqueness rule:

`UNIQUE (report_type_id, source_key)`

Confirm the actual identity scope before applying the constraint. If
identity is scoped by tenant, source system, project or another
dimension in the existing application, include that dimension.

Do not create identity from mutable descriptive fields such as title,
hostname or risk rating.

Handle missing identifiers explicitly. Do not map all missing
identifiers to one shared value or collapse unrelated rows.

### 4.6 `finding_snapshot`

Stores the imported state of a finding for a specific import batch.
Preserve historical snapshots according to the retention policy.

Suggested fields: - `id` --- primary key. - `finding_id` --- foreign key
to `finding`. - `import_batch_id` --- foreign key to `import_batch`. -
Common typed fields used by queries, such as risk rating, risk score,
severity, compliance status, first-found timestamp, last-found
timestamp, display name, hostname and IP address, where applicable. -
`source_values` --- optional JSON/JSONB for uncommon source-specific
attributes that must be preserved. - `created_at`.

Suggested uniqueness rule:

`UNIQUE (import_batch_id, finding_id)`

Derive the exact common columns and report-specific fields from the
existing normalized output contracts and codebase. Do not add
speculative columns just because they appear in this example.

Use typed SQL columns for frequently filtered, sorted, joined or
aggregated values. Use JSON/JSONB only for less common or evolving
source attributes. JSON/JSONB must not replace the relational model for
the entire finding.

Do not overwrite a previous snapshot when the same logical finding
appears in a later import.

### 4.7 Enrichment and inventory entities

Model meaningful entities and relationships, not one table per output
column.

Inspect existing inventory/CMDB structures first. Where appropriate,
maintain entities such as: - Asset (including Server, Network and
GCP/Cloud classifications). - Application. - Employee/owner. - Inventory
import/version.

Use foreign keys to reference resolved entities or the inventory version
used for enrichment.

Preserve independent field resolution: failure to map one field must not
cancel other successful mappings.

Choose relationships based on actual cardinality: - If each snapshot has
at most one asset/application/owner, references on the snapshot or a
one-to-one enrichment record may be sufficient. - If a finding can map
to multiple entities, or mapping attempts/history must be audited, use a
separate relationship/mapping table.

Do not create one mapping table per output column. Do not use generic
EAV storage for core attributes.

Preserve existing hostname normalization and ambiguity rules. Do not
introduce fuzzy matching that can map distinct hosts incorrectly.

### 4.8 Remediation and user-managed state

Keep application-managed remediation information separate from immutable
imported snapshot data.

Inspect the existing remediation implementation before changing it.
Preserve existing statuses, dates, comments, approvals and authorization
rules.

Associate remediation state across imports using stable finding
identity. If remediation history is required by the current application,
retain it as an auditable history rather than overwriting prior state.

A new import must not silently reset remediation state.

### 4.9 Current/active report version

Provide a reliable way to identify the currently published complete
import for a report type and relevant scope.

This may use a report-version/current-batch table or an existing
equivalent. Avoid duplicating current-version state in multiple places.

Update the current pointer only after a batch is successfully completed
and validated. Define and test publication ordering/locking so
concurrent imports cannot accidentally publish an older batch over a
newer one.

## 5. Query and performance requirements

### 5.1 Shared filter semantics

Create or reuse a shared backend filtering specification so Comments
aggregation and Data-tab drill-down use the same filters and
authorization rules.

The clicked pivot value is an additional filter; it must not erase
existing selected filters.

Avoid separate, subtly different implementations of filter logic in
frontend and backend.

### 5.2 Pagination

-   Use database-side pagination; do not load all findings into
    application memory and paginate in Java.
-   Return the current page and an accurate total count where required
    by the UI.
-   Define deterministic sorting with a unique tie-breaker.
-   Keep filters consistent across page navigation.
-   Consider keyset/cursor pagination for very deep result sets after
    measuring offset-pagination cost.
-   Do not allow pagination to make pivot counts and Data-tab results
    disagree.

### 5.3 Aggregation

-   Calculate pivot counts in the database using grouped queries where
    appropriate.
-   Do not fetch every finding into Java/JavaScript solely to calculate
    counts.
-   Preserve current zero-count category behaviour.
-   Apply the same report scope, active filters and authorization scope
    to aggregation and drill-down.

### 5.4 N+1 prevention

For bulk imports: - Collect distinct normalized lookup keys. - Resolve
inventory data in bulk. - Use bounded `IN` batches or another measured
bulk lookup strategy. - Build in-memory lookup maps where safe. - Batch
persistence. - Avoid repository calls inside per-finding loops.

For read APIs: - Prefer DTO projections for list/dashboard endpoints. -
Use fetch joins, entity graphs or batch fetching only where
appropriate. - Do not change every relationship to EAGER. - Avoid
returning full entity graphs from REST endpoints.

### 5.5 Indexing

Do not add indexes blindly. Inspect actual queries and identify frequent
predicates, joins, sort keys and grouping columns. Validate candidate
indexes using PostgreSQL `EXPLAIN (ANALYZE, BUFFERS)` on representative
data.

Potential candidates, subject to actual query patterns: -
`finding_snapshot(import_batch_id, risk_rating)`. -
`finding_snapshot(import_batch_id, environment)`. -
`finding_snapshot(import_batch_id, application_id)` or the relevant
application foreign key. -
`finding_snapshot(import_batch_id, asset_type)` or the relevant asset
foreign key. - `finding_snapshot(finding_id, import_batch_id)`. -
`finding(report_type_id, source_key)` via its unique constraint. -
Foreign-key columns used in frequent joins.

These are candidates, not a mandate to create every index. Composite
index order must reflect real predicates and selectivity. Measure read
improvement against insert/update overhead and storage cost.

### 5.6 Caching

Do not introduce caching as the first optimization.

First establish correct query behaviour and measure database
performance. Add caching only for demonstrated repeated expensive reads,
with explicit invalidation when a new batch is published or relevant
state changes.

Do not let cached pivot counts or Data-tab results survive a
report-version or filter-scope change incorrectly.

### 5.7 Connection pooling and transactions

-   Configure and monitor a bounded connection pool for each
    environment.
-   Keep transactions short; do not hold database transactions open
    while parsing large files or performing slow non-database work.
-   Choose transaction boundaries that preserve batch consistency and
    recoverability.
-   Tune pool size based on database capacity and concurrency, not
    arbitrary high values.
-   Do not use one enormous transaction for an unbounded import without
    measuring lock, log and rollback costs.

## 6. Import correctness and reconciliation

-   A batch can resolve missing findings only when explicitly marked as
    a complete snapshot and successfully published.
-   Failed, rejected or partial imports must not resolve findings.
-   Preserve existing New, Repeated, Resolved and Returned definitions.
-   Ensure AppSec reconciliation uses Record ID, not the removed Finding
    ID.
-   Verify stable identity rules for every other report type from the
    current implementation.
-   Preserve original file and import lineage.
-   Make retries idempotent.
-   Do not publish partial writes as the active dataset.
-   Prevent duplicate finding snapshots within the same batch.

## 7. Security, privacy and operational management

-   Keep uploaded files outside public static paths.
-   Enforce authentication and authorization on file access and finding
    queries.
-   Validate upload size, type and content; prevent path traversal.
-   Use parameterized SQL and safe query construction.
-   Never log credentials, sensitive file contents or entire uploaded
    rows.
-   Log import IDs, batch IDs, correlation IDs, stage durations, counts
    and safe error details.
-   Define database backup and restore procedures.
-   Back up original-file storage as well as PostgreSQL; test
    coordinated recovery.
-   Define retention for raw files, failed staging data, import history
    and snapshots.
-   Use migrations for schema evolution.
-   Keep secrets out of source control.

## 8. Observability and performance testing

Establish a baseline before optimization.

Measure: - Import total duration and per-stage duration. - Rows parsed,
accepted, rejected and persisted. - Rows/second during ingestion. - API
p50, p95 and p99 latency. - Query execution time and rows
scanned/returned. - SQL statements per request. - Connection-pool
active/idle/waiting counts. - JVM heap and garbage collection during
large imports. - Database table/index size and growth. - Concurrent-user
behaviour.

Test representative datasets at increasing sizes, for example: - 10,000
findings. - 100,000 findings. - 500,000 findings. - 1,000,000 findings.

These are test sizes, not guaranteed capacity targets. Include realistic
distributions, repeated findings across versions, different report
types, active filters and concurrent requests.

Test Comments pivot and drill-down together: 1. Calculate a pivot count
with active filters. 2. Click a category. 3. Retrieve all matching
Data-tab pages. 4. Verify the total equals the pivot's filtered count.
5. Verify no duplicate or missing finding identities across pages. 6.
Verify changing the active import version invalidates stale results.

## 9. Implementation workflow for the coding agent

Before changing code:

1.  Inspect existing entities, repositories, services, controllers,
    DTOs, migrations, import pipeline, report identity rules, Comments
    pivot and Data-tab drill-down.
2.  Produce a concise current-state schema and dependency map.
3.  Identify existing tables that already fulfil proposed roles.
4.  Identify data migration risks and records needing backfill.
5.  Propose the smallest safe migration sequence.
6.  Do not create duplicate tables or duplicate business logic when
    existing components can be evolved.

Implement incrementally:

1.  Confirm the logical model and report identity rules.
2.  Add/modify migrations and entities without destroying existing data.
3.  Add data migration/backfill where required.
4.  Add repository/query changes and shared filter semantics.
5.  Update import processing for batch writes and safe publication.
6.  Preserve Comments pivot and Data-tab drill-down.
7.  Add H2 tests and PostgreSQL integration tests.
8.  Benchmark representative query and import workloads.
9.  Document deployment and recovery steps.

For each phase: - Make small, reviewable changes. - Add tests before or
alongside behaviour changes. - Run the existing test suite. - Do not
silently change API contracts or UI behaviour. - Report changed files,
migrations, tests, measured results and remaining risks. - Stop and ask
for clarification if the existing code contradicts a requirement or a
destructive migration appears necessary.

## 10. Acceptance criteria

The work is complete only when:

-   H2 local development and test workflows still work.
-   PostgreSQL integration tests and migrations pass.
-   Existing data is preserved through migration.
-   Original uploaded files remain retrievable by authorized users.
-   Every import has traceable source-file and batch lineage.
-   Historical snapshots remain queryable.
-   AppSec uses Record ID and does not depend on Finding ID.
-   Other report identity rules are explicitly verified.
-   Missing Application ID and Public Facing values display as `NA`
    without compromising database types.
-   Header and worksheet detection requirements remain satisfied.
-   SERVER is replaced with Server in the agreed application scope.
-   Remediation state survives subsequent imports.
-   Failed/partial imports cannot become active complete snapshots or
    resolve findings.
-   Comments tab UI and pivot behaviour remain unchanged.
-   Clicking a pivot value preserves all active filters and adds the
    selected pivot filter.
-   Pivot counts and Data-tab totals agree under the same scope.
-   Pagination returns all matching findings without duplicates or
    omissions.
-   N+1 patterns are removed from identified high-volume paths.
-   Indexes are supported by measured query plans.
-   Performance results are documented at tested data sizes.

## 11. Open decisions that require codebase inspection

This specification intentionally does not assume: - Exact current
entity/table names. - Final set of common finding columns. - Identity
key for every non-AppSec report. - Whether the application is
multi-tenant. - Whether findings can map to multiple
assets/applications. - Final retention period. - Exact production
PostgreSQL version. - Required performance SLOs.

The coding agent must inspect the project and resolve these decisions
with evidence before finalizing physical DDL.

Do not implement speculative partitioning, pure EAV storage, a giant
generic master table, or broad caching without measured justification.
