# VAPT Management — Master Implementation Plan

**Document type:** Project source of truth / implementation handoff  
**Version:** 1.0  
**Created:** 2026-11-29  
**Status:** Approved plan; Phases 5–9 implementation is in progress and acceptance remains open. See the dated status checkpoint below.
**Repository location:** Project root (`VAPT-MASTER-IMPLEMENTATION-PLAN.md`)

> **Purpose:** This document preserves the complete product decisions, architecture decisions, implementation sequence, and acceptance criteria for the VAPT Management application. A future developer or coding agent must be able to read this file first and continue without depending on previous chat history.
>
> **Important:** This is a plan and handoff document, not evidence that its future tasks are already implemented. Never mark a task complete until the code change and the required verification have actually succeeded.

---
## 0. How to use this document

1. Read this document before changing code.
2. Treat the current repository as the implementation truth. Inspect code, migrations, configuration, and tests before relying on an old status report.
3. Treat the latest explicit user decision as the business requirement. This master plan consolidates the decisions available on 2026-11-29 and supersedes older instructions wherever they directly conflict with a newer decision recorded here.
4. Do not rewrite working modules just because a new architecture is being discussed. Extend the existing modular monolith and migrate data safely.
5. At the end of every implementation session, update **Section 14 — Progress and handoff log** and check off only verified work.
6. If implementation discovers a genuine business-rule conflict that this plan does not resolve, record the evidence and ask one focused question. Do not silently invent a rule.

### Source-of-truth priority

1. Latest explicit user decisions recorded in this document.
2. Current repository code, database migrations, and automated test results for what is actually implemented.
3. This master plan for intended target behaviour and sequence.
4. Older handoffs and specifications as historical context. Older documents must not override a newer explicit decision here.

### Existing documents to retain as supporting references

- `VAPT_Project_Analysis.md` — static review of the supplied source archive and known technical risks.
- `VAPT-HANDOFF(20261122-194625).md` / latest supplied handoff — reported implementation status through dashboard, Comments pivot and Data drill-down.
- `comments_tab_pivot_and_data_drilldown.md` — earlier pivot, filtering, pagination and table requirements; update/override where this master plan is newer.
- `vapt_extraction_and_mapping_spec.md` — report extraction and CMDB mapping contract.
- `database-architecture-performance-spec.md` — database, import, query and operations guidance.
- `VAPT_Overall_Optimization_Implementation_Plan.md` — performance and verification requirements; this master plan resolves its older generic-observation and Comments-workflow wording where it differs from the user's newer decisions.

---

## 1. Product objective

Build a production-minded, secure VAPT Management application for six independent vulnerability assessment / penetration testing report types. The application must support reliable ingestion, CMDB enrichment, weekly snapshots, finding lifecycle reconciliation, comments and remediation, historical comparison, dashboards, searchable data, exports, access scopes, and auditable activity.

It must be suitable for the current local development workflow and provide a credible path to a PostgreSQL production deployment. It must not depend on hosted third-party APIs, cloud analytics, external telemetry, public CDNs, or sending report data outside the environment.

### Main user journeys

- An administrator uploads a report and the correct CMDB versions are used for enrichment.
- Users see only findings permitted by their server-enforced scopes.
- Users navigate Comments by **IP address → Application → AppTag / Finding summary → individual findings**.
- Users can view and edit comments and remediation information for an individual finding.
- Clicking a non-zero Critical / High / Medium / Low count takes the user to the corresponding filtered records in Data.
- Users can inspect report data in a readable spreadsheet-style table.
- Administrators can compare weekly snapshots and inspect who changed comments or remediation and when.
- New imports preserve historical observations and user-managed state for the same stable finding identity.

---

## 2. Fixed technology and environment decisions

| Area | Decision |
|---|---|
| Backend language | Java 21 |
| Backend framework | Existing Spring Boot 4.1.2 project; verify exact dependency resolution in the active repository |
| Application architecture | Modular monolith; do not introduce microservices for this workload |
| Frontend | Existing React 18 + TypeScript + Vite project |
| Charts | Existing Apache ECharts / `echarts-for-react`, bundled locally |
| ORM / persistence | Existing Spring Data JPA / Hibernate patterns; SQL projections/native SQL where justified by measured query needs |
| Schema evolution | Flyway only; use new forward migrations |
| Local development DB | H2, file-backed for normal local development |
| Automated local tests | H2 in-memory where suitable |
| Integration-test DB | Real PostgreSQL instance, not only H2 compatibility mode |
| Production DB | PostgreSQL |
| Authentication | Existing Spring Security session-based authentication unless a later SSO integration is approved |
| Password handling | BCrypt/PasswordEncoder; no plaintext passwords, passwords or hashes in Git/logs |
| File parsing | Existing streaming CSV / POI XLSX and XLS paths |
| File storage | Original uploads stored locally outside the web root; production location is configurable and backed up |
| External runtime services | None required |

### Database profile contract

- `dev`: H2 file database.
- `test`: H2 in-memory database for fast automated tests.
- `integration-test` (or the agreed equivalent): PostgreSQL datasource and PostgreSQL-specific integration tests.
- `prod`: PostgreSQL datasource supplied through environment variables / secret configuration. No production credentials committed to source.

Production must not silently fall back to H2. Startup should fail clearly if required PostgreSQL configuration is missing.

### Portability rules

- Do not edit a Flyway migration that may already have been applied. Add a new migration.
- Do not assume H2 passing proves PostgreSQL compatibility.
- Resolve H2/PostgreSQL type differences, including the existing `CLOB` usage identified in the source analysis.
- Use portable SQL where reasonable. Use separate migration locations or dialect-specific implementations only when there is a concrete need and both paths are tested.
- Use UTC/`Instant` for audit timestamps; format timestamps for the viewer's local timezone in the UI.
- Do not use Hibernate `ddl-auto=update` as the production migration mechanism.

---

## 3. Confirmed capacity and operational assumptions

These are planning assumptions, not verified capacity guarantees.

| Item | Planning assumption |
|---|---:|
| CPU | 16 cores |
| RAM | 16 GB |
| Server storage | 1 TB |
| Deployment | Spring Boot and PostgreSQL on the same server initially |
| Combined weekly volume across all six reports | 300,000–400,000 observations/records |
| Historical structured-data retention | 3 years |

At 52 weekly snapshots per year, three years implies approximately **46.8–62.4 million observation rows** before indexes and database overhead. Actual storage must be measured with representative source and enriched payloads. For example, if each fully allocated row averaged 2 KiB, the raw row footprint alone would be roughly 96–128 GB; the actual database will also include indexes, JSON/text values, WAL, free space and maintenance overhead. Do not make a three-year capacity guarantee from this estimate alone.

### Resource guardrails to validate with load tests

- Keep at least 20% of the database volume free as an operating target.
- Bound import worker concurrency and database connection pools; tune from measurements, not guesses.
- A JVM heap around 3–4 GB is an initial test hypothesis on the 16 GB combined host, not a final production setting.
- Keep source upload files separate from the database data directory. A second folder on the same physical volume does not provide disk-failure isolation.
- Backups must be stored off the application/database host.
- Measure import throughput, API p95/p99 latency, DB/index size, JVM heap/GC, WAL, disk, and restore time.

### Partitioning

Monthly partitioning for the six high-volume observation tables is a candidate, not a precondition. First implement the correct schema and measure realistic PostgreSQL query/write patterns. If partitioning is needed, include the partition key in all relevant unique/primary-key constraints, automate future partition creation, and test retention/partition pruning. Do not partition small management tables without evidence.

---

## 4. Report types, identity, and output contracts

### Six independent report types

1. Internal VA Brinqa
2. GCP VA (existing code/handoff has a `GCP_VA_REPORT` canonical identifier; verify the business label before changing keys)
3. WIZ VA
4. Verizon Network PT
5. Verizon GCP PT
6. AppSec Findings PT

Each report has its own upload history, active snapshot, finding namespace, dashboard context, reconciliation, and observation storage. Never combine Internal VA Brinqa with GCP/GCP VA.
- Switching between report sections must not carry the previous section's local filters, Comments breadcrumbs, notices, selected finding, or dialog state into the next section. Section URLs must identify their section; browser history may restore a prior section's own route when navigating Back.

### Stable finding identity

- First five VA/PT report types: stable identity is **UID**, scoped by report type/section and the appropriate finding scope.
- AppSec Findings PT: **Record Id** is the canonical identity. The latest user decision is that Finding ID and Record Id are the same identity; retain Record Id and remove Finding ID from final processed output. Update parser, persistence, reconciliation, comparison, comments, remediation, APIs, UI, exports, constraints, fixtures and tests consistently.
- Do not identify a finding by row number, AppTag, display name, risk rating, IP address, or import batch.
- Identical UID/Record Id values in different report sections must never collide.
- Validate duplicate, blank and ambiguous identifiers. Do not silently merge uncertain records.

### Source fields — five general VA/PT reports

Extract the agreed canonical fields:

`Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets`.

Do not include `Severity` as a final field for these five reports. The risk grouping for these reports uses `Risk Rating`.

### Source fields — AppSec Findings PT

Retain:

`Record Id`, `Primary Owner`, `Title`, `Severity`, `Detailed Finding Description`.

AppSec grouping uses `Severity`. Final AppSec output must retain `Record Id` and remove the redundant `Finding ID` field.

### Final output column counts

- Internal VA Brinqa: 26 columns.
- GCP/GCP VA, WIZ VA, Verizon Network PT, Verizon GCP PT: 25 columns each.
- AppSec Findings PT: 9 columns after removing Finding ID.

Use the established output-column definitions and exact ordering from the mapping specification and existing export service. Do not independently recreate column lists in multiple components. Reuse one authoritative section-aware definition where feasible.

### AppTags derivation

Preserve the existing agreed AppTag extraction decision order and tests. Do not adjust its formula as a side effect of UI, database or performance changes.

---

## 5. CMDB and enrichment decisions

### Logical CMDB datasets

Keep these datasets logically independent and versioned:

1. Server Inventory (human-facing name; historically labelled SERVER)
2. Network Inventory
3. GCP Inventory
4. Application Inventory
5. TuHeadCount EE & CWR

The existing implementation stores CMDB rows in a generic, versioned `cmdb_record` model with dataset keys and lookup projections. This is an accepted existing architecture unless measurements or query constraints prove it inadequate. Do not automatically rewrite the CMDB into five physical typed tables.

Use **Server** in user-facing labels and documentation. Preserve existing internal dataset keys and historical migrations unless a carefully tested forward migration is genuinely needed.

### Inventory fields

Server / Network / GCP inventory fields:

`Name`, `Hostname`, `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, `Application ID`.

Application Inventory:

`ApplicationId`, `Plan Application Owner 1`, `Plan Application Owner 2`.

Owner Email Mapping:

`Preferred Name`, `Associated's Email`, `CM4`, `CM5`, `CM6`.

### Mapping behaviour

- Internal VA performs independent lookup against Server, Network and GCP inventories. Asset classification is Server, Network, GCP/Cloud, or Unidentified when unmatched/ambiguous.
- Verizon Network PT uses Network inventory only.
- Verizon GCP PT, WIZ VA and GCP/GCP VA use GCP inventory only. Do not silently fall back to Server.
- `OwnedBy` maps to Owner Email Mapping `Preferred Name`; retrieve email and CM4/CM5/CM6.
- `Application ID` maps to Application Inventory `ApplicationId`; retrieve the two Plan Application Owner fields.
- AppSec Primary Owner maps to Owner Email Mapping only; do not perform asset/application inventory mapping for AppSec.
- Normalize lookup keys without mutating original source values. Hostname short-label/FQDN matching must be unambiguous.
- Missing source inventory column: `NA`. A present source column with no trustworthy row match: `Unidentified`.
- Preserve CMDB version IDs used for enrichment on each report batch. Historical observations must not be rewritten when CMDB changes later.

---

## 6. Comments tab — exact intended UX and workflow

**This section is the approved target and supersedes older instructions that said to leave the existing Comments workflow unchanged.** The screenshot supplied on 2026-11-29 is the layout reference.

### 6.1 Navigation hierarchy

The Comments tab must not initially show a flat table with IP, Application and AppTag columns all mixed together. It must guide the user through three levels:

1. **IP list:** On opening Comments, show the distinct IP addresses the authenticated user is allowed to access.
2. **Application list:** Clicking an IP shows the applications associated with that IP only.
3. **AppTag / Findings pivot:** Clicking an application opens the pivot table for that application. Show the selected application name above the table, not as a repeated table column.

Provide breadcrumbs or a clear Back action so the user can move from findings to applications to IPs without losing the Comments context.

### 6.2 Pivot layout

Preserve the screenshot's compact pivot layout and column order:

| AppTag / Finding | Critical | High | Medium | Low | Comments | Remediation |
|---|---:|---:|---:|---:|---|---|
| Finding A | count | count | count | count | visible comment preview + Edit | remediation summary + Edit |
| Finding B | count | count | count | count | visible comment preview + Edit | remediation summary + Edit |

The pivot rows are summaries. They are not individual finding records and must not be used as the persistence key for comments or remediation.

### 6.3 Comments cell

- Replace the current generic `View / Add` link with visible saved comment content (a compact preview or the applicable current comment text).
- Provide an **Edit** action that opens the comment editor for the individual finding(s) represented by the selected AppTag context.
- When no comment exists, show a clear empty state such as `No comment yet`; the Edit action opens an empty editor for adding the first comment.
- The editor must resolve the actual individual finding ID / stable identity. Do not save a single AppTag-level comment and imply that it belongs to every finding in that group.
- If multiple findings share an AppTag, present the findings in the next detail step and allow the user to select the specific finding being commented on.
- In the individual findings table, show the latest active finding-level comment with its actor display name and saved timestamp inline; provide Add comment when none exists and a view/edit action for comment history.
- Existing legacy group-level comments must be preserved. Do not automatically attach a legacy group comment to every finding. Make legacy vs finding-level semantics explicit during migration/display.

### 6.4 Remediation cell and editor

- Keep remediation interaction in the **Remediation** column of the pivot, but make clear that the data is a group summary only.
- Editing remediation must take the user to the individual findings represented by that AppTag. Save remediation against the selected finding's stable identity, never the AppTag or pivot row.
- Use a single-selection remediation action picker for the agreed actions. Do not collect a remediation owner/name; the authenticated actor is the audit identity.
- Preserve current action semantics found in Flyway V13 and `FindingWorkflowService`: `FALSE_POSITIVE_RAISED`, `FALSE_POSITIVE_APPROVED` (Admin approval only), `REMEDIATED`, and `REMEDIATION_DATE` with a required date. `REMEDIATION_DATE` is a date action/value with its own selected date, not a normal status. Do not introduce `Not Applicable`.
- Do not add a remediation owner/name field or migration. Preserve existing action history; retain any already-applied legacy owner column without reading or writing it.

### 6.5 Finding detail editing and audit identity

When a user saves a comment or remediation update:

- Persist it against the stable `finding_id` relationship and report section.
- Store authenticated actor identity server-side. The UI displays the actor's readable username/display name, not an opaque user ID.
- Store an immutable server-generated UTC timestamp (`Instant`). Display it in the user's local timezone with an understandable date/time format.
- Keep comment text and sensitive finding details out of ordinary application logs.
- Preserve prior comment revisions and remediation actions. Do not overwrite the only historical copy.
- Admin audit/history views must be able to identify who performed each change, what changed, and when.

### 6.6 Individual finding detail and risk-rating navigation

- Selecting an AppTag opens the set/list of individual findings belonging to that IP + application + AppTag context.
- The individual finding list shows enough context to distinguish findings, including stable identifier, display name/title, and applicable risk rating/severity.
- Clicking a non-zero Critical / High / Medium / Low count navigates to the existing Data tab with the matching report, IP, application, AppTag and risk filter.
- Zero-count cells are disabled/non-interactive.
- VA/PT risk filter uses `Risk Rating`; AppSec severity uses `Severity` if/when its Comments policy is approved.

### 6.7 Comments/Data navigation state isolation

- Comments navigation state and Data table filters must be separate, explicit state domains.
- Preserve selected IP/application/AppTag and Comments breadcrumb when returning from Data.
- Do not leave stale Data-only filters applied to the Comments pivot after the user returns.
- URL state should be structured and shareable where appropriate. Use distinct query keys or route state for Comments navigation and Data filters.
- Browser Back/Forward and refresh must restore the correct tab/context without merging unrelated filters.
- Clicking a risk count must add the selected severity filter without erasing applicable report/snapshot/user filters.

### 6.8 AppSec policy limitation

The supplied handoff keeps AppSec Comments unavailable because USER access scope/grouping policy is not defined. Preserve that restriction until an explicit AppSec Comments authorization model is approved. Do not silently enable it for all users. The AppSec Data access restriction also remains as currently configured unless separately approved.

---

## 7. Comment and remediation persistence model

This is a logical target. Inspect current entities and tables before implementing; reuse the existing `finding`, `finding_comment`, `finding_remediation_action`, and audit infrastructure where safe.

### Comments

- Finding-level comments must reference the stable `finding_id` and report section.
- Add append-only comment revision/history storage (for example `finding_comment_history`) with comment ID, revision number, event type (CREATED / EDITED / DELETED), text snapshot, actor user identity, and UTC timestamp.
- Keep current comment state easy to query for the pivot; keep history immutable.
- Soft delete comments; do not erase history.
- Support audit/as-of inspection of earlier comment versions.
- Retain existing group-level comments as legacy records; do not silently remap them.

### Remediation

- Reuse the current append-only `finding_remediation_action` model and history API where possible.
- Every action is attached to one stable finding identity.
- Do not collect or persist a remediation owner/name. Derive the audit actor from the authenticated server principal and expose a readable display name in history.
- Preserve the Admin-only approval rule for `FALSE_POSITIVE_APPROVED`.
- Use a date field for `REMEDIATION_DATE`; validate that the date is present only for that action.
- Maintain an immutable action history with actor and timestamp.

### Historical data safety

- No migration may discard old comments, remediation actions, or audit events.
- Backfill only when the source relationship is provably correct. Ambiguous legacy group comments remain group-level.
- Add migration tests for old rows, null/legacy finding associations, timestamps, actor identities, and new finding-level history.

---

## 8. Data tab — spreadsheet-style readability

The Data tab must retain all finalized report columns. The aim is a readable spreadsheet-like data grid, not an attempt to recreate the full Excel application.

### Required presentation

- Stable column widths appropriate to value types and typical content.
- Sticky header while vertically scrolling.
- Horizontal scrolling across all columns; never squeeze the entire 25/26-column schema into narrow unreadable cells.
- Sensible alignment: identifiers/text left, counts/numbers right, dates consistent, ratings visually legible.
- Long descriptions/results/targets wrap and remain fully accessible. Avoid permanent ellipses/clipping.
- Consistent row heights and header-to-cell alignment; no sticky-header overlap.
- Distinguish source fields and CMDB-enriched fields where useful without changing the finalized schema.
- Keep column order exactly aligned with the report output/export specification.
- Laptop viewport must remain usable; larger displays should use available space.

### Data interaction and scalability

- Keep server-side filtering, sorting, pagination, and accurate total counts.
- Sort fields must be allowlisted; filter values must be parameterized.
- Sorting must be deterministic with a unique tie-breaker.
- Do not load hundreds of thousands of rows into React. Use bounded pages and consider row virtualization only if it remains compatible with wrapped/variable-height values.
- Ensure all columns remain accessible through horizontal scroll; do not hide columns as a shortcut.
- Preserve URL-driven Data filters and ensure they do not leak into Comments state.

---

## 9. Database and snapshot architecture target

### 9.1 Current source state

The supplied source analysis reports one physical `finding_observation` table serving all six report sections through `report_section_id` and shared repositories/services. There are approximately 74 `FindingObservation` references across 12 source files. The codebase already has `finding`, `import_batch`, `report_import_record`, CMDB versioning, lifecycle events, comments and remediation actions.

### 9.2 Agreed target: six physical observation tables

The agreed direction is to keep the report observations physically independent:

1. `internal_va_observation`
2. `gcp_va_observation` (confirm whether the legacy GCP canonical identifier is actually a naming error before renaming any section key)
3. `wiz_va_observation`
4. `appsec_findings_observation`
5. `verizon_network_pt_observation`
6. `verizon_gcp_pt_observation`

Each observation belongs to one import batch and one stable finding identity. Tables can evolve independently where report schemas legitimately diverge. Common columns and query behaviour should be kept consistent where practical.

### 9.3 Shared management model

Reuse existing equivalents where present. Do not create duplicate tables merely to match these logical names.

- Report-type / report-section registry.
- `source_file` — immutable original-file metadata and checksum.
- `import_batch` — one report upload, status, completeness, row counts and version.
- `report_head` or the existing active-batch mechanism — latest committed batch per report type.
- Existing `finding` entity/table as the stable identity registry, or a carefully migrated replacement if it cannot support the requirements.
- `reconciliation_run` / existing reconciliation run table and item/event history.
- `finding_change` — field-level old/new values and source-vs-enrichment change classification, if not adequately represented by current event/history tables.
- `comparison_run` and selected comparison-batch association for multi-snapshot comparisons.
- `finding_comment` current state plus append-only comment history.
- Existing `finding_remediation_action` action history with server-derived actor identity; no remediation owner/name field.
- Existing `finding_event` / audit event infrastructure for lifecycle and administrative actions.
- Existing user and scope tables/services.

### 9.4 Data provenance and enrichment

- Keep source-reported values distinct from CMDB-enriched values.
- Retain each import's exact CMDB version references.
- Do not rewrite prior snapshots when CMDB inventory is updated.
- Keep uploaded originals immutable and checksummed.
- Avoid redundant full JSON copies across staging, enrichment and observations unless there is a measured or audit requirement. Profile actual allocated row sizes before removing any provenance.

### 9.5 Safe migration sequence

1. Baseline current schema, row counts, foreign keys, constraints and indexes on the H2 dev DB.
2. Create disposable clean H2 and PostgreSQL databases.
3. Define common identity and batch relationships; profile duplicates/missing identities.
4. Add new tables and compatibility code with forward Flyway migrations.
5. Backfill observations by report section in bounded chunks, preserving source/enrichment and batch IDs.
6. Verify per-section counts, identity counts, checksums or deterministic row-level equivalence, and comments/remediation links.
7. Switch read/write paths behind tested application code; preserve rollback/recovery strategy.
8. Remove old-table usage only after all report queries, exports, dashboards, comments and reconciliation are verified.
9. Retire legacy structures only in a later migration after an explicit successful cutover and backup.

Do not perform a one-step destructive `DROP TABLE finding_observation` migration.

---

## 10. Weekly reconciliation and historical comparison

### Weekly reconciliation

Run independently for each report type, using consecutive committed snapshots:

- W1 → W2
- W2 → W3
- W3 → W4

Classification rules:

- First-ever snapshot: BASELINE, not NEW.
- Present in previous and current committed snapshots: CARRIED / existing.
- Present now and never previously seen in that report namespace: NEW.
- Present now, absent in the immediately previous snapshot, but seen in earlier history: REOPENED.
- Present in previous but absent in current complete committed snapshot: RESOLVED for comparison/lifecycle classification.
- Missing from a partial, failed or uncommitted import: never RESOLVED.

Preserve the existing administrator review/closure workflow as currently implemented unless the user explicitly changes it. A comparison classification of RESOLVED must not bypass any currently required closure approval.

### Four-week / monthly comparison

- User can choose four weekly snapshots (and the design may permit more later) of the **same report type**.
- Do not compare different report types in one comparison run.
- Store comparison metadata and ordered selected batches; do not duplicate all finding rows into a separate comparison copy.
- Show each finding's presence/status over the selected snapshots and meaningful field changes.
- Compare both source-field changes and enrichment-field changes; do not report a CMDB owner update as a source report change.
- Validate that every selected batch is committed, chronologically ordered, distinct, from one report type and visible under the caller's scope.
- Prefer set-based PostgreSQL queries or bounded streaming/keyset reads over loading millions of historical identities into a single Java collection.

---

## 11. Import, reconciliation, and query performance requirements

- Preserve streaming CSV/XLS/XLSX parsing.
- Keep original source uploads immutable and outside the web root.
- Process rows in configurable bounded batches; do not materialize entire workbooks or all findings in heap.
- Build CMDB lookup indexes per immutable CMDB version; bulk resolve distinct targets; avoid one lookup query per report row.
- Keep import states and stage durations; publish a new active batch only after validation, staging, enrichment and reconciliation succeed.
- Preserve the prior active batch on any failure.
- Avoid one enormous transaction across 300K–400K rows. Use durable chunk progress and short transaction boundaries, with an atomic final publication step.
- Use DTO projections for dashboard and list endpoints; prevent N+1 queries.
- Push filters, sorts, counts and pagination into the database.
- Ensure pivot count and Data drill-down share exactly the same report/snapshot/filter/scope semantics.
- Add only evidence-based indexes and validate query plans using PostgreSQL `EXPLAIN (ANALYZE, BUFFERS)`.
- Do not add caching before query correctness and performance are measured. Invalidate any future cache on import publication, comment/remediation change, CMDB version change, or scope change as applicable.
- Remove the dashboard pattern that fetches all findings page-by-page into React to calculate charts; dashboard aggregates should be computed server-side.
- Keep connection pools and executor queues bounded.

---

## 12. Security, privacy, and auditability

- Enforce authorization and user scopes in every backend query and mutation. Hiding UI controls is not authorization.
- Validate access again when a user opens an IP, application, AppTag, finding, comment or remediation editor. Prevent IDOR across users/scopes/report types.
- URL query parameters are filters, never proof of authorization.
- Parameterize all values and allowlist sort fields.
- Keep raw files outside public static directories and prevent path traversal.
- Keep secrets and local configuration out of GitHub.
- Never commit real VAPT exports, real employee data, production DB files, upload folders, passwords, session data, or credentials.
- Keep report text, comment content, passwords, tokens, session cookies and full inventories out of ordinary logs.
- Use application logs for operational diagnostics, metrics for aggregates/timings, and append-only database audit events for user actions.
- Audit comment create/edit/delete, remediation actions, approvals, scope changes, uploads, exports, login outcomes and administrative closure decisions.
- Back up PostgreSQL and uploaded source-file storage; test restore, not only backup creation.

---

## 13. Implementation sequence and acceptance gates

Work in small phases. Do not start the six-table migration before the current user-facing workflow and the database compatibility foundation have passing regression tests.

### Phase 0 — Repository baseline and safety

**Tasks**
- Confirm the exact current repository root and that backend/frontend are the files intended for implementation.
- Inspect current branch/status and create a clean backup or commit before making changes.
- Verify Java 21, Maven wrapper/global Maven availability, Node/npm, current Flyway version and active profile.
- Run the existing backend tests and frontend production build before changes.
- Record failures and current test counts. Do not describe historical handoff results as a fresh run.
- Identify exact files/controllers/services/repositories/migrations for Comments, Data, remediation and user display names.

**Exit criteria**
- Known-good baseline or documented pre-existing failures.
- Backup/restore point exists.
- Current source-to-API-to-database map for Comments and remediation is documented.

### Phase 1 — Comments navigation and pivot UX (highest immediate priority)

**Tasks**
- Replace flat IP/Application/AppTag listing with IP list → applications for selected IP → pivot for selected application.
- Display the application name above the pivot.
- Keep the exact pivot columns/order from Section 6.2.
- Replace `View / Add` with visible comment preview and Edit action.
- Make the remediation cell show its summary and open the agreed single-selection action picker.
- Add AppTag → individual finding selection before any per-finding comment/remediation is saved.
- Implement breadcrumbs/back navigation.
- Separate Comments navigation state from Data filters.
- Preserve server-side scoping and pagination at each level.

**Exit criteria**
- Admin and scoped User can navigate IP → application → AppTag → individual finding.
- User sees only permitted IPs/applications/findings.
- App name appears above the pivot, not as a table column.
- No generic View / Add link remains in the intended pivot UI.
- Risk-count click opens Data with exact additional filters; returning restores Comments context without stale Data filters.

### Phase 2 — Finding-level comment persistence and history

**Tasks**
- Inspect current group-level `finding_comment` semantics and preserve existing records.
- Implement finding-level comment association using stable finding identity.
- Add append-only revision history with actor display identity and UTC timestamp.
- Support edit and soft delete without losing prior revision text.
- Map actor IDs to display names in API DTOs; never rely on a frontend-supplied actor name.
- Keep legacy group comments distinct; do not backfill to findings unless a unique correct mapping exists.

**Exit criteria**
- Two findings within the same AppTag can have different comments.
- Editing one comment does not modify another finding's comment.
- Created/edited/deleted revisions remain inspectable with correct actor and time.
- Legacy comment data survives migration.

### Phase 3 — Remediation workflow correction

**Tasks**
- Restore the agreed single-selection action picker within the per-finding editor; do not show or accept an owner/name field.
- Keep actor identity server-derived and show the resolved actor name in history.
- Reuse existing `finding_remediation_action`, history and audit where possible.
- Do not add or modify a migration for remediation owner/name. Leave any existing legacy owner column unused.
- Preserve `FALSE_POSITIVE_APPROVED` Admin-only validation and `REMEDIATION_DATE` date validation.
- Ensure pivot group summaries never bulk-change every finding.

**Exit criteria**
- The picker presents only the four agreed actions (approval is Admin-only); only Remediation Date requires a date.
- Only the explicitly selected finding changes.
- Action history includes the authenticated actor, selected action/date and timestamp, with a readable actor display name.
- Data view displays the same saved state as Comments.

### Phase 4 — Data tab spreadsheet-style layout

**Tasks**
- Improve widths, sticky headers, horizontal scroll, alignment and wrapped long values.
- Verify column order and counts for each report type.
- Keep all mapped columns accessible.
- Preserve server-side pagination, filtering and sorting.
- Verify no client-side full dataset fetch is used for Data or dashboard aggregation.

**Exit criteria**
- Table is readable at a normal laptop viewport.
- Long values remain fully inspectable.
- Headers and rows remain aligned during both-axis scrolling.
- Sorting/filtering apply to the full server dataset, not only the loaded page.

### Phase 5 — PostgreSQL compatibility foundation

**Tasks**
- Inspect every Flyway migration and entity column definition.
- Correct H2/PostgreSQL type incompatibilities with forward migrations and/or verified dialect-specific DDL.
- Add an explicit PostgreSQL integration-test profile/configuration.
- Add PostgreSQL integration tests for migrations, repositories, query filters, comments, remediation and batch activation.
- Complete `application-prod.yml` environment-variable contract; fail startup if datasource configuration is missing.

**Exit criteria**
- Clean H2 migration and test suite pass.
- Clean PostgreSQL migration and integration suite pass on a real PostgreSQL instance.
- Production profile cannot fall back to H2.
- Existing H2 demo data remains readable after forward migrations.

### Phase 6 — Six physical report observation tables

**Tasks**
- Confirm final report names/canonical IDs, especially the existing GCP vs GCP VA naming discrepancy.
- Design six observation tables and shared common identity/batch references.
- Preserve separate source and enrichment values and exact CMDB version lineage.
- Add forward migrations and bounded, restartable backfill from `finding_observation`.
- Update ingestion, reconciliation, dashboards, Comments, Data, exports and history queries.
- Keep existing `finding` identity table if it can fulfil the stable identity registry role.

**Exit criteria**
- Each report imports into its dedicated observation table.
- Old and new data counts/identities reconcile per report.
- Comments/remediation/history links remain intact.
- Failed migrations/backfills are recoverable; no destructive drop before successful verification.

### Phase 7 — Weekly reconciliation and four-snapshot comparison

**Tasks**
- Validate baseline, NEW, CARRIED, RESOLVED and REOPENED semantics.
- Ensure partial/failed snapshots never resolve findings.
- Make reconciliation resumable with durable chunk progress and short transactions.
- Add same-report-type comparison runs with four ordered committed snapshots.
- Display finding presence and field-level changes over the selected weeks.

**Exit criteria**
- Synthetic weekly sequences produce expected classifications.
- Four selected snapshots compare correctly and do not mix report types/scopes.
- No large full-history identity set is loaded into JVM memory.

### Phase 8 — Performance and large-data verification

**Tasks**
- Establish local baseline using synthetic and representative dummy data.
- Test 10K, 100K, 300K–400K combined weekly scale; test larger scale only where machine resources allow.
- Measure ingestion rows/sec, stage timings, query latency, API p95/p99, browser transfer/render, heap/GC, DB/index size and disk growth.
- Run PostgreSQL explain plans and tune only evidence-backed queries/indexes.
- Test concurrent import/read activity and bounded worker/connection behaviour.
- Verify dashboard aggregation is server-side and Data pages stay bounded.

**Exit criteria**
- Correctness tests pass at scale.
- Performance figures are measured and documented with hardware/DB/data shape.
- No unsupported promise of capacity or SLA is made.

### Phase 9 — Release hardening and second-laptop/GitHub workflow

**Tasks**
- Finalize `.gitignore` for H2 files, PostgreSQL data, file uploads, `data/`, logs, secrets, `.env`, `node_modules`, build output and IDE artifacts.
- Commit only source, migrations, tests, documentation and safe synthetic fixtures.
- Add setup instructions for Java 21, Node/npm and PostgreSQL integration tests.
- Document environment variables and local startup commands without storing real secrets.
- Ensure a fresh clone on the second laptop can build and run from documented steps.
- Document how to move local H2/upload data separately if the user wants the same dataset on another laptop. GitHub synchronizes source code, not local database contents or uploaded files.
- Test backup and restore of database plus file storage.

**Exit criteria**
- Fresh clone builds and starts on the second laptop using documented setup.
- No secrets or real organizational report data are committed.
- Data migration/backup process is documented and restore-tested.

---

## 14. Required automated and manual tests

### Comments hierarchy and authorization

- Opening Comments starts at the IP list.
- Selecting an IP returns only its applications.
- Selecting an application shows its name above the pivot.
- Selecting an AppTag exposes only its findings.
- A user cannot enumerate an IP/application/finding outside their scope by changing URL or API IDs.
- Admin sees allowed cross-report data under the existing Admin policy.
- AppSec remains restricted until its policy is explicitly approved.

### Comment correctness and history

- Empty comment state is clear and Edit opens an empty editor.
- Existing comment text is visible in the pivot cell.
- Create/edit/delete creates append-only revision history.
- Username/display name comes from authenticated principal, not request JSON.
- Timestamp comes from server UTC clock and is displayed correctly in local timezone.
- Two findings sharing an AppTag retain independent comments.
- Legacy group-level comments are not silently copied to findings.

### Remediation

- Supported action values match the current agreed enum.
- False Positive Approved requires Admin.
- Remediation Date requires a date and other actions do not accept one.
- The four-action picker has no remediation owner/name field; approval is Admin-only and Remediation Date requires a date.
- Audit actor comes from the authenticated server principal and is displayed readably in history.
- Updating one finding does not alter the rest of its AppTag group.
- Historical action records remain queryable.

### Comments ↔ Data navigation

- Non-zero risk counts open the right report/IP/application/AppTag/risk rows.
- Zero-count cells are disabled.
- Data filter is applied to the full server-side dataset.
- Back/return restores Comments IP/application context.
- Data filters do not remain as stale Comments filters.
- URL refresh and browser Back/Forward preserve valid state.
- Pivot count equals the matching Data result count under the same scope and snapshot.

### Data tab

- Exact dataset column count and order are correct.
- Sticky header and horizontal scroll work.
- Long text wraps and remains readable.
- Sorting and filtering apply server-side.
- Pagination is deterministic and has no duplicates/omissions across pages.
- No all-records browser materialization is performed.

### Database and import lifecycle

- H2 and PostgreSQL Flyway migrations pass from an empty database.
- Existing H2 demo DB migrates with data preserved.
- PostgreSQL profile fails fast without required datasource config.
- Failed/partial import does not change active report head.
- Complete committed snapshots drive missing-finding classification.
- Baseline is not incorrectly marked NEW.
- UID and Record Id namespaces are isolated.
- Six report observation tables retain row/batch/finding lineage.

### Performance / operational tests

- 10K and 100K routine local test sizes.
- 300K–400K combined weekly workload representative test.
- Import memory remains bounded.
- API query and aggregation latency measured.
- Concurrent imports/reads do not exhaust the connection pool.
- Backup and restore covers both PostgreSQL and original file storage.

### Build verification

- Backend full test suite.
- Frontend TypeScript check and production build.
- PostgreSQL integration suite.
- Any opt-in scale tests are run explicitly and their results recorded separately.
- Manual UAT must be labelled separately from automated test success.

---

## 15. GitHub and second-laptop operating rules

- GitHub repository is the source-code synchronization point.
- Commit application source, tests, Flyway migrations, documentation, and synthetic data only.
- Do not commit H2 `.mv.db` / `.trace.db`, PostgreSQL `data` directory, uploaded report files, production exports, logs, secrets, `.env` values, tokens, session cookies, private keys, or user credentials.
- Use environment variables or ignored local configuration for passwords and database connection settings.
- When moving to another laptop, clone the repository and follow setup instructions. The database and upload files remain machine-local unless intentionally exported/backed up and transferred securely.
- Keep the master plan in the repository root so every checkout includes the project's decisions and next tasks.

---

## 16. Engineering working agreement for every implementation task

For each task, the developer/coding agent must:

1. Inspect the relevant frontend component, API contract, controller, service, repository, entity and migration.
2. State the root cause and the minimal safe change before editing.
3. Make one coherent change at a time; avoid unrelated refactors.
4. Add/update tests alongside the code.
5. Run targeted tests first, then the full affected test suite/build.
6. Inspect generated SQL and migration effects for both databases where relevant.
7. Check authorization paths, audit events, failure behaviour and data retention.
8. Update this plan's checkboxes, progress log and known limitations only with verified results.
9. Report changed files, migration version, test command/result, and any remaining risks.
10. Never claim a build, test, UAT, migration, backup, restore or performance test passed unless it was actually executed and its output inspected.

### Non-negotiable implementation rules

- No hardcoded report data, user names, scopes, or permission bypasses.
- No frontend-only authorization.
- No unsafe dynamic SQL.
- No destructive migration without backup, row-count/equivalence verification, and rollback/recovery plan.
- No bulk remediation/comment update from a pivot summary unless the user explicitly approves a bulk operation.
- No full report materialization in JVM or browser for summary/count operations.
- No third-party hosted calls or external data egress.
- Preserve source values and exact mapping rules.

---

## 17. Initial task queue — historical checkpoint

The queue below records the original Phase 0/1 handoff and is superseded by the dated implementation checkpoints and `IMPLEMENTATION-PROGRESS.md`.

- [ ] Confirm the exact project workspace and save a clean backup/commit.
- [ ] Re-run backend tests and frontend build; capture actual current baseline.
- [ ] Inspect current Comments component and API flow (`ReportSectionPage.tsx`, `FindingWorkspaceController`, `FindingWorkspaceService`, `FindingWorkflowService`, `FindingComment`, repositories and DTOs).
- [ ] Inspect current remediation form/action/history (`FindingWorkflowService`, `FindingRemediationAction`, `FindingWorkspaceService`, V13 migration and Data table).
- [ ] Write a minimal file-by-file implementation plan for Phase 1–3.
- [ ] Implement Comments IP → application → pivot navigation and state isolation.
- [ ] Implement finding-specific comment display/edit/history and actor display name.
- [x] Restore the agreed single-selection remediation action picker; remove unapproved owner/name behavior from application code (automated backend verification pending).
- [ ] Run targeted backend/frontend tests and regression tests.
- [ ] Improve the Data spreadsheet-style layout.
- [ ] Begin PostgreSQL compatibility profile and migration verification.

**Original checkpoint:** Phase 0 — baseline confirmation.
**Current implementation focus:** H2/PostgreSQL entity-to-schema compatibility review; acceptance remains open.

---

## 18. Progress and handoff log

| Date | Phase | Change / result | Verification | Status |
|---|---|---|---|---|
| 2026-11-29 | Planning | Consolidated decisions and implementation sequence into this master plan. | Document created; no source code changed by this planning action. | Plan ready |

### Session handoff template

Copy and complete this block at the end of each implementation session:

```text
Date:
Current phase:
Task attempted:
Files changed:
Flyway migration added (if any):
Business behaviour changed:
Tests run:
Test/build result:
Manual UAT performed (yes/no; details):
Known defects / risks:
Next exact task:
```

## Implementation status checkpoint — 2026-11-30

This status supplements the project requirements above. “Implemented” means source/configuration/test work exists; it does not imply that unexecuted automated, database, performance, or manual acceptance passed.

| Phase | Implementation status | Acceptance status |
| --- | --- | --- |
| 5 — PostgreSQL compatibility | Configuration and paired forward migrations are present; H2 now targets V23 by default to match current entities. | Open: Spring startup/entity validation and real PostgreSQL migration/integration tests are unverified. |
| 6 — physical observation tables | Schema-only V17, section routing, bounded restartable backfill, progress and parity verification are implemented. V23 records exact enrichment-run lineage. Explicit `legacy`/`dual`/`section` read modes and mirrored-write rollback are implemented. | Open: no migration/backfill/cutover or parity rehearsal; preserve the valuable H2 and legacy table. |
| 7 — reconciliation/comparison | Durable chunk cursors/retry, lifecycle classifications, scoped four-snapshot SQL paging and field history are implemented. | Open: backend and DB tests, failure recovery, scope UAT and weekly sequence acceptance remain unexecuted. |
| 8 — performance | Streaming import, bounded lookup/index chunks, bulk distinct-key matching, server aggregates, configurable import admission and DB/server pools, and measurement scripts are implemented. | Open: no 10K–400K benchmark, PostgreSQL explain run, resource measurement or concurrency test. |
| 9 — release hardening | Setup/environment/ignore documentation, guarded paired H2/PostgreSQL backup/restore scripts, and a release checker/checklist are present. | Open: fresh clone, second laptop, GitHub review and real restore drill are unverified. |

Latest recorded checks (2026-11-30): frontend typecheck passed; 7 frontend Node tests passed; static V17–V23 migration checks and PowerShell generator smoke check passed; `git diff --check` exited 0 with line-ending warnings. Maven/backend tests, application startup, database migrations and browser UAT were not run. The developer's valuable H2 database was not migrated or used for application startup. See `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md` for evidence and exact next actions.

Implementation review addendum (2026-11-30): Found and fixed the synthetic report fixture generator's overwrite behavior. It now uses exclusive create semantics. A temporary smoke check generated three report rows, confirmed a second write is refused without changing the file hash, and verified three rows in each generated internal CMDB inventory. Source review also found PostgreSQL inheriting the H2 V16 Flyway target; PostgreSQL now requires an explicit target while H2 retains its safety default. Static profile guard checks passed. No database was opened. Phase 5–9 acceptance remains open as detailed in `IMPLEMENTATION-PROGRESS.md`.

H2/PostgreSQL compatibility review addendum (2026-11-30): Inspected all 26 persistence entities, all 28 repository source files, and H2/PostgreSQL Flyway versions V1–V23. Static migration verification passed with only expected CLOB/TEXT and V16 ALTER syntax differences. Plain-H2 schema metadata tests and an equivalent gated PostgreSQL check were added, along with large-text/UUID/timestamp integration assertions and stronger migration-safety checks. The H2 test URL no longer uses PostgreSQL compatibility mode. Maven is unavailable, so backend tests and runtime compatibility remain unverified; no database was started or migrated, and the valuable developer H2 remains untouched. The detailed consolidated Phases 5–9 validation order is in `IMPLEMENTATION-PROGRESS.md`.

---

## 19. Completion definition

The application is ready for production acceptance only when:

- All approved report mapping and identity contracts are correct.
- Comments navigation and finding-specific comment/remediation workflows behave exactly as specified.
- Comment revisions, remediation changes and audit actor/time are recoverable.
- Data tab is readable and scalable with server-side retrieval.
- All six report types have independent observation storage and correct shared identity/history links.
- H2 development and real PostgreSQL integration/production profiles work.
- Weekly reconciliation and four-snapshot comparison are correct and scope-safe.
- Import publication is atomic and restart/retry-safe.
- Production-scale load, backup, restore, and operational monitoring have been validated.
- A fresh GitHub clone works on the second laptop using the documented setup.
- Automated tests pass and manual UAT has been completed and documented separately.

A successful compile alone is not production readiness.

## Mandatory observability acceptance — 2026-11-30

Structured local lifecycle logging and monotonic execution timing are required across upload/detection/parsing, enrichment/CMDB lookup, observation persistence, reconciliation/comparison, and privileged/security outcomes. Use existing SLF4J/Logback/Micrometer, validated trace and correlation context, UTC event timestamps, bounded summaries, and configured rotation. Do not log uploaded content, findings, comments, remediation text, credentials, tokens, SQL bind values, or other sensitive values. Durable import/reconciliation/checkpoint state remains authoritative; do not add duplicate execution-log tables. Detailed operating guidance is in `OBSERVABILITY-OPERATIONS.md`.

The test database policy has been revised by the developer: the prior local H2 database is disposable and may be recreated. Validation must use a genuinely empty plain H2 database and a separate disposable PostgreSQL database. This authorization does not identify a different file target if the documented H2 artifact is absent; preserve uploads and unrelated files. V17–V23, six-table routing, synthetic backfill/parity, and rollback still require explicit validation and do not imply automatic cutover. Keep legacy observation code/table until all acceptance gates pass.

Source additions are not acceptance evidence. Record automated tests, actual clean-database migration runs, real upload/routing behavior, performance measurements and manual checks separately. The latest implementation increment and unavailable tooling are recorded in `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md`.

### Validation checkpoint — 2026-11-30

Migration-only execution on a new temporary, empty plain-H2 file database applied V1–V23 and passed Flyway validation at current version 23; the temporary artifacts were removed. This is not Spring Boot/Hibernate startup or observation-routing acceptance. JDK 21 compiled the changed main Java sources and focused tests, but Maven/JUnit could not run. A wider test-source compile exposed two errors in the pre-existing dirty `ReportToCmdbEnrichmentIntegrationTest`; see the progress log. The existing repository-root `data/vaptdb.mv.db` and `data/storage/uploads` were left untouched.

### Hibernate startup mapping correction — 2026-11-30

The reported `missing table [cmdb_lookup_index_progress]` comes from a schema-version mismatch: `CmdbLookupIndexProgress` is a current JPA entity, the table is created by V22, and the prior H2 Flyway target stopped at V16. H2 now defaults to target V23; `VAPT_FLYWAY_TARGET` remains an explicit override and PostgreSQL still requires it. This only advances schema migrations: V17 remains schema-only and observation reads remain `legacy` by default, so no data backfill or cutover runs automatically. Migration V17–V23 succeeded against a temporary copy of the existing V16 H2 database (7 migrations applied; current V23). The original database and uploads were untouched. Spring/Hibernate startup remains unverified because Maven is unavailable.

## Phase 2 implementation checkpoint — 2026-12-06

Phase 2 is in progress and is **not ready for approval**. Work completed so far: the approved V1 baseline is the only remaining SQL migration in the common directory; legacy H2/PostgreSQL migration files were removed; H2/PostgreSQL Flyway locations and clean-disabled settings were aligned; a lowercase canonical `ReportType` enum was introduced; the backend/test/docs identifier replacements have begun; a shared workbook utility was added and wired to report/CMDB content detection; report extraction now checks required columns, scans 100 rows, preserves literal NA and drops whitespace-only values to null; AppTags matching is case-insensitive; and spec 4.3 hostname matching uses first labels only.

Not complete: the JPA entities, repositories, services and controllers still have dependencies on `report_section`, shared `finding`, raw `report_import_record`/observation tables, generic CMDB version/record tables, and obsolete lookup/backfill tables. The new baseline and current entity model therefore do not yet validate or provide a runnable application. New API routes, hash-lock lifecycle, complete shared WorkbookReader and CMDB shared-table persistence remain outstanding. No Phase 2 tests or application startup were run. `mvn` and Maven wrapper scripts are not available in this checkout.

The next implementation work is to finish the per-report persistence refactor and preserve comments/revisions, remediation, RCA review, audit, lineage, diagnostics, history, exports, dashboards and authorization before requesting Phase 2 approval.

### Phase 2 continuation — implementation gate remains open (2026-12-06)

Maven/JDK execution is now available. The backend compiles with tests skipped, and the approved V1 SQL executes on disposable in-memory H2. These checks do not establish entity/schema or runtime compatibility. The legacy shared persistence path remains active across reports, imports, CMDB, comments, reconciliation, and exports. Canonical route templates have started moving to `/api/reports/{reportType}/...`, but caller compatibility and route tests have not been validated. Continue Phase 2 through the complete backend migration and disposable H2/PostgreSQL acceptance gates; Phase 3 remains prohibited until approval.

Report-scoped backend controller templates now use `/api/reports/{reportType}/...`, including enrichment history, while run-status/result endpoints retain their admin scope. Test-source compilation passes after these route updates. Frontend URL migration remains outside Phase 2 and is not yet compatible with the backend templates.

The CMDB persistence slice is now being converted to V1: batch metadata uses `cmdb_import_batch`; rows use the three typed inventory tables; removed legacy CMDB entities include generic dataset/record, field-profile and persisted lookup-index/progress models. Lookup projections are bounded in-process; activation/snapshot operations lock per-dataset batch rows; `hash_lock` is enforced and released on failure. Compile and focused cache-test evidence is recorded in `IMPLEMENTATION-PROGRESS.md`. The rest of the report/import/workflow persistence conversion and H2 startup validation remain open.

Clean test-source compilation now passes; the focused canonical report registry test passes. An isolated Spring/H2 context applies V1 but fails Hibernate validation at the legacy `cmdb_dataset` mapping. A static comparison found 22 legacy entity tables absent from the approved baseline. Keep the schema unchanged and finish migrating entities, repositories, services, and native queries before retrying full runtime validation. Do not begin Phase 3.

Latest Phase 2 checkpoint (2026-12-06): CMDB storage has since moved off the legacy tables to `cmdb_import_batch` and the three typed inventory tables; old CMDB dataset, profile and index persistence models were removed. `mvn clean compile` passes. The Spring context test was rerun on test-profile in-memory H2: Hibernate now fails at the next remaining legacy table, `enrichment_run`, after a CMDB `TEXT`/`VARCHAR` mapping adjustment (no V1 edit). This checkpoint supersedes the earlier `cmdb_dataset` failure and the claims that no tests were run; Phase 2 remains incomplete. Golden capture was not run because it writes expected files, and PostgreSQL validation remains unavailable. Continue central report/import/workflow persistence conversion before any approval request.

2026-12-07 import persistence checkpoint: the report batch and stage repositories now use `import_<r>_batch` and `import_<r>_batch_stage` through a canonical ReportType whitelist. Focused H2 tests pass for per-report scoping, stage timeline, SHA-256 hash-lock uniqueness and lock release on FAILED. However, `report_import_record` remains in the async reconciliation workflow and finding/enrichment JPA relationships still target obsolete tables; this increment is not a complete import conversion and no full context validation is possible yet. No V1 change was made. Golden capture remains unexecuted.

The batch adapter now refreshes `heartbeat_at`, persists `rows_done`, and releases hash locks on FAILED or CANCELLED; the latter terminal status was previously approved. API compatibility is resolved without V1 changes: `sourceFileId` is an alias of `batchId` (no frontend consumer requires a distinct ID), while detected media type is stored in unused batch `diagnostics` and derived from actual bytes. The fresh context test after these changes still fails in Hibernate mapping at `EnrichmentRun.importBatch`, which points to the now non-entity batch class. Focused H2 tests cover concurrent hash-lock winner, different filenames, failure/cancellation release, retry, and byte-based media detection.

Enrichment run summaries and per-row lineage now persist in batch diagnostics and `<r>_enrichment_lineage`. Focused disposable H2 tests validate run/result API data. Reconciliation events were also moved from the shared event entity to `<r>_reconciliation`. The latest fresh ApplicationContext test now fails at the remaining old `FindingObservation.importBatch` relationship. Finding/current-state repositories and four-snapshot presence/change storage remain the primary Phase 2 work; no V1 change was made.

### Phase 2 persistence migration checkpoint (2026-12-07)

- Per-report batch/stage, hash lock, diagnostics, enrichment lineage and reconciliation event JDBC paths are in progress. API compatibility is preserved with `sourceFileId=batchId` and byte-detected MIME in existing batch diagnostics.
- Phase 2 remains incomplete: `FindingObservation` and `Finding` still depend on old persistence, raw rows still persist, and per-report presence/change plus comments, revisions, remediation and RCA are not converted. Fresh H2 context validation currently fails at the obsolete `FindingObservation.importBatch` JPA association. See `backend/CHANGES.md` for current test evidence and the unresolved H2 reconciliation constraint test.

### Reconciliation event validation (2026-12-07)

- The V1 reconciliation event allow-list matches the prior application migration vocabulary exactly. `FindingEventType` now enforces all 13 persisted values, and a disposable-H2 repository test writes/reads each value. The earlier `CHK_INTERNAL_VA_EVENT_TYPE` error came from test datasource replacement/closure, with a missing finding FK fixture exposed afterward. The configured datasource and fixture are corrected; V1 was not changed.
- No completion claim: shared Finding/FindingObservation, raw report-row persistence, four-snapshot storage, workflow repositories and full app startup still need conversion and validation.

### Finding persistence conversion requirements checkpoint (2026-12-07)

- Before removing old JPA mappings, replace all active joins to `finding`, `finding_observation`, and `report_import_record` across reconciliation, workspace, comments, remediation, RCA, dashboard, export and four-snapshot comparison. The upload staging-to-reconciliation handoff must stop writing raw source rows and preserve duplicate UID outcomes in a nonpersistent processing path.
- Route identity by ReportType: UID for the five VA/PT types, `record_id` for AppSec. All six same-UID isolation and four-snapshot historical-presence tests remain required. Current application startup is not V1-compatible until this entire dependency slice is migrated.

### Finding persistence vertical slice implemented (2026-12-07)

- Supersedes the earlier startup/raw-write status above: V1 now validates under fresh H2 Spring startup. Report ingestion writes current state to the six `<r>_finding` tables; `uid` and AppSec `record_id` are routed by ReportType. Per-batch presence, field changes, reconciliation events and persisted run checkpoints are written with each batch. Transient stage rows are deleted after commit, and duplicate identities retain `DUPLICATE_UID` without updating a finding or retaining source payloads.
- Comment/revision, remediation, RCA, event and reconciliation checkpoint persistence now use per-report tables. These changes use the approved V1 without modification.
- Passing checks: clean test compilation; VaptApplicationTests 8/8; finding/stage/lineage/event tests 7/7; report upload/enrichment/reconciliation integration 1/1; focused import upload cases 4/4. Golden capture was not run.
- Remaining backend work is still substantial: workspace/dashboard/history/export and four-snapshot comparison readers in `SectionObservationRepository` and related native queries still refer to legacy observation/shared tables. Convert and verify those features before Phase 2 approval; this checkpoint does not authorize Phase 3.
