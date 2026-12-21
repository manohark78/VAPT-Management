# Performance optimization validation guide

Implementation is in place, but performance targets and migration behavior have not been measured in this working pass. Run the checks below against disposable data and an isolated database before UAT.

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

Use the scripts under `backend/scripts/performance` to generate safe synthetic CMDB/report data and capture API latency. Measure at 10k, 50k, 100k, and 500k rows where practical.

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
