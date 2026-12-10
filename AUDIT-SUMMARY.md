# VAPT Performance Optimization — Current Audit Summary

**Updated:** 2026-12-10  
**Implementation:** Core optimization paths are present. Runtime performance and PostgreSQL validation remain pending.

## Current findings

- **Enrichment:** Run-scoped cache is used for targets and field lookups, including misses; index preparation and bulk record loads are in the active path. Full inventory priming is not required by this design.
- **Read performance:** Workspace data/history use bounded JDBC projections and database pagination; comment hierarchy queries are paged.
- **Dashboard:** Aggregations use normalized shared filters and scope. The snapshot graph counts accepted import rows without dashboard filters, so it is not comparable to current finding totals.
- **Archival:** H2 and PostgreSQL V4 migrations create report-specific archives and combined history views. RCA-linked reconciliation rows are protected with correlated `NOT EXISTS` checks.
- **Database:** H2 and PostgreSQL V1–V4 define the redesigned current schema. This is not an in-place conversion from legacy V1–V23.
- **Logic/frontend review:** The reconciliation lock map is bounded to the fixed report types; AppSec duplicates are checked within/across sequential chunks; complete/partial snapshot declaration and empty-report rejection are implemented. Export audit failures are now logged, CSRF startup is time-bounded, and dashboard requests are cancellable. Failed-upload retry and the 7,200-second atomic reconciliation transaction remain open design risks.

The earlier audit text that described the cache or projections as missing was based on stale source assumptions and has been removed. See [BUGS.md](BUGS.md) for item status and [HANDOFF.md](HANDOFF.md) for migration and verification history. No tests or benchmarks were run in this documentation and cleanup pass.
