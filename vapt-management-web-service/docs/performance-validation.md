# Performance optimization validation guide

Implementation is in place, but performance targets and migration behavior have not been measured in this working pass. Run the checks below against disposable data and an isolated database before UAT.

## Upload and publication design

Uploads retain the source file, stream validated rows into a report-specific PostgreSQL staging table, and checkpoint within bounded transactions. Staging and enrichment use the PostgreSQL driver's COPY protocol on the current transaction. A COPY error rolls back its batch. Enrichment reuses a bounded executor, loads only the CMDB datasets used by the report type, and decodes each selected CMDB record once per chunk. The indexes and raw records for those pinned versions still live in memory for one import run. Include realistic CMDB size and target diversity in heap and throughput validation.

Publication keeps a private candidate and a rollback copy. V15 removes copied dashboard indexes from private tables and retains their unique indexes. V16 writes the finding association per staged source row to a narrow table. Historical reads can still use the original enrichment lineage relation name, which is now a view over the evidence and links. The active pointer, published findings, history, and lineage associations commit together. Finish active imports and stop old app instances before applying V15–V16 and starting the new build.

## Server sizing and checkpoint checks

On a 16-vCPU application server with 32 GB RAM, start with one import worker and four enrichment threads. Keep the existing external Hikari maximum of 20 per instance while checking database capacity and API latency under 25–100 concurrent users. Benchmark six to eight enrichment threads only if enrichment CPU time dominates and there is spare application CPU. The page limit is 10,000 source rows. At eight workers, set `VAPT_ENRICHMENT_CHUNK_SIZE=1250` to allow eight chunks per full page. Set `VAPT_ENRICHMENT_THREADS` to select the worker count. Higher thread counts do not parallelize PostgreSQL publication.

Check the managed database's WAL and checkpoint settings and storage latency separately from the application server. On PostgreSQL 17 or newer, take before/after samples under the same load. The isolated benchmark uses PostgreSQL 18 and reports these settings and per-upload deltas.

```sql
SELECT name, setting, unit
FROM pg_settings
WHERE name IN ('max_wal_size', 'checkpoint_timeout', 'checkpoint_completion_target',
               'fsync', 'synchronous_commit', 'full_page_writes');
SELECT pg_current_wal_insert_lsn(), num_requested, num_timed, write_time, sync_time
FROM pg_stat_checkpointer;
```

For local testing, use `VAPT_EMBEDDED_POSTGRES_MAX_WAL_SIZE` for the embedded PostgreSQL override. Managed services require their database parameter workflow. Compare a larger WAL allowance with the current limit during a representative run while tracking disk space, checkpoint activity, and recovery objectives. The embedded benchmark uses the library's local durability defaults. Use production durability settings and monitor API p95, pool wait time, DB CPU, disk latency and WAL during managed testing.

## Baseline and functional checks

1. Start with the backend and frontend setup in the root README.
2. Run the backend regression suite and frontend production build.
3. Verify reconciliation classifications, user scope, pinned CMDB versions, import failure rollback, exports, comments, and remediation history.
4. Confirm Admin-only archive endpoints reject USER sessions.
5. Verify failure handling: export audit-store failures appear in structured logs; enrichment status audit failure either persists the no-audit fallback or emits `status=UNRECORDED`; failed upload retry limitations are understood. Reconciliation currently uses one long atomic transaction, so confirm rollback/retry and partial-report visibility semantics before changing chunk transaction boundaries.

## Database checks

1. Start from a fresh disposable database and confirm Flyway applies the current PostgreSQL V1–V10 chain.
2. Confirm PostgreSQL-specific schema behavior against an external PostgreSQL instance; the default embedded PostgreSQL run does not replace deployment-environment validation.
3. Inspect plans for dashboard filtering, last-seen finding reads, reconciliation timelines, presence lookups, and archived read views.
4. Invoke one archival run with a short retention period in a disposable database. Confirm source rows move exactly once and historical comparison/event queries still return them.
5. Test archive pagination and the disabled configuration.

## Performance scenarios

Use the scripts under `vapt-management-web-service/scripts/performance` to generate safe synthetic CMDB/report data and capture API latency. Measure at 10k, 50k, 100k, and 500k rows where practical.

| Scenario | Target |
| --- | ---: |
| Enrichment for 50k rows | under 180 seconds |
| Dashboard for 100k findings | under 2 seconds |
| Data page | under 1 second |
| Comments hierarchy | under 1.5 seconds |
| Filtered dashboard at 500k findings | under 3 seconds |

Record database, JVM heap, request concurrency, dataset dimensions, and p50/p95 latency with each measurement. Do not report a target as achieved from one run or from embedded PostgreSQL alone; validate against the intended production database and deployment resources.

## Performance monitoring

Threshold warnings are configurable through `VAPT_PERFORMANCE_*` environment variables. Review the `performance.threshold` warning events, Actuator timer metrics, and request correlation IDs. Tune thresholds to the deployment environment only after obtaining a representative baseline.
