# Design Document — VAPT Performance Optimization

**Feature:** VAPT Management System Performance Improvements  
**Version:** 1.0  
**Status:** Draft  
**Date:** 2026-12-09  

> **Implementation note (2026-12-10):** This document records the original proposed design. Current source uses incremental run-scoped cache resolution, bounded JDBC projections, an import-row snapshot trend, and report-specific archive tables. Do not apply the original full-priming or dashboard/monthly-total equality examples without rechecking the current code. Current implementation and validation status are in `BUGS.md` and `HANDOFF.md`.

---

## Overview

This design addresses critical performance bottlenecks preventing the VAPT Management System from scaling to production data volumes (150k-500k findings). The solution implements six complementary optimizations: enrichment run caching, composite indexing, DTO projections, unified service layer for consistency, consolidated dashboard API, and data archival strategy. The fix reduces enrichment time from 25 minutes to < 3 minutes, dashboard load from 15s to < 2s, and enables scalability to 500k findings.

---

## Bug Details

The VAPT Management System suffers from critical performance degradation that prevents production deployment:

1. **25-minute enrichment time** when processing reports with CMDB data (target: < 3 minutes)
2. **Dashboard vs monthly graph data mismatch** due to inconsistent filter application
3. **10+ second page loads** for all tabs (Dashboard, Data, Comments, Import History)
4. **Poor scalability** beyond 40k records; system must handle 150k-500k findings

The system currently works acceptably with 20k-40k records but becomes unusable at target production scale.

---

## Expected Behavior

After the fix:

1. **Enrichment SHALL complete in < 3 minutes** for 50k records
2. **Dashboard totals SHALL exactly match** monthly trend graph aggregates
3. **Page loads SHALL complete in < 2 seconds** for datasets up to 100k records
4. **System SHALL handle 500k findings** with query times < 3 seconds for dashboards and < 1 second for paginated data

---

## Hypothesized Root Cause

Performance analysis reveals five interconnected root causes:

### 1. Enrichment N+1 Query Pattern
- Each of 50k report records triggers individual CMDB lookups (SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, APPLICATION_INVENTORY)
- CMDB lookup indexes rebuilt for every 250-record chunk instead of once per run
- No caching of CMDB data across chunks: same records fetched repeatedly
- **Impact:** O(n*m) complexity → 50k records × 5 datasets × 250 chunks = 1M+ database queries

### 2. Missing Composite Indexes
- Queries filter by (report_type, lifecycle_state, risk_rating) but only single-column indexes exist
- Full table scans on `finding`, `finding_observation`, `batch_presence` tables
- Historical queries on (finding_id, occurred_at) lack composite index
- **Impact:** O(n) table scans instead of O(log n) index seeks

### 3. Entity Graph Loading
- Dashboard and data queries load full JPA entities with eager relationships
- Unnecessary columns and cascade-fetched relationships bloat result sets
- Pagination applied in memory after fetching all records
- **Impact:** 60-80% wasted network/memory bandwidth; Java heap pressure

### 4. Inconsistent Aggregation Logic
- Dashboard summary and monthly trend use different service methods
- User scope filters applied at different query stages
- Lifecycle state interpretation differs between current and historical views
- **Impact:** Data inconsistency undermines user trust

### 5. Unbounded Data Growth
- No archival strategy: all historical snapshots remain in active tables
- `finding_observation` and `batch_presence` tables grow linearly with every report upload
- Query planner statistics degrade as tables exceed 500k rows
- **Impact:** Exponential query degradation over time

---

## Fix Implementation

### Overview

The fix implements six complementary optimizations:

1. **Enrichment Run Cache:** Pre-load CMDB lookups once per run, batch-load records
2. **Composite Indexes:** Add indexes matching actual query patterns
3. **DTO Projections:** Replace entity graphs with database-level projections
4. **Unified Service Layer:** Consolidate filter logic to ensure consistency
5. **Consolidated Dashboard API:** Combine 3 sequential calls into 1
6. **Data Archival:** Archive snapshots > 12 months to separate tables

### Key Design Decisions

1. **Batch Processing Over Row-by-Row:** Replace N+1 query patterns with bulk lookups and batch operations
2. **Composite Indexing Strategy:** Add targeted composite indexes matching actual query patterns
3. **DTO Projections:** Use database-level projections instead of full entity graphs
4. **Query Consolidation:** Combine multiple API calls into single consolidated queries
5. **Data Lifecycle Management:** Implement archival strategy for historical snapshots
6. **PostgreSQL Optimization:** Prepare for migration with connection pooling, prepared statement caching, and query plan optimization

---

## Architecture

### High-Level Approach

```mermaid
flowchart TB
    subgraph "Phase 1: Enrichment Optimization"
        A[Batch CMDB Lookups] --> B[Run-Level Caching]
        B --> C[Bulk INSERT/UPDATE]
    end
    
    subgraph "Phase 2: Query Optimization"
        D[Composite Indexes] --> E[DTO Projections]
        E --> F[Consolidated APIs]
    end
    
    subgraph "Phase 3: Dashboard Consistency"
        G[Unified Service Layer] --> H[Shared Filters]
        H --> I[Consistent Aggregation]
    end
    
    subgraph "Phase 4: Scalability"
        J[Data Archival] --> K[PostgreSQL Tuning]
        K --> L[Connection Pooling]
    end
    
    A --> D
    C --> G
    F --> J
```

### Performance Targets

| Metric | Current | Target | Validation |
|--------|---------|--------|------------|
| Enrichment time (50k records) | 25 minutes | < 3 minutes | Measured end-to-end with PerformanceTimer |
| Dashboard load (100k records) | 15+ seconds | < 2 seconds | Browser performance API + backend timing |
| Data tab pagination | 10+ seconds | < 1 second | Backend query timing |
| Monthly graph vs dashboard | Inconsistent | 100% match | Automated test comparing aggregates |
| Scalability ceiling | 40k records | 500k records | Load test with synthetic data |

---

## Components

### 1. Enrichment and Reconciliation Optimization

#### Problem Analysis

The current `ReportToCmdbEnrichmentService.execute()` method processes records in chunks of 250 but performs inefficient operations:
- Rebuilds CMDB lookup indexes for every chunk
- Loads CMDB records individually instead of batch fetching
- Performs redundant normalization and hashing
- Uses separate queries for SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, and APPLICATION_INVENTORY

#### Solution: Run-Level CMDB Cache and Batch Operations

**1.1 Pre-load CMDB Lookup Cache**

Create a run-scoped cache that loads all relevant CMDB lookup data once at enrichment start:

```java
class EnrichmentRunCache {
    private final Map<String, Map<String, MatchSet>> cmdbLookups = new ConcurrentHashMap<>();
    private final Map<UUID, CmdbRecord> cmdbRecordsById = new ConcurrentHashMap<>();
    
    void primeServerLookups(UUID versionId, CmdbLookupResolver resolver) {
        // Load all IP and hostname lookups for this version into memory
        // Target: < 5 seconds for 100k CMDB records
    }
    
    void primeOwnerEmailMappings(UUID versionId, CmdbLookupResolver resolver) {
        // Load all owner name lookups for this version
    }
    
    void primeApplicationInventory(UUID versionId, CmdbLookupResolver resolver) {
        // Load all application ID lookups for this version
    }
    
    MatchSet getCached(String dataset, String field, String normalizedValue) {
        return cmdbLookups
            .computeIfAbsent(dataset + ":" + field, k -> new HashMap<>())
            .get(normalizedValue);
    }
}
```

**1.2 Batch CMDB Record Loading**

Replace individual `cmdbRecords.findById()` calls with bulk loading:

```java
// BEFORE (N queries):
for (Work item : work) {
    if (item.serverMatch.uniqueCandidate() != null) {
        item.server = cmdbRecords.findById(item.serverMatch.uniqueCandidate().recordId());
    }
}

// AFTER (1 query):
Set<UUID> allRecordIds = work.stream()
    .map(w -> w.serverMatch.uniqueCandidate())
    .filter(Objects::nonNull)
    .map(Candidate::recordId)
    .collect(Collectors.toSet());

Map<UUID, CmdbRecord> records = cache.getBulkRecords(allRecordIds);

for (Work item : work) {
    if (item.serverMatch.uniqueCandidate() != null) {
        item.server = records.get(item.serverMatch.uniqueCandidate().recordId());
    }
}
```

**1.3 Batch Enrichment Result Persistence**

Replace row-by-row INSERT with JDBC batch operations:

```java
class EnrichmentResultPersistenceService {
    
    @Transactional
    void saveChunkBatch(UUID runId, List<ReportRecordEnrichment> results, 
                        long matched, long unmatched, long ambiguous) {
        // Use JDBC batch insert instead of JPA persist() loop
        jdbcTemplate.batchUpdate(
            "INSERT INTO report_record_enrichment (...) VALUES (...)",
            results,
            100, // batch size
            (ps, result) -> {
                ps.setObject(1, result.getId());
                ps.setObject(2, result.getRunId());
                // ... set all parameters
            }
        );
        
        // Update run statistics in a single UPDATE
        enrichmentRunRepository.incrementCounters(runId, matched, unmatched, ambiguous);
    }
}
```

**Performance Impact:** Reduces enrichment time from O(n*m) to O(n+m) complexity
- Target: 25 minutes → < 3 minutes for 50k records
- Reduces database round-trips from ~10 per record to ~3 per 250-record chunk

**Validates:** Bugfix requirements 2.1.1, 2.1.2, 2.1.3, 2.1.4, 2.1.5

---

### 2. Composite Index Strategy

#### Problem Analysis

Queries frequently filter by combinations like (report_type, lifecycle_state, risk_rating) but indexes exist only on individual columns, causing full table scans.

#### Solution: Targeted Composite Indexes

**2.1 Finding Query Indexes**

```sql
-- Dashboard filtering by report type, state, and rating
CREATE INDEX idx_finding_dashboard_filter 
ON internal_va_finding(report_type, lifecycle_state, risk_rating)
WHERE lifecycle_state IN ('OPEN', 'REOPENED');

-- Scope-based queries (Comments tab, USER data access)
CREATE INDEX idx_finding_scope_lookup 
ON internal_va_finding(report_type, ip_address, application_name, app_tag);

-- Time-range queries for historical analysis
CREATE INDEX idx_finding_temporal 
ON internal_va_finding(report_type, created_at DESC, lifecycle_state);
```

**2.2 Reconciliation and Event Indexes**

```sql
-- Finding lifecycle history
CREATE INDEX idx_reconciliation_finding_timeline 
ON internal_va_reconciliation(finding_id, occurred_at DESC);

-- Batch-specific event queries
CREATE INDEX idx_reconciliation_batch_events 
ON internal_va_reconciliation(batch_id, event_type, occurred_at DESC);

-- Presence classification queries
CREATE INDEX idx_batch_presence_classification 
ON internal_va_batch_presence(batch_id, classification);
```

**2.3 Enrichment and Lookup Indexes**

```sql
-- Already exists but verify cardinality:
CREATE INDEX idx_cmdb_lookup_hash 
ON cmdb_normalized_lookup(version_id, field_name, value_hash);

-- Add covering index for common lookup pattern:
CREATE INDEX idx_cmdb_lookup_covering 
ON cmdb_normalized_lookup(version_id, field_name, value_hash, record_id, normalized_value);
```

**2.4 Application-Specific Indexes (Replicate for all report types)**

The above indexes use `internal_va_*` table names. Apply the same patterns to:
- `gcp_va_*`
- `wiz_*`
- `verizon_network_pt_*`
- `verizon_gcp_pt_*`
- `appsec_findings_pt_*`

**Implementation Notes:**
- Create separate migration files for H2 and PostgreSQL
- Use `CREATE INDEX CONCURRENTLY` in PostgreSQL to avoid blocking writes
- Monitor index usage with `pg_stat_user_indexes` after deployment
- Remove unused indexes identified through query plan analysis

**Performance Impact:** Reduces query time from O(n) table scans to O(log n) index lookups
- Target: Dashboard queries from 15s → < 2s for 100k records
- Target: Paginated data queries from 10s → < 1s

**Validates:** Bugfix requirements 2.4.3, 2.4.5

---

### 3. DTO Projection Queries

#### Problem Analysis

Data tab and dashboard queries load full JPA entities with eager relationships, fetching unnecessary columns and triggering cascade loads.

#### Solution: Database-Level Projections

**3.1 Dashboard Aggregate DTOs**

```java
@Repository
interface FindingDashboardRepository extends JpaRepository<Finding, UUID> {
    
    @Query("""
        SELECT new com.company.vapt.finding.dto.DashboardMetricsDto(
            f.riskRating,
            f.complianceStatus,
            f.environment,
            COUNT(f.id),
            COUNT(CASE WHEN f.lifecycleState = 'OPEN' THEN 1 END),
            COUNT(CASE WHEN f.lifecycleState = 'CLOSED' THEN 1 END)
        )
        FROM InternalVaFinding f
        WHERE f.reportType = :reportType
          AND (:application IS NULL OR f.applicationName = :application)
          AND (:riskRating IS NULL OR f.riskRating = :riskRating)
          AND f.ipAddress IN :userScopeIps
        GROUP BY f.riskRating, f.complianceStatus, f.environment
    """)
    List<DashboardMetricsDto> getDashboardMetrics(
        String reportType,
        String application,
        String riskRating,
        List<String> userScopeIps
    );
}
```

**3.2 Data Tab Projection**

```java
@Query("""
    SELECT new com.company.vapt.finding.dto.FindingDataRowDto(
        f.id,
        f.uid,
        f.targets,
        f.displayName,
        f.riskRating,
        f.complianceStatus,
        f.ipAddress,
        f.applicationName,
        f.ownedBy,
        f.appTag,
        f.remediationDate,
        f.lifecycleState
    )
    FROM InternalVaFinding f
    WHERE f.reportType = :reportType
      AND f.ipAddress IN :userScopeIps
      AND (:filter specifications...)
    ORDER BY f.createdAt DESC
""")
Page<FindingDataRowDto> getDataPage(
    String reportType,
    List<String> userScopeIps,
    Pageable pageable
);
```

**3.3 Comments Tab Hierarchy Projection**

```java
@Query("""
    SELECT new com.company.vapt.finding.dto.CommentsHierarchyDto(
        f.ipAddress,
        f.applicationName,
        f.appTag,
        COUNT(CASE WHEN f.riskRating = 'Critical' THEN 1 END),
        COUNT(CASE WHEN f.riskRating = 'High' THEN 1 END),
        COUNT(CASE WHEN f.riskRating = 'Medium' THEN 1 END),
        COUNT(CASE WHEN f.riskRating = 'Low' THEN 1 END),
        COUNT(c.id)
    )
    FROM InternalVaFinding f
    LEFT JOIN InternalVaComment c ON c.findingId = f.id AND c.deleted = false
    WHERE f.reportType = :reportType
      AND f.ipAddress IN :userScopeIps
      AND (:ipAddress IS NULL OR f.ipAddress = :ipAddress)
      AND (:applicationName IS NULL OR f.applicationName = :applicationName)
    GROUP BY f.ipAddress, f.applicationName, f.appTag
    ORDER BY f.ipAddress, f.applicationName, f.appTag
""")
List<CommentsHierarchyDto> getCommentsHierarchy(
    String reportType,
    List<String> userScopeIps,
    String ipAddress,
    String applicationName
);
```

**Implementation Strategy:**
- Create immutable DTO classes with constructor matching SELECT new projection
- Use Spring Data projection interfaces for read-only views
- Keep JPA entities for write operations only
- Configure fetch strategies as LAZY by default

**Performance Impact:** Eliminates N+1 queries and reduces network/memory overhead
- Target: Data tab load from 10s → < 1s
- Target: Comments tab load from 8s → < 1.5s
- Reduces result set size by 60-80% (fewer columns, no relationships)

**Validates:** Bugfix requirements 2.3.2, 2.3.3, 2.3.5, 2.3.6

---

### 4. Dashboard Consistency Fix

#### Problem Analysis

Dashboard summary totals and monthly trend graphs return different values because:
1. Different service methods apply filters inconsistently
2. User scope restrictions applied at different query stages
3. Lifecycle state interpretation differs (current vs historical)

#### Solution: Unified Service Layer with Shared Filter Logic

**4.1 Shared Filter Specification**

```java
class FindingFilterSpecification {
    private final String reportType;
    private final List<String> userScopeIps;
    private final String application;
    private final String appTag;
    private final String riskRating;
    private final String complianceStatus;
    private final String environment;
    private final String asset;
    private final Boolean publicFacing;
    
    // Apply to both current and historical queries
    Specification<Finding> toSpecification() {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("reportType"), reportType));
            predicates.add(root.get("ipAddress").in(userScopeIps));
            
            if (application != null) {
                predicates.add(cb.equal(root.get("applicationName"), application));
            }
            
            if (riskRating != null) {
                predicates.add(cb.equal(root.get("riskRating"), riskRating));
            }
            
            // ... apply all filters consistently
            
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
```

**4.2 Unified Dashboard Service**

```java
@Service
class UnifiedDashboardService {
    
    public DashboardResponse getDashboard(String reportType, Authentication auth, FindingFilterSpec filters) {
        List<String> userScopeIps = userScopeService.getAuthorizedIps(auth, reportType);
        filters.setUserScopeIps(userScopeIps);
        
        // Current totals
        DashboardMetricsDto currentMetrics = findingRepository.getDashboardMetrics(filters);
        
        // Monthly trend using SAME filter logic
        List<MonthlyTrendDto> monthlyTrend = findingRepository.getMonthlyTrend(filters);
        
        // Validate consistency
        long dashboardTotal = currentMetrics.getTotalCount();
        long trendLatestMonth = monthlyTrend.get(0).getCount();
        
        if (Math.abs(dashboardTotal - trendLatestMonth) > 0) {
            log.warn("Dashboard inconsistency detected: dashboard={} trendLatest={} reportType={} correlationId={}",
                dashboardTotal, trendLatestMonth, reportType, MDC.get("correlationId"));
        }
        
        return new DashboardResponse(currentMetrics, monthlyTrend);
    }
}
```

**4.3 Historical Trend Query Consistency**

```java
@Query("""
    SELECT new com.company.vapt.finding.dto.MonthlyTrendDto(
        FUNCTION('DATE_TRUNC', 'month', obs.observedAt),
        COUNT(DISTINCT f.id),
        COUNT(CASE WHEN bp.classification = 'NEW' THEN 1 END),
        COUNT(CASE WHEN bp.classification IN ('EXISTING_OPEN', 'REOPENED') THEN 1 END),
        COUNT(CASE WHEN bp.classification IN ('EXISTING_CLOSED', 'RESOLVED') THEN 1 END)
    )
    FROM Finding f
    JOIN FindingObservation obs ON obs.findingId = f.id
    JOIN BatchPresence bp ON bp.findingId = f.id AND bp.batchId = obs.batchId
    WHERE f.reportType = :#{#filters.reportType}
      AND f.ipAddress IN :#{#filters.userScopeIps}
      AND (:#{#filters.application} IS NULL OR f.applicationName = :#{#filters.application})
      AND (:#{#filters.riskRating} IS NULL OR f.riskRating = :#{#filters.riskRating})
      AND obs.observedAt >= :startDate
    GROUP BY FUNCTION('DATE_TRUNC', 'month', obs.observedAt)
    ORDER BY FUNCTION('DATE_TRUNC', 'month', obs.observedAt) DESC
""")
List<MonthlyTrendDto> getMonthlyTrend(
    @Param("filters") FindingFilterSpec filters,
    @Param("startDate") Instant startDate
);
```

**Testing Strategy:**
- Automated test comparing dashboard total vs sum of monthly trend
- Test with various filter combinations (application, risk rating, compliance status)
- Test with different user scopes (ADMIN vs USER)
- Load test with 100k+ findings to verify consistency under scale

**Performance Impact:** Minimal performance cost, significant correctness gain
- Shared filter logic ensures 100% consistency
- Single service entry point reduces logic duplication
- Validation logging catches future regressions

**Validates:** Bugfix requirements 2.2.1, 2.2.2, 2.2.3, 2.2.4

---

### 5. Consolidated Dashboard API

#### Problem Analysis

Current implementation makes multiple sequential API calls:
1. GET `/api/reports/{type}/dashboard` - main metrics
2. GET `/api/reports/{type}/dashboard/reconciliation` - reconciliation counts
3. GET `/api/reports/{type}/monthly-trend` - historical trend

Each call repeats authentication, scope resolution, and partial query logic.

#### Solution: Single Consolidated Endpoint

**5.1 Consolidated Controller**

```java
@GetMapping("/api/reports/{reportType}/dashboard/full")
public ResponseEntity<ApiResponse<FullDashboardDto>> getFullDashboard(
        @PathVariable("reportType") String reportType,
        Authentication auth,
        @RequestParam(required = false) String application,
        @RequestParam(required = false) String appTag,
        @RequestParam(required = false) String riskRating,
        @RequestParam(required = false) String complianceStatus,
        @RequestParam(required = false) String environment,
        @RequestParam(required = false) String asset,
        @RequestParam(required = false) Boolean publicFacing) {
    
    FindingFilterSpec filters = FindingFilterSpec.builder()
        .reportType(reportType)
        .application(application)
        .appTag(appTag)
        .riskRating(riskRating)
        .complianceStatus(complianceStatus)
        .environment(environment)
        .asset(asset)
        .publicFacing(publicFacing)
        .build();
    
    FullDashboardDto dashboard = unifiedDashboardService.getFullDashboard(auth, filters);
    
    return ResponseEntity.ok(ApiResponse.ok(dashboard, correlation()));
}
```

**5.2 Consolidated Service**

```java
@Transactional(readOnly = true)
public FullDashboardDto getFullDashboard(Authentication auth, FindingFilterSpec filters) {
    long startNanos = System.nanoTime();
    
    List<String> userScopeIps = userScopeService.getAuthorizedIps(auth, filters.getReportType());
    filters.setUserScopeIps(userScopeIps);
    
    // Single query for current metrics
    DashboardMetricsDto metrics = findingRepository.getDashboardMetrics(filters);
    
    // Single query for reconciliation breakdown
    ReconciliationStatsDto reconciliation = findingRepository.getReconciliationStats(filters);
    
    // Single query for monthly trend
    List<MonthlyTrendDto> monthlyTrend = findingRepository.getMonthlyTrend(filters, 
        Instant.now().minus(12, ChronoUnit.MONTHS));
    
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    performanceTimer.recordDuration("dashboard.full", filters.getReportType(), "SUCCESS", 
        Duration.ofMillis(durationMs));
    
    return FullDashboardDto.builder()
        .metrics(metrics)
        .reconciliation(reconciliation)
        .monthlyTrend(monthlyTrend)
        .asOf(Instant.now())
        .build();
}
```

**Frontend Changes:**
- Replace 3 sequential API calls with single `fetch('/api/reports/${type}/dashboard/full')`
- Reduce total latency from (latency_1 + latency_2 + latency_3) to max(latency_1, latency_2, latency_3)
- Eliminate authentication and scope resolution overhead (3x → 1x)

**Performance Impact:**
- Target: Dashboard load from 15s → < 2s
- Reduces HTTP overhead: 3 round-trips → 1 round-trip
- Enables database query optimization (shared query planner context)

**Validates:** Bugfix requirements 2.3.4

---

### 6. Data Archival and Scalability Strategy

#### Problem Analysis

The database grows unbounded as historical snapshots accumulate. Query performance degrades as `finding_observation`, `finding_event`, and `batch_presence` tables grow beyond 500k rows.

#### Solution: Time-Based Archival with Partitioning-Ready Schema

**6.1 Archive Table Structure**

```sql
-- Archive findings older than 12 months
CREATE TABLE internal_va_finding_archive (
    LIKE internal_va_finding INCLUDING ALL
);

CREATE TABLE internal_va_observation_archive (
    LIKE internal_va_observation INCLUDING ALL
);

CREATE TABLE internal_va_event_archive (
    LIKE internal_va_event INCLUDING ALL
);

-- Add archive timestamp for audit trail
ALTER TABLE internal_va_finding_archive 
ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- Index archived data for occasional queries
CREATE INDEX idx_finding_archive_lookup 
ON internal_va_finding_archive(uid, archived_at);
```

**6.2 Archival Service**

```java
@Service
class FindingArchivalService {
    
    @Scheduled(cron = "0 0 2 1 * ?") // Run monthly at 2 AM on the 1st
    @Transactional
    public void archiveOldSnapshots() {
        Instant cutoffDate = Instant.now().minus(365, ChronoUnit.DAYS);
        
        log.info("operation=finding.archival event=started cutoffDate={}", cutoffDate);
        
        // Identify batches older than cutoff
        List<UUID> oldBatchIds = importBatchRepository.findCompletedBatchesOlderThan(cutoffDate);
        
        if (oldBatchIds.isEmpty()) {
            log.info("operation=finding.archival event=completed status=NO_DATA_TO_ARCHIVE");
            return;
        }
        
        // Archive observations
        int observationsArchived = jdbcTemplate.update(
            "INSERT INTO internal_va_observation_archive SELECT * FROM internal_va_observation WHERE batch_id IN (:batchIds)",
            Map.of("batchIds", oldBatchIds)
        );
        
        // Archive events
        int eventsArchived = jdbcTemplate.update(
            "INSERT INTO internal_va_event_archive SELECT * FROM internal_va_event WHERE batch_id IN (:batchIds)",
            Map.of("batchIds", oldBatchIds)
        );
        
        // Delete from active tables
        jdbcTemplate.update("DELETE FROM internal_va_observation WHERE batch_id IN (:batchIds)", 
            Map.of("batchIds", oldBatchIds));
        jdbcTemplate.update("DELETE FROM internal_va_event WHERE batch_id IN (:batchIds)", 
            Map.of("batchIds", oldBatchIds));
        
        auditService.recordArchival("FINDING_ARCHIVAL", oldBatchIds.size(), 
            observationsArchived, eventsArchived, cutoffDate);
        
        log.info("operation=finding.archival event=completed status=SUCCESS batches={} observations={} events={}",
            oldBatchIds.size(), observationsArchived, eventsArchived);
    }
    
    // Admin API to query archived data when needed
    @Transactional(readOnly = true)
    public List<FindingDataRowDto> queryArchivedFindings(FindingFilterSpec filters, Instant startDate, Instant endDate) {
        // Allow ADMIN to query archive tables with explicit date range
        return archivedFindingRepository.queryArchive(filters, startDate, endDate);
    }
}
```

**6.3 Configuration Properties**

```properties
# application.properties
vapt.archival.retention-days=365
vapt.archival.enabled=true
vapt.archival.batch-size=1000
```

**6.4 PostgreSQL Table Partitioning (Future Enhancement)**

When migrating to PostgreSQL, enable native partitioning:

```sql
-- Create partitioned table
CREATE TABLE internal_va_observation (
    id UUID,
    finding_id UUID,
    batch_id UUID,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    -- other columns
    PRIMARY KEY (id, observed_at)
) PARTITION BY RANGE (observed_at);

-- Create partitions by quarter
CREATE TABLE internal_va_observation_2026_q4 
PARTITION OF internal_va_observation
FOR VALUES FROM ('2026-10-01') TO ('2027-01-01');

-- Automatic partition creation via pg_partman extension
```

**Performance Impact:**
- Keeps active tables under 100k rows (12 months of data)
- Improves query planner efficiency (smaller statistics, better estimates)
- Reduces index size and maintenance overhead
- Target: Sustains < 3s query times even as total historical data reaches 1M+ findings

**Validates:** Bugfix requirements 2.4.2, 2.4.6

---

### 7. PostgreSQL Migration Preparation

#### Problem Analysis

The system must transition from H2 to PostgreSQL for UAT/production. Performance optimizations must work on both databases during the transition period.

#### Solution: Database-Agnostic Optimizations with PostgreSQL-Specific Tuning

**7.1 Connection Pooling Configuration**

```yaml
# application-postgres.yml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/vapt_management
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
      connection-timeout: 30000
      idle-timeout: 600000
      max-lifetime: 1800000
      connection-test-query: SELECT 1
      
      # PostgreSQL-specific optimizations
      data-source-properties:
        prepStmtCacheSize: 250
        prepStmtCacheSqlLimit: 2048
        cachePrepStmts: true
        useServerPrepStmts: true
```

**7.2 PostgreSQL-Specific Query Hints**

```java
// Use native query hints for PostgreSQL when available
@Query(value = """
    SELECT /*+ IndexScan(f idx_finding_dashboard_filter) */
        f.risk_rating, f.compliance_status, f.environment,
        COUNT(f.id) as total_count
    FROM internal_va_finding f
    WHERE f.report_type = ?1
      AND f.lifecycle_state IN ('OPEN', 'REOPENED')
      AND f.ip_address IN (?2)
    GROUP BY f.risk_rating, f.compliance_status, f.environment
""", nativeQuery = true)
List<Object[]> getDashboardMetricsNative(String reportType, List<String> userScopeIps);
```

**7.3 Database Abstraction Layer**

```java
@Component
class DatabaseDialectAdapter {
    
    @Value("${spring.jpa.database-platform}")
    private String databasePlatform;
    
    public String getDateTruncFunction() {
        return databasePlatform.contains("PostgreSQL") 
            ? "DATE_TRUNC" 
            : "TRUNC";
    }
    
    public boolean supportsPartitioning() {
        return databasePlatform.contains("PostgreSQL");
    }
    
    public String getBatchInsertSyntax(int batchSize) {
        if (databasePlatform.contains("PostgreSQL")) {
            return "INSERT INTO ... VALUES ... ON CONFLICT DO NOTHING";
        } else {
            return "MERGE INTO ... USING ...";
        }
    }
}
```

**7.4 Migration Checklist**

Before PostgreSQL cutover:
- [ ] Run all Flyway migrations on PostgreSQL test instance
- [ ] Execute query plan analysis (`EXPLAIN ANALYZE`) on key queries
- [ ] Verify composite indexes are used (check `pg_stat_user_indexes`)
- [ ] Load test with 500k synthetic findings
- [ ] Compare H2 vs PostgreSQL performance metrics
- [ ] Validate connection pool behavior under load
- [ ] Test archival job on PostgreSQL
- [ ] Verify backup/restore procedures

**Performance Impact:**
- Prepared statement caching: 10-20% query speedup
- Connection pooling: Eliminates connection overhead (50-100ms per request)
- Native partitioning: Enables efficient archival and historical queries
- Target: PostgreSQL performance matches or exceeds H2 for all operations

**Validates:** Bugfix requirements 2.4.4

---

## Data Models

### New DTOs

```java
// Projection DTOs for query optimization
record DashboardMetricsDto(
    String riskRating,
    String complianceStatus,
    String environment,
    long totalCount,
    long openCount,
    long closedCount
) {}

record FindingDataRowDto(
    UUID id,
    String uid,
    String targets,
    String displayName,
    String riskRating,
    String complianceStatus,
    String ipAddress,
    String applicationName,
    String ownedBy,
    String appTag,
    Instant remediationDate,
    String lifecycleState
) {}

record CommentsHierarchyDto(
    String ipAddress,
    String applicationName,
    String appTag,
    long criticalCount,
    long highCount,
    long mediumCount,
    long lowCount,
    long commentCount
) {}

record MonthlyTrendDto(
    Instant month,
    long totalCount,
    long newCount,
    long existingCount,
    long resolvedCount
) {}

record ReconciliationStatsDto(
    long newFindings,
    long carriedForward,
    long reopened,
    long resolved,
    long missingFromSnapshot
) {}

record FullDashboardDto(
    DashboardMetricsDto metrics,
    ReconciliationStatsDto reconciliation,
    List<MonthlyTrendDto> monthlyTrend,
    Instant asOf
) {}
```

### Cache Structure

```java
class EnrichmentRunCache {
    // Version-scoped lookup cache
    private final Map<String, Map<String, MatchSet>> lookupCache;
    
    // Bulk-loaded CMDB records
    private final Map<UUID, CmdbRecord> recordCache;
    
    // Statistics
    private long cacheHits;
    private long cacheMisses;
    private long recordsLoaded;
}
```

---

## Error Handling

### Performance Degradation Detection

```java
@Aspect
@Component
class PerformanceMonitoringAspect {
    
    @Around("@annotation(com.company.vapt.common.observability.Monitored)")
    public Object monitorPerformance(ProceedingJoinPoint joinPoint) throws Throwable {
        long startNanos = System.nanoTime();
        String operation = joinPoint.getSignature().getName();
        
        try {
            Object result = joinPoint.proceed();
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            
            // Log warning if operation exceeds threshold
            if (durationMs > getThreshold(operation)) {
                log.warn("operation={} event=slow_query status=PERFORMANCE_DEGRADATION durationMs={} threshold={} correlationId={}",
                    operation, durationMs, getThreshold(operation), MDC.get("correlationId"));
            }
            
            performanceTimer.recordDuration(operation, "SUCCESS", Duration.ofMillis(durationMs));
            return result;
            
        } catch (Throwable e) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            performanceTimer.recordDuration(operation, "FAILURE", Duration.ofMillis(durationMs));
            throw e;
        }
    }
    
    private long getThreshold(String operation) {
        return switch (operation) {
            case "enrichNewImport" -> 180_000; // 3 minutes
            case "getDashboard" -> 2_000; // 2 seconds
            case "getDataPage" -> 1_000; // 1 second
            default -> 5_000; // 5 seconds
        };
    }
}
```

### Consistency Validation

```java
@Component
class DashboardConsistencyValidator {
    
    public void validateDashboardConsistency(DashboardMetricsDto metrics, List<MonthlyTrendDto> trend) {
        long dashboardTotal = metrics.getTotalCount();
        long trendLatestMonth = trend.isEmpty() ? 0 : trend.get(0).getTotalCount();
        
        if (Math.abs(dashboardTotal - trendLatestMonth) > 0) {
            String errorMsg = String.format(
                "Dashboard data inconsistency: dashboard total=%d, latest month trend=%d, difference=%d",
                dashboardTotal, trendLatestMonth, Math.abs(dashboardTotal - trendLatestMonth)
            );
            
            log.error("operation=dashboard.consistency event=validation_failed status=DATA_MISMATCH message={} correlationId={}",
                errorMsg, MDC.get("correlationId"));
            
            // Optionally throw exception in strict mode
            if (strictModeEnabled) {
                throw new DataConsistencyException(errorMsg);
            }
        }
    }
}
```

---

## Testing Strategy

### Performance Benchmarking

```java
@SpringBootTest
@ActiveProfiles("test")
class PerformanceBenchmarkTest {
    
    @Test
    void enrichmentPerformanceUnder3Minutes() {
        // Load 50k synthetic report records
        UUID batchId = loadSyntheticReport(50_000);
        
        long startMs = System.currentTimeMillis();
        EnrichmentRun run = enrichmentService.enrichNewImport(batchId, "internal_va", "admin");
        long durationMs = System.currentTimeMillis() - startMs;
        
        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        assertThat(durationMs).isLessThan(180_000); // 3 minutes
        
        log.info("Enrichment completed in {}ms for {} records", durationMs, run.getProcessedRows());
    }
    
    @Test
    void dashboardLoadUnder2Seconds() {
        // Load 100k findings
        loadSyntheticFindings(100_000);
        
        FindingFilterSpec filters = FindingFilterSpec.builder()
            .reportType("internal_va")
            .build();
        
        long startMs = System.currentTimeMillis();
        FullDashboardDto dashboard = dashboardService.getFullDashboard(adminAuth(), filters);
        long durationMs = System.currentTimeMillis() - startMs;
        
        assertThat(durationMs).isLessThan(2_000); // 2 seconds
    }
    
    @Test
    void dataPageQueryUnder1Second() {
        loadSyntheticFindings(100_000);
        
        PageRequest pageable = PageRequest.of(0, 100);
        
        long startMs = System.currentTimeMillis();
        Page<FindingDataRowDto> page = findingRepository.getDataPage("internal_va", 
            List.of("10.0.0.1"), pageable);
        long durationMs = System.currentTimeMillis() - startMs;
        
        assertThat(durationMs).isLessThan(1_000); // 1 second
        assertThat(page.getContent()).hasSize(100);
    }
}
```

### Consistency Testing

```java
@Test
void dashboardAndMonthlyTrendConsistent() {
    loadSyntheticFindings(10_000);
    
    FindingFilterSpec filters = FindingFilterSpec.builder()
        .reportType("internal_va")
        .build();
    
    FullDashboardDto dashboard = dashboardService.getFullDashboard(adminAuth(), filters);
    
    long dashboardTotal = dashboard.metrics().getTotalCount();
    long trendLatestMonth = dashboard.monthlyTrend().get(0).getTotalCount();
    
    // Must match exactly
    assertThat(dashboardTotal).isEqualTo(trendLatestMonth);
}

@Test
void userScopeAppliedConsistently() {
    // Create USER with scope limited to specific IPs
    Authentication userAuth = createUserAuth(List.of("10.0.1.5", "10.0.1.6"));
    
    FindingFilterSpec filters = FindingFilterSpec.builder()
        .reportType("internal_va")
        .build();
    
    FullDashboardDto dashboard = dashboardService.getFullDashboard(userAuth, filters);
    Page<FindingDataRowDto> dataPage = findingService.getDataPage(userAuth, filters, PageRequest.of(0, 100));
    
    // Both should show same total count
    assertThat(dashboard.metrics().getTotalCount())
        .isEqualTo(dataPage.getTotalElements());
}
```

### Regression Testing

```java
@Test
void reconciliationClassificationUnchanged() {
    // Baseline: load findings with known reconciliation outcomes
    UUID batch1 = loadKnownReconciliationScenario();
    
    Map<String, Long> expectedCounts = Map.of(
        "NEW", 150L,
        "EXISTING_OPEN", 200L,
        "REOPENED", 10L,
        "RESOLVED", 50L
    );
    
    // After optimization
    ReconciliationStatsDto stats = reconciliationService.getReconciliationStats(batch1);
    
    assertThat(stats.newFindings()).isEqualTo(expectedCounts.get("NEW"));
    assertThat(stats.reopened()).isEqualTo(expectedCounts.get("REOPENED"));
    assertThat(stats.resolved()).isEqualTo(expectedCounts.get("RESOLVED"));
}
```

---

## Implementation Notes

### Phased Rollout

**Phase 1: Enrichment Optimization (Week 1-2)**
- Implement EnrichmentRunCache
- Add batch CMDB record loading
- Optimize enrichment result persistence
- Measure: Enrichment time for 50k records

**Phase 2: Query and Index Optimization (Week 3-4)**
- Create composite indexes (H2 and PostgreSQL)
- Implement DTO projection queries
- Add consolidated dashboard API
- Measure: Dashboard and data tab load times

**Phase 3: Consistency Fix (Week 5)**
- Implement unified filter specification
- Refactor dashboard and monthly trend services
- Add consistency validation
- Measure: Dashboard vs monthly graph accuracy

**Phase 4: Archival and Scalability (Week 6-7)**
- Implement archival service
- Add scheduled archival job
- Create archive tables
- Test with 500k synthetic data
- Measure: Query performance on large datasets

**Phase 5: PostgreSQL Migration (Week 8)**
- Configure connection pooling
- Run PostgreSQL load tests
- Validate query plans
- Cutover to PostgreSQL for UAT

### Rollback Strategy

Each phase must be independently deployable and rollback-safe:
- Database migrations are additive (new indexes, new tables)
- Old code paths remain functional during transition
- Feature flags control new optimizations
- Performance metrics track both old and new paths

### Monitoring and Validation

```properties
# application.properties
vapt.performance.monitoring.enabled=true
vapt.performance.strict-mode=false  # Enable in prod after validation
vapt.performance.thresholds.enrichment-ms=180000
vapt.performance.thresholds.dashboard-ms=2000
vapt.performance.thresholds.data-page-ms=1000
```

---

## Security Considerations

### Cache Security

- EnrichmentRunCache is scoped per enrichment run, never shared across runs
- No user-specific data cached globally
- Cache cleared after enrichment completion

### Query Injection Prevention

- All DTO projections use parameterized queries
- No string concatenation in dynamic SQL
- User scope filters applied via prepared statement parameters

### Access Control

- User scope restrictions remain enforced in service layer
- Optimizations do not bypass authentication or authorization
- Audit trail maintained for all data access

---

## Correctness Properties

This design optimizes performance while preserving all functional correctness requirements defined in the bugfix specification section 3 (Unchanged Behavior).

### Property 1: Reconciliation Classification Preservation

**Statement:** ∀ finding f, ∀ import batch b: The reconciliation classification of f in b after optimization SHALL equal the classification before optimization for the same input data

**Validates:** Bugfix requirement 3.1.1

**Test Strategy:** Compare reconciliation classifications before and after optimization using identical input data

### Property 2: User Scope Isolation

**Statement:** ∀ user u with scope S, ∀ query q: The result set returned by q after optimization SHALL contain only findings where finding.ipAddress ∈ S ∨ finding.applicationName ∈ S

**Validates:** Bugfix requirement 3.1.2

**Test Strategy:** Verify that USER-scoped queries return only findings within assigned IP/application scope

### Property 3: Dashboard Consistency

**Statement:** ∀ report section r, ∀ filter set F: dashboard_total(r, F) SHALL equal sum(monthly_trend(r, F, latest_month))

**Validates:** Bugfix requirement 2.2.1

**Test Strategy:** Automated test comparing dashboard total vs monthly trend sum for all report sections

### Property 4: Transactional Integrity

**Statement:** ∀ enrichment run e: Either all enrichment results are persisted ∧ e.status = "COMPLETED" OR no enrichment results are persisted ∧ e.status = "FAILED"

**Validates:** Bugfix requirement 3.1.3

**Test Strategy:** Inject failures during enrichment and verify rollback behavior

### Property 5: CMDB Version Consistency

**Statement:** ∀ enrichment result r created in run e: r.cmdbVersionReferences SHALL equal e.pinnedCmdbVersions

**Validates:** Bugfix requirement 3.1.4

**Test Strategy:** Verify enrichment results reference correct CMDB versions used at run creation

---

## Dependencies

### New Dependencies

```xml
<!-- For JDBC batch operations -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>

<!-- For connection pooling (already included in Spring Boot) -->
<dependency>
    <groupId>com.zaxxer</groupId>
    <artifactId>HikariCP</artifactId>
</dependency>

<!-- For PostgreSQL -->
<dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
    <scope>runtime</scope>
</dependency>
```

### Configuration Changes

```yaml
# Performance tuning
spring:
  jpa:
    properties:
      hibernate:
        jdbc:
          batch_size: 100
          fetch_size: 100
        order_inserts: true
        order_updates: true
        
vapt:
  enrichment:
    batch-size: 250
    cache-enabled: true
  archival:
    enabled: true
    retention-days: 365
  performance:
    monitoring:
      enabled: true
```

---

## References

- **PRD Section 14:** Performance, logging and observability requirements
- **ARCHITECTURE.md Section 6:** Data architecture and query optimization
- **ARCHITECTURE.md Section 10:** Dashboard/query architecture
- Spring Data JPA Projections: https://docs.spring.io/spring-data/jpa/docs/current/reference/html/#projections
- HikariCP Configuration: https://github.com/brettwooldridge/HikariCP#configuration-knobs-baby
- PostgreSQL Performance Tuning: https://wiki.postgresql.org/wiki/Performance_Optimization
