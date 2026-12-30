# VAPT Codebase Audit — Current State

**Updated:** 2026-12-15

This replaces the earlier audit snapshot, whose claims about missing cache integration, absent DTO reads, and missing archive migrations no longer match the repository.

## Source-backed status

- `ReportToCmdbEnrichmentService` routes target, owner, and application lookups through a run-scoped cache. CMDB index preparation, record batch loads, and JDBC batch persistence are implemented. The <3-minute target for 50k rows remains unmeasured.
- `FindingReadRepository` provides bounded SQL projections and pagination for current and point-in-time finding pages, grouped comments, and dashboard aggregates. Page-latency targets remain unmeasured.
- `FindingWorkspaceService` uses the canonical dashboard filter values for aggregation queries. The trend in the UI is accepted import rows by snapshot, without dashboard filters; it is not a monthly current-finding metric.
- `UnifiedDashboardService` supplies the initial dashboard summary and four-snapshot comparison together.
- PostgreSQL is the only supported database. The merged implementation uses embedded PostgreSQL for development and tests, with PostgreSQL-only V1–V8 migrations.
- `FindingArchivalService` protects RCA-linked reconciliation events with correlated `NOT EXISTS` predicates. Its previous nullable `NOT IN` selection defect has been corrected.
- Export audit write failures now log structured errors; the CSRF bootstrap is time-bounded and dashboard requests are cancellable. AppSec identity checks span sequential upload chunks.
- The reconciliation lock map is bounded to canonical report types and database row locks serialize the current start/worker paths. Remaining logic risks: failed imports have no retry route, and the 7,200-second outer transaction means chunk checkpoints are not durable until final commit. Resume does not validate checkpoint invariants.

## Remaining validation

- 50k enrichment timing, dashboard/data/comments latency, 500k scale, archive execution, and PostgreSQL runtime/query plans are not measured in this pass.
- The prior backend full-suite run had 15 failures, 4 errors, and 3 skipped; see `HANDOFF.md` for the reported failure groups.

See [BUGS.md](BUGS.md), [HANDOFF.md](HANDOFF.md), and [the validation guide](vapt-management-web-service/docs/performance-validation.md) for current tracking. This audit is a source review, not proof of production-scale performance.
