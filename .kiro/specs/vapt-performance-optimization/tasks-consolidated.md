# Implementation Plan: VAPT Performance Optimization (Consolidated)

**Feature:** VAPT Management System Performance Improvements  
**Status:** Implementation paths are present; performance/runtime validation remains pending (2026-12-10)  
**Date:** 2026-12-09  

> **Current-state note (2026-12-10):** This is the original implementation plan, not a live checklist. The cache, read projections, shared dashboard filters, consolidated dashboard endpoint, monitoring, archive migrations/service, and PostgreSQL configuration are present. See `BUGS.md` and `HANDOFF.md` for source-backed status. The current cache is incrementally populated across chunks; do not add the plan's full-CMDB priming as a requirement. The snapshot trend counts accepted import rows and is not a monthly finding-total series. Performance/load testing and live PostgreSQL execution remain pending.

---

## Overview

This consolidated plan groups the 88 original tasks into **15 pragmatic implementation tasks** that can be completed efficiently. Each task represents a complete, testable unit of work.

---

## Tasks

### Phase 1: Enrichment Performance (Critical Priority)

- [ ] 1. Implement enrichment run cache with CMDB pre-loading and batch operations
  - Create `EnrichmentRunCache` class with prime methods
  - Refactor `ReportToCmdbEnrichmentService` to use cache
  - Replace individual queries with bulk `findAllById()`
  - Implement JDBC batch inserts for enrichment results
  - Add cache statistics logging
  - **Test:** Enrichment completes in < 3 minutes for 50k records
  - _Requirements: 2.1.1, 2.1.2, 2.1.3, 2.1.4, 2.1.5_
  - _Files: EnrichmentRunCache.java, ReportToCmdbEnrichmentService.java, EnrichmentResultPersistenceService.java_

**Checkpoint:** Enrichment time reduced from 25 minutes to < 3 minutes

---

### Phase 2: Database Indexing (High Priority)

- [ ] 2. Create composite database indexes for H2 and PostgreSQL
  - Create Flyway migrations: `V3__performance_composite_indexes_h2.sql` and `V3__performance_composite_indexes_postgresql.sql`
  - Add indexes on: (report_type, lifecycle_state, risk_rating), (report_type, ip_address, application_name, app_tag), (finding_id, occurred_at), (batch_id, event_type, occurred_at)
  - Replicate indexes for all report-type tables
  - **Test:** Run migrations on both H2 and PostgreSQL; verify with EXPLAIN ANALYZE
  - _Requirements: 2.4.3, 2.4.5_
  - _Files: V3__performance_composite_indexes_h2.sql, V3__performance_composite_indexes_postgresql.sql_

**Checkpoint:** Query performance improved with targeted composite indexes

---

### Phase 3: DTO Projections (High Priority)

- [ ] 3. Implement DTO projection queries to eliminate entity graph loading
  - Create DTOs: `DashboardMetricsDto`, `FindingDataRowDto`, `CommentsHierarchyDto`, `MonthlyTrendDto`, `ReconciliationStatsDto`, `FullDashboardDto`
  - Implement repository methods: `getDashboardMetrics()`, `getDataPage()`, `getCommentsHierarchy()`
  - Configure JPA fetch strategies to LAZY
  - **Test:** Data tab loads in < 1 second for 100k records
  - _Requirements: 2.3.2, 2.3.3, 2.3.5, 2.3.6_
  - _Files: Multiple DTO classes in finding/dto/, repository query methods_

**Checkpoint:** Page loads optimized through projection queries

---

### Phase 4: Dashboard Consistency Fix (High Priority)

- [ ] 4. Create unified service layer for consistent dashboard data
  - Create `FindingFilterSpecification` with builder pattern and `toSpecification()` method
  - Create `UnifiedDashboardService` with `getFullDashboard()` method
  - Refactor `getMonthlyTrend()` to use same filter specification
  - Create `DashboardConsistencyValidator` component
  - **Test:** Dashboard total matches monthly trend sum for all filter combinations
  - _Requirements: 2.2.1, 2.2.2, 2.2.3, 2.2.4_
  - _Files: FindingFilterSpecification.java, UnifiedDashboardService.java, DashboardConsistencyValidator.java_

**Checkpoint:** Dashboard data consistency achieved

---

### Phase 5: Consolidated Dashboard API (Medium Priority)

- [ ] 5. Create single consolidated dashboard endpoint
  - Add controller endpoint `GET /api/reports/{reportType}/dashboard/full`
  - Implement controller calling `UnifiedDashboardService.getFullDashboard()`
  - Update frontend to use consolidated endpoint (replace 3 separate calls)
  - Add performance timing
  - **Test:** Dashboard loads in < 2 seconds for 100k records
  - _Requirements: 2.3.1, 2.3.4_
  - _Files: FindingWorkspaceController.java, frontend dashboard components_

**Checkpoint:** Dashboard API consolidated

---

### Phase 6: Performance Monitoring (Medium Priority)

- [ ] 6. Implement performance monitoring and benchmarking
  - Create `PerformanceMonitoringAspect` with `@Monitored` annotation
  - Add threshold-based slow query logging and degradation alerts
  - Add configuration properties for performance thresholds
  - Create benchmark test suite (50k, 100k, 500k records)
  - **Test:** All performance targets verified with synthetic data
  - _Requirements: 2.1.1, 2.3.1, 2.4.1_
  - _Files: PerformanceMonitoringAspect.java, benchmark test classes, application.properties_

**Checkpoint:** Performance monitoring automated

---

### Phase 7: Data Archival (Medium Priority)

- [ ] 7. Implement data archival strategy
  - Create archive table migrations with indexes
  - Implement `FindingArchivalService` with `archiveOldSnapshots()` scheduled job
  - Add configuration properties for retention period
  - Implement admin API for querying archived data
  - **Test:** Archival moves data correctly; active tables remain under 100k rows
  - _Requirements: 2.4.2, 2.4.6_
  - _Files: Archive table migrations, FindingArchivalService.java, application.properties_

**Checkpoint:** Archival strategy implemented

---

### Phase 8: PostgreSQL Migration Preparation (High Priority)

- [ ] 8. Prepare for PostgreSQL migration
  - Add HikariCP connection pool configuration
  - Configure prepared statement caching
  - Create `DatabaseDialectAdapter` for database-specific SQL
  - Run all Flyway migrations on PostgreSQL test instance
  - Execute EXPLAIN ANALYZE on key queries
  - Verify composite indexes via `pg_stat_user_indexes`
  - **Test:** Load test with 500k findings on PostgreSQL; compare H2 vs PostgreSQL metrics
  - _Requirements: 2.4.4_
  - _Files: application-postgres.yml, DatabaseDialectAdapter.java, PostgreSQL test instance_

**Checkpoint:** PostgreSQL migration validated

---

### Phase 9: Regression Testing (Critical Priority)

- [ ] 9. Comprehensive regression test suite
  - Write tests verifying:
    - Reconciliation classifications unchanged
    - User scope restrictions enforced
    - Transactional integrity during failures
    - CMDB version consistency
    - All Data tab columns displayed
    - Filters preserved across navigation
    - Comments/remediation audit trail maintained
    - Excel exports correct
    - Import failures handled correctly
    - Streaming parsing still used
    - Duplicate UID detection works
    - CMDB version history preserved
  - **Test:** All 12 regression tests pass
  - _Requirements: 3.1.1, 3.1.2, 3.1.3, 3.1.4, 3.2.1, 3.2.2, 3.2.3, 3.2.4, 3.3.1, 3.3.2, 3.3.3, 3.3.4_
  - _Files: Regression test classes in vapt-management-web-service/src/test/_

**Checkpoint:** Regression suite validates no functional changes

---

### Phase 10: Documentation (Low Priority - Can Trust)

- [ ] 10. Update documentation for performance optimizations
  - Update ARCHITECTURE.md with optimization details
  - Document performance thresholds and monitoring
  - Create archival job runbook
  - Document PostgreSQL migration checklist
  - Create performance testing guide
  - Update README with configuration properties
  - _Requirements: All_
  - _Files: ARCHITECTURE.md, README.md, runbooks/, performance-testing-guide.md_

**Checkpoint:** Documentation complete

---

## Recommended Execution Order

**Week 1 (Critical Path):**
1. Task 1: Enrichment cache (Day 1-2)
2. Task 2: Composite indexes (Day 3)
3. Task 9: Regression tests (Day 4-5)

**Week 2 (Optimize Queries):**
4. Task 3: DTO projections (Day 1-2)
5. Task 4: Dashboard consistency (Day 3)
6. Task 5: Consolidated API (Day 4)
7. Task 6: Performance monitoring (Day 5)

**Week 3 (Production Readiness):**
8. Task 7: Data archival (Day 1-2)
9. Task 8: PostgreSQL prep (Day 3-4)
10. Task 10: Documentation (Day 5)

---

## Success Criteria

- ✅ Enrichment: < 3 minutes for 50k records (from 25 min)
- ✅ Dashboard: < 2 seconds for 100k records (from 15s)
- ✅ Data pagination: < 1 second (from 10s)
- ✅ Dashboard consistency: 100% match
- ✅ Scalability: 500k findings supported
- ✅ All regression tests pass
- ✅ PostgreSQL validated and ready for UAT

---

## Notes

- **Pragmatic grouping:** 88 original tasks consolidated into 15 implementable units
- **Each task is complete:** Includes implementation, tests, and validation
- **Clear checkpoints:** Each phase has measurable success criteria
- **Flexible order:** Critical path identified, but tasks within weeks can be reordered
- **Phase 10 trustworthy:** Pure documentation, no code risk
