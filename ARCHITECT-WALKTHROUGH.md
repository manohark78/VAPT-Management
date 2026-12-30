# VAPT Management | Architect walkthrough

## Opening for the meeting

“Each week InfoSec receives six different kinds of reports. Previously someone had to match findings to people, chase dates and rebuild the management deck. Our application keeps the finding, owner, remediation update and evidence of what changed together. An administrator uploads a report. The system matches it to the inventory, compares it with previous findings and publishes a consistent view. Owners and their CM5 and CM6 see their scope. Executives see the overall picture. We can trace a dashboard number back to the report that produced it.”

**Best demo** — open Internal VA as an administrator, select two report dates, follow one changed finding to its history, then show the same section as a scoped user. Finish with the executive snapshot. Use a disposable database for uploads and rollback.

## 1. Architecture in one diagram

```mermaid
flowchart LR
    A[Admin] --> UI[React / TypeScript]
    U[Owner or CM5 or CM6] --> UI
    E[Executive] --> UI
    UI -->|HTTPS in prod| API[Spring MVC + Security]
    API -->|Save original| FS[Protected file storage]
    API -->|Create batch| DB[(PostgreSQL)]
    API -->|Scoped reads and updates| DB
    W[Scheduled import worker] -->|Claim batch| DB
    W -->|Read source| FS
    W --> S[Stage and validate]
    S --> M[Match pinned CMDB versions]
    M --> R[Reconcile private candidate]
    R --> P[Publish transaction]
    P --> DB
    X[Excel worker] --> DB
    X --> FS
    UI -->|Poll status by batch ID| API
```

The worker boxes run inside the same Spring Boot application. PostgreSQL holds the durable queue and application state. Spring serves the built React app. On the proposed 16-vCPU, 32-GB host, PostgreSQL, Java and file I/O compete for the same resources. Treat this as a single-instance deployment until failover and multi-instance behaviour are tested.

| Design decision | Why we chose it | Cost or boundary |
|---|---|---|
| Modular monolith | One deployment and local transactions for tightly related findings, history and users | A busy worker can compete with interactive requests. |
| Independent tables per report section | Each source owns its identities, history and publication timeline | Schema changes and indexes repeat across six sections. Executive views combine results. |
| Shared CMDB and user directory | Ownership and hierarchy rules stay consistent | Matching depends on the selected inventory version and quality of its keys. |
| JDBC for bulk data, JPA for workflow state | Bulk SQL handles large sets while entities manage account and workflow changes | Both paths must use the same transaction and scope rules. |
| Private candidate and previous snapshot | Readers retain the published view while a new report is prepared. The latest eligible publication can be rolled back. | Extra disk, write-ahead log (WAL) traffic and time during publication. |

See [architecture details](ARCHITECTURE.md), [the index register](vapt-management-web-service/docs/postgresql-indexes.md) and [all physical indexes](vapt-management-web-service/docs/postgresql-indexes.csv).

## 2. Trace one upload in the IDE

Use the following files in order. The snippets below are shortened for presentation.

| Step | Open this code | Explain it this way |
|---|---|---|
| 1. Accept | [ImportController.uploadImport](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/controller/ImportController.java) | The admin sends a file, section, date and explicit complete flag. The server validates the request, saves the original and creates a batch. HTTP 202 means accepted for processing. |
| 2. Claim | [ImportJobWorker.dispatchNext](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ImportJobWorker.java) and [claimNextReceivedBatch](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/repository/ImportBatchRepository.java) | A scheduled worker claims a queued batch. The browser polls by ID. Closing the tab does not abandon a queued upload. |
| 3. Stage | [ReportIngestionService.process](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ReportIngestionService.java) and [ReportRecordPersistenceService](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ReportRecordPersistenceService.java) | Parse the file, validate required columns, keep row numbers and persist batches of 2,000 rows. Stage-only files wait for the same section and report date to be completed. |
| 4. Check impact | [ReportFindingRepository.impact](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReportFindingRepository.java) | Estimate possible closures and check identity conflicts before publishing. A hold or rejection leaves current findings unchanged. |
| 5. Enrich | [ReportToCmdbEnrichmentService.enrichNewImport](vapt-management-web-service/src/main/java/com/company/vapt/enrichment/service/ReportToCmdbEnrichmentService.java) | Resolve assets, application, owner email and hierarchy against CMDB versions pinned to this run. Record the supporting matches. |
| 6. Compare | [FindingReconciliationService.processUntilComplete](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationService.java) and [FindingReconciliationWorker.process](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationWorker.java) | Process source identities and then previous open findings absent from a complete report. Save checkpoints per chunk. |
| 7. Publish | [ImportBatchService.commitAndActivate](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ImportBatchService.java) and [ReportPublication.publish](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReportPublication.java) | Verify the expected predecessor, preserve rollback data, apply changes, write history, link enrichment, provision eligible accounts, activate the batch and refresh dashboard models in one transaction. |
| 8. Read and act | [FindingScope](vapt-management-web-service/src/main/java/com/company/vapt/user/service/FindingScope.java), [FindingWorkspaceService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingWorkspaceService.java) and [FindingWorkflowService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingWorkflowService.java) | The backend applies role and row scope. The owner submits a comment and an action together. Reopened findings require RCA and CM5 review. |

### Code to show on screen

**A. Claim the next job.** The database records the work. A worker can skip rows already locked by another transaction. The import worker also uses a database advisory lock. Enrichment thread count does not equal the number of concurrent imports.

```sql
SELECT id FROM import_internal_va_batch
WHERE status = 'RECEIVED'
ORDER BY created_at, id
LIMIT 1 FOR UPDATE SKIP LOCKED;
```

**B. Separate finding identity from ownership.** [ReportType.getIdentityColumn](vapt-management-web-service/src/main/java/com/company/vapt/report/domain/ReportType.java) chooses the stable key within a section. Repeated IPs, applications or owner changes do not by themselves identify a finding.

```java
return reconciliationType == ReconciliationType.FINDING_ID_BASED ? "record_id" : "uid";
```

| Report | Identity | Primary enrichment source |
|---|---|---|
| Internal VA | UID | If Targets starts with AUTO, CPC or LMUM, classify the asset as EUC. Otherwise use Server, Network and GCP inventories. Ownership still uses CMDB. |
| GCP VA | UID | GCP inventory |
| Wiz VA | UID | GCP inventory |
| Verizon Network PT | UID | Network inventory |
| Verizon GCP PT | UID | GCP inventory |
| AppSec PT | Record Id | The report's Primary Owner is resolved through Owner Email Mapping. |

For inventory-based reports the owner starts with OwnedBy. The directory resolves the owner, CM5 and CM6. Explicit IP or application grants can also grant access. Plan Application Owner 1 and 2 are metadata. Application roles and mapping are separate. [UserScopeService](vapt-management-web-service/src/main/java/com/company/vapt/user/service/UserScopeService.java) provisions eligible new users as pending. Normal sign-in requires activation. [SecurityConfig](vapt-management-web-service/src/main/java/com/company/vapt/security/SecurityConfig.java) and controller checks protect routes.

**C. Explain why progress reaches the end of the file before publication.** This is equivalent pseudocode for the worker.

```text
for each incoming identity:
    missing or ambiguous key  -> record an identity issue
    first report              -> BASELINE
    never seen in section     -> NEW
    previously CLOSED         -> REOPENED
    previously open           -> CARRIED or RETURNED_UNRESOLVED

if a prior report exists and this report is complete:
    find previously open identities absent from staging
    change each to CLOSED and record history

publish the completed candidate
```

### When CMDB changes between scans

[Activation](vapt-management-web-service/src/main/java/com/company/vapt/cmdb/service/CmdbVersionTransactionService.java) queues a durable refresh. [The worker](vapt-management-web-service/src/main/java/com/company/vapt/cmdb/service/CmdbRefreshWorker.java) pins the active inventory versions, checks affected reports in sequence and [resolves each distinct target or AppSec primary owner](vapt-management-web-service/src/main/java/com/company/vapt/cmdb/service/MappingDeltaStore.java). It stages only changed open findings. A transaction checks report versions and old mapping values, switches all affected scopes, updates dashboard totals and expires scoped Excel files. A shared section lock allows owners to edit during preparation. Publication takes exclusive locks in section order. The same controls protect rollback. The original scan, its lifecycle classifications and remediation records remain intact.

## 3. The closure rule in plain language

Last week A, B and C were open. This week's complete report contains B, C and D. Reading the file accounts for B, C and D. A has no row to read. The second part of reconciliation checks last week's open list and **closes A**. The result is three open, one new, two carried and one closed. If A returns next week it reopens and enters the RCA workflow.

| Situation | Behaviour |
|---|---|
| First complete report | Establish the baseline. Skip the missing-finding pass. |
| Partial report | Keep rows staged. No changes to published findings. |
| Complete follow-up | After any required review, close previously open identities absent from the combined report for that section. |
| Duplicate identity | Record a matching issue. The missing query also checks staged keys to avoid closing a key merely because its incoming match was ambiguous. |
| Upload stops or publication fails | Keep the previous publication visible. Use the recorded stage and checkpoint to determine recovery. |

**One closure, one lifecycle state.** [Finding.close](vapt-management-web-service/src/main/java/com/company/vapt/finding/entity/Finding.java) writes `CLOSED`. The worker records `MISSING_FROM_COMPLETE_SNAPSHOT`, `CLOSED` and `RESOLVED` audit events for the same occurrence. The progress bar calls this step checking for closed findings. These are not three separate findings or three closed counts. [ReconciliationTrendRepository](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReconciliationTrendRepository.java) counts batch presence classifications. The [older four-snapshot comparison](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/FourSnapshotComparisonRepository.java) also reads the historical RESOLVED event. Preserve that dependency if terminology is changed.

The review gate estimates impact during staging. It can pause an import before reconciliation. Default volume checks include at least 50 proposed closures, a drop of at least 30%, or any closure when fewer than 100 findings were previously open. Identity checks also apply. Once a complete report is accepted, absence means Closed. No additional manual remediation decision is required for each absent finding.

## 4. How the application reduces latency

Separate **request time**, **time until publication**, and **time until the screen is useful**. A fast 202 response measures only acceptance. A worker improves responsiveness even when total processing time stays the same.

| Technique | Where to show it | What it saves or costs |
|---|---|---|
| Durable background queue | [ImportJobWorker](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ImportJobWorker.java) | Removes parsing and reconciliation from the upload request. A scheduled poll can add queue delay. |
| Bounded parsing and PostgreSQL COPY | [PostgresBulkCopy](vapt-management-web-service/src/main/java/com/company/vapt/common/database/PostgresBulkCopy.java) and [BulkEnrichmentWriter](vapt-management-web-service/src/main/java/com/company/vapt/enrichment/persistence/BulkEnrichmentWriter.java) | Transfers sets of staged and enriched rows instead of a round trip per row. |
| Reuse CMDB lookups | [UniversalCmdbCache](vapt-management-web-service/src/main/java/com/company/vapt/enrichment/cache/UniversalCmdbCache.java) | Repeated targets share lookups within a run. Pinned versions keep the result reproducible. |
| Bounded parallel matching | [ParallelEnrichmentEngine](vapt-management-web-service/src/main/java/com/company/vapt/enrichment/engine/ParallelEnrichmentEngine.java) and [DatabaseCapabilities](vapt-management-web-service/src/main/java/com/company/vapt/common/database/DatabaseCapabilities.java) | Defaults to four workers and 2,000-row chunks. Automatic page size is 8,000, clamped to 5,000–10,000. More workers cannot fix storage contention. |
| First-report shortcut | [FindingReconciliationWorker](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationWorker.java) | Skips prior-identity, prior-action and missing-finding work for the baseline. Still writes findings and history. |
| Checkpointed chunks | [FindingReconciliationService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationService.java) | Saves source row and missing ID progress, bounding transactions and restart work. Defaults are 250 rows in prod and 1,000 in dev. |
| Indexed absence check | [findOpenMissingFromBatch](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReportFindingRepository.java) | Restricts candidate IDs before reading wide rows. Checks staging by batch and identity, continuing after the last ID. |
| Set-based publishing | [ReportPublication](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReportPublication.java) | Uses insert-select, update-from and narrow enrichment links. Follow-ups apply seen, closed and new findings. Preparation and rollback still copy non-withdrawn rows. |
| Precomputed dashboard counts | [FindingReadRepository](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/FindingReadRepository.java) and [ExecutiveSnapshotService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/ExecutiveSnapshotService.java) | Groups repeated dimensions in PostgreSQL. Sum the counts in each group to preserve finding totals. Scope filters still apply. |
| Optional dashboard cache | [UniversalDashboardCache](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/UniversalDashboardCache.java) | Reuses scoped results for up to 60 seconds when enabled. **Disabled in prod**. Published database read models are separate. |
| Connection reuse | [External PostgreSQL settings](vapt-management-web-service/src/main/resources/application-postgresql.yml) | HikariCP defaults to 20 maximum and 5 minimum idle connections for external PostgreSQL. Workers and web requests share the budget. |
| Separate export scheduling and streaming | [ExportJobService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/ExportJobService.java) and [ReportExportService](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/ReportExportService.java) | Other sections can export while one is busy. Repeatable-read and a 100-row SXSSF window bound workbook heap use. Temporary files consume disk. |
| Lazy rendering and request cancellation | [ReportDashboard](vapt-management-web-app/src/features/reports/ReportDashboard.tsx), [ReportSectionPage](vapt-management-web-app/src/features/reports/ReportSectionPage.tsx) and [progress polling](vapt-management-web-app/src/features/reports/useImportProgress.ts) | Fetch only requested pages and comparisons, cancel stale requests and space polling at 2 seconds visible or 15 seconds hidden. |

### Which indexes should I highlight?

The [grouped list](vapt-management-web-service/docs/postgresql-indexes.md) covers 145 name patterns. The [CSV](vapt-management-web-service/docs/postgresql-indexes.csv) lists 520 physical indexes including primary keys, uniqueness constraints, candidate tables, rollback tables and framework indexes. Each line has one purpose. The following examples use Internal VA.

| Index | One-line explanation |
|---|---|
| `uq_internal_va_finding_uid` | Keeps two findings in the same source from sharing a UID. |
| `internal_va_stage_batch_id_source_uid_idx` | Checks whether a prior UID is present in this upload. |
| `idx_cmdb_lookup_hash` | Finds matching field values within one CMDB version. |
| `internal_va_open_paging` | Supports ordered pages limited to open findings. |
| `internal_va_finding_totals_array_array1_idx` | GIN index for overlap with the user's IP, application and ownership keys on grouped totals. |
| `idx_internal_va_comment_latest_active` | Retrieves the latest non-deleted comment, breaking timestamp ties with ID. |
| `idx_internal_va_presence_batch` | Groups lifecycle classifications for report comparison. |
| `import_internal_va_batch_date_hash_lock_key` | Protects against duplicate locked file content for a report date. |

**Trade-off to raise:** extra indexes increase disk, WAL and work per write. The non-unique comment revision index and the unique revision index have the same keys. The two batch-event indexes share a prefix. Review actual usage and query plans before changing anything. A matching definition alone does not establish that PostgreSQL uses it. Preserve constraint enforcement.

V26 removes five overlapping indexes per section. The unique identity B-tree also handles equality searches. Secondary identity indexes omit nulls. Extended B-trees cover finding state and risk, event batch and type, and changed fields by finding and batch. Presence uses its primary key and reads classification from the row. Recheck dashboard query plans after rollout, especially classification lookups.

## 5. Evidence, limits and questions to expect

These are **previous local measurements** from [HANDOFF.md](HANDOFF.md), not a fresh load test or a production guarantee.

| Evidence | Interpretation |
|---|---|
| 150,123-row service test with 200 IPs, 5,000 tags and 20 owners | Executive overview 410 ms, dashboard summary 47 ms, comments queries 57 ms and first Data page 54 ms. Excludes browser rendering, network and concurrent users. |
| Separate 150,123-row import run | First publication 211.459 s, follow-up 127.781 s and Excel generation 10.186 s. The first run overlapped other activity. Timings varied widely. |
| Post-publication HTTP test with 100 signed-in users | 500 attempts, zero failures in that window. Data p95 0.922 s and dashboard summary p95 2.340 s. A p95 is the time within which 95% of measured requests finished. Earlier runs had failures. |

**Can we promise sub-second responses?** No. Measure browser, API, connection wait and database time together at 25, 50 and 100 users, with and without uploads. Keep data, hardware, workload and WAL settings fixed.

**What happens if the worker stops?** The durable batch remains in PostgreSQL. A stale job can rebuild early stages from the retained original. Reconciliation has checkpoints. Publication verifies its predecessor so stale work cannot silently replace a different active report.

**What would you tune next?** Trace a batch by ID. Separate queue time, file parsing, COPY, enrichment, source matching, missing checks, backup, finding writes, history, lineage links, cleanup, owner provisioning and dashboard refresh. Compare database plans and disk/WAL activity on the slow phase. Re-run the same workload before increasing thread counts.

**How do we verify correctness?** [AllSectionLoginTest](vapt-management-web-service/src/test/java/com/company/vapt/user/AllSectionLoginTest.java) exercises admin upload, publication, owner activation and scoped sign-in. [ImportControllerIntegrationTest](vapt-management-web-service/src/test/java/com/company/vapt/ingestion/ImportControllerIntegrationTest.java) covers import scenarios. [ExecutiveSnapshotIntegrationTest](vapt-management-web-service/src/test/java/com/company/vapt/finding/ExecutiveSnapshotIntegrationTest.java) covers grouped reads and scope. See the [performance guide](vapt-management-web-service/docs/performance-validation.md) for workload validation.
