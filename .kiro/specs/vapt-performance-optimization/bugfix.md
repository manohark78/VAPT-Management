# Bugfix Specification — VAPT Performance Optimization

> **Status note (2026-12-10):** The behavior analysis below is historical. Current implementation and remaining validation are tracked in `BUGS.md` and `HANDOFF.md`. In particular, the current chart counts accepted import rows, not monthly finding totals, and equality with dashboard current-state counts is not expected.

**Feature:** VAPT Management System  
**Bug ID:** VAPT-PERF-001  
**Priority:** Critical  
**Severity:** High — System unusable at target scale (150k-500k records)  
**Reported by:** Development Team  
**Date:** 2026-12-09  

---

## Introduction

The VAPT Management System exhibits critical performance degradation that prevents it from meeting its operational requirements. The system was designed to handle vulnerability reports at scale (150k-500k findings), but current performance makes it unsuitable for production use. Users experience unacceptable wait times during report uploads, dashboard loading, and data navigation across all report sections.

### Context

The application is currently tested with H2 database and will migrate to PostgreSQL for UAT and production. Performance issues affect both environments and must be resolved before the application review and PostgreSQL migration. The system currently performs acceptably with 20k-40k records but degrades severely beyond this range.

---

## Bug Analysis

### Current Behavior (Defect)

#### 1.1 Enrichment and Reconciliation Performance

**1.1.1** WHEN a user uploads a report requiring CMDB enrichment THEN the enrichment and reconciliation process takes approximately 25 minutes to complete

**1.1.2** WHEN processing report records against CMDB data THEN the system exhibits O(n*m) complexity behavior with repeated database queries for the same CMDB data

**1.1.3** WHEN enriching a batch of report records THEN each record triggers individual lookups against SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, and APPLICATION_INVENTORY datasets

**1.1.4** WHEN reconciling findings across imports THEN the system performs sequential processing without taking advantage of batch operations or indexing strategies

**1.1.5** WHEN loading CMDB lookup data THEN the same CMDB records are fetched repeatedly for each chunk rather than being cached or pre-loaded for the entire enrichment run

#### 1.2 Dashboard and Monthly Graph Data Inconsistency

**1.2.1** WHEN a user views the dashboard summary statistics THEN the displayed totals do not match the corresponding monthly trend graph values

**1.2.2** WHEN aggregating findings by month THEN the aggregation logic applies different filters or scope restrictions than the main dashboard query

**1.2.3** WHEN calculating historical trends THEN the query may include or exclude findings based on inconsistent lifecycle state interpretation

**1.2.4** WHEN user scope restrictions are applied THEN dashboard aggregates and monthly graphs may apply the scope filter at different query stages, leading to divergent results

#### 1.3 Slow Page Loading Across All Tabs

**1.3.1** WHEN a user navigates to any tab (Dashboard, Data, Comments, Import History) THEN page load time exceeds 10 seconds even for datasets under 50k records

**1.3.2** WHEN loading the Data tab THEN the backend fetches complete entity graphs including unnecessary relationships instead of using projection queries

**1.3.3** WHEN displaying finding lists THEN the system loads all findings into memory before applying pagination, negating the benefit of server-side pagination

**1.3.4** WHEN rendering dashboard charts THEN multiple sequential API calls are made instead of a single consolidated dashboard query

**1.3.5** WHEN loading Comments tab THEN the system performs N+1 queries to fetch IP addresses, applications, AppTags, and associated finding counts separately

**1.3.6** WHEN querying findings with enrichment data THEN JPA eager loading triggers cascade fetches of CMDB records, audit events, and historical observations

#### 1.4 Scalability Beyond 100k Records

**1.4.1** WHEN the database contains more than 100k findings THEN query response times degrade exponentially rather than linearly

**1.4.2** WHEN multiple report uploads accumulate historical data THEN the database grows without archival or partitioning strategy, impacting all queries

**1.4.3** WHEN indexes exist on composite keys THEN they are not optimized for the actual query patterns (filtering by report_type + lifecycle_state + risk_rating)

**1.4.4** WHEN the system scales to 150k-500k findings THEN H2 file-based database performance becomes a bottleneck compared to PostgreSQL with proper indexing

**1.4.5** WHEN querying historical reconciliation data THEN full table scans occur on `finding_observation`, `finding_event`, and `batch_presence` tables due to missing composite indexes

**1.4.6** WHEN accumulating data over multiple reporting cycles THEN no data retention policy exists to archive or partition old snapshots, leading to unbounded growth

---

### Expected Behavior (Correct)

#### 2.1 Enrichment and Reconciliation Performance

**2.1.1** WHEN a user uploads a report requiring CMDB enrichment THEN the enrichment and reconciliation process SHALL complete in under 3 minutes for reports up to 50k records

**2.1.2** WHEN processing report records against CMDB data THEN the system SHALL pre-load CMDB lookup indexes into memory or use batch queries to minimize database round-trips

**2.1.3** WHEN enriching a batch of report records THEN the system SHALL collect all unique target values and perform bulk lookups against each CMDB dataset once per chunk

**2.1.4** WHEN reconciling findings across imports THEN the system SHALL use batch INSERT/UPDATE operations and leverage database indexes on (report_type, uid, lifecycle_state)

**2.1.5** WHEN loading CMDB lookup data THEN the system SHALL cache normalized lookup values per enrichment run to avoid redundant queries for the same CMDB versions

#### 2.2 Dashboard and Monthly Graph Data Consistency

**2.2.1** WHEN a user views the dashboard summary statistics THEN the displayed totals SHALL exactly match the sum of corresponding monthly trend graph values for the same report section and filters

**2.2.2** WHEN aggregating findings by month THEN the aggregation logic SHALL apply identical filters, scope restrictions, and lifecycle state interpretations as the main dashboard query

**2.2.3** WHEN calculating historical trends THEN the query SHALL use the same `finding_observation` or `batch_presence` join logic as the current dashboard to ensure consistency

**2.2.4** WHEN user scope restrictions are applied THEN both dashboard aggregates and monthly graphs SHALL apply the scope filter through the same service layer method with identical SQL predicates

#### 2.3 Fast Page Loading Across All Tabs

**2.3.1** WHEN a user navigates to any tab (Dashboard, Data, Comments, Import History) THEN page load time SHALL be under 2 seconds for datasets up to 100k records

**2.3.2** WHEN loading the Data tab THEN the backend SHALL use DTO projection queries that fetch only the displayed columns without loading full entity graphs

**2.3.3** WHEN displaying finding lists THEN the system SHALL apply LIMIT/OFFSET at the database level and return only the requested page of results

**2.3.4** WHEN rendering dashboard charts THEN a single consolidated API call SHALL return all dashboard metrics in one response

**2.3.5** WHEN loading Comments tab THEN the system SHALL use a single query with appropriate JOINs or GROUP BY to fetch IP addresses, applications, AppTags, and aggregated counts

**2.3.6** WHEN querying findings with enrichment data THEN JPA fetch strategies SHALL be LAZY by default, with explicit JOIN FETCH only for required relationships in specific queries

#### 2.4 Scalability to 500k Records

**2.4.1** WHEN the database contains up to 500k findings THEN query response times SHALL remain under 3 seconds for filtered dashboard queries and under 1 second for paginated data queries

**2.4.2** WHEN multiple report uploads accumulate historical data THEN the system SHALL provide an archival mechanism to move snapshots older than 12 months to a separate archive table or database

**2.4.3** WHEN composite indexes are created THEN they SHALL match the most frequent query patterns: (report_type, lifecycle_state, risk_rating), (report_type, ip_address, application_name), and (batch_id, event_type)

**2.4.4** WHEN the system scales to 150k-500k findings THEN PostgreSQL SHALL be the target database with appropriate connection pooling (HikariCP), prepared statement caching, and query plan optimization

**2.4.5** WHEN querying historical reconciliation data THEN composite indexes on (finding_id, occurred_at) and (batch_id, event_type, occurred_at) SHALL enable efficient time-range queries

**2.4.6** WHEN data retention policies are enforced THEN snapshots older than the retention period SHALL be archived to cold storage tables or marked as read-only partitions, keeping the active working set under 100k records

---

### Unchanged Behavior (Regression Prevention)

#### 3.1 Data Integrity and Correctness

**3.1.1** WHEN performance optimizations are applied THEN the system SHALL CONTINUE TO produce identical reconciliation classifications (NEW, EXISTING_OPEN, REOPENED, MISSING_FROM_COMPLETE_SNAPSHOT) as before optimization

**3.1.2** WHEN dashboard queries are optimized THEN the system SHALL CONTINUE TO enforce user scope restrictions correctly, showing only findings for IP addresses and applications within the user's assigned scope

**3.1.3** WHEN batch operations are introduced THEN the system SHALL CONTINUE TO maintain transactional integrity, ensuring that failed enrichment or reconciliation runs do not leave partial data in an inconsistent state

**3.1.4** WHEN CMDB lookups are cached THEN the system SHALL CONTINUE TO use the correct CMDB version IDs pinned at enrichment-run creation time, never mixing data from different CMDB versions

#### 3.2 Functional Behavior

**3.2.1** WHEN findings are displayed in the Data tab THEN the system SHALL CONTINUE TO show all required columns (Type, Port, Risk Rating, Compliance Status, UID, Targets, IP Address, Tu_AppName, OwnedBy, AppTag, Remediation Date)

**3.2.2** WHEN users navigate between tabs THEN the system SHALL CONTINUE TO preserve selected filters (report section, risk rating, compliance status, environment, application, AppTag)

**3.2.3** WHEN comments or remediation actions are added THEN the system SHALL CONTINUE TO record the actor, timestamp, and audit trail without performance degradation

**3.2.4** WHEN Excel or PowerPoint exports are generated THEN the system SHALL CONTINUE TO include the correct Summary/Pivot, Data, and Comments sheets with accurate filtered data

#### 3.3 Import and Upload Workflow

**3.3.1** WHEN a report upload fails during enrichment THEN the system SHALL CONTINUE TO retain diagnostic logs, preserve the uploaded file, and not activate the failed import as the current snapshot

**3.3.2** WHEN large CSV or XLSX files are uploaded THEN the system SHALL CONTINUE TO use streaming/chunked parsing to avoid loading the entire file into memory

**3.3.3** WHEN duplicate UIDs are detected within a single import THEN the system SHALL CONTINUE TO flag identity resolution issues rather than silently merging records

**3.3.4** WHEN CMDB versions are activated THEN the system SHALL CONTINUE TO maintain immutable version history and preserve references to CMDB versions used in past enrichment runs

#### 3.4 Security and Access Control

**3.4.1** WHEN optimizing queries THEN the system SHALL CONTINUE TO apply role-based access control (ADMIN vs USER) and asset/application scope filtering at the service layer, never exposing unauthorized data

**3.4.2** WHEN introducing query caching THEN the system SHALL CONTINUE TO respect user-specific scope boundaries and not serve cached results across different user contexts

**3.4.3** WHEN batch operations process multiple findings THEN the system SHALL CONTINUE TO validate that the authenticated user has permission to view or modify each finding within their scope

---

## Impact Assessment

### Users Affected
- **ADMIN users:** Experience 25-minute wait times during report uploads, making weekly uploads impractical
- **USER users:** Cannot effectively navigate dashboards or data views when dataset exceeds 40k records
- **Executive stakeholders:** Cannot rely on dashboard metrics due to data inconsistencies between views

### Business Impact
- **Operational:** System cannot meet weekly reporting cadence if each upload takes 25 minutes
- **Decision-making:** Inconsistent dashboard data undermines trust in vulnerability metrics
- **Scalability:** System cannot scale to production data volumes (150k-500k findings)
- **Migration risk:** Moving to PostgreSQL without resolving underlying query patterns will not solve the problem

### Technical Debt
- Missing composite indexes on high-cardinality query paths
- N+1 query patterns in enrichment, dashboard, and comments workflows
- Lack of query result caching or materialized views for expensive aggregations
- No data archival or partitioning strategy for historical snapshots
- Inefficient JPA fetch strategies causing eager loading of unnecessary relationships

---

## Root Cause Analysis

### Primary Causes

1. **Enrichment N+1 Queries**
   - Each report record triggers individual CMDB lookups instead of batch queries
   - CMDB lookup indexes are rebuilt per chunk rather than once per run
   - No caching of CMDB data across chunks within the same enrichment run

2. **Missing Composite Indexes**
   - Queries filter by (report_type, lifecycle_state, risk_rating) but indexes exist only on individual columns
   - Historical queries on (finding_id, occurred_at) and (batch_id, event_type) lack composite indexes
   - Full table scans occur on large `finding_observation` and `batch_presence` tables

3. **Inefficient Query Patterns**
   - Dashboard queries fetch full entity graphs instead of aggregate projections
   - Data tab loads all findings before applying pagination
   - Comments tab performs N+1 queries for IP → Application → AppTag hierarchy

4. **Aggregation Inconsistency**
   - Dashboard and monthly graph queries use different SQL or service-layer filters
   - User scope restrictions applied at different query stages
   - Lifecycle state interpretation differs between current and historical views

5. **Lack of Scalability Architecture**
   - No archival strategy for old snapshots
   - Unbounded growth of `finding_observation`, `finding_event`, and `batch_presence` tables
   - H2 file-based database not optimized for large datasets

---

## References

- **PRD Section 14:** Performance, logging and observability requirements
- **ARCHITECTURE.md Section 6.1:** Database principles and query optimization guidance
- **ARCHITECTURE.md Section 10:** Dashboard/query architecture principles
- **EnrichmentService Implementation:** `vapt-management-web-service/src/main/java/com/company/vapt/enrichment/service/ReportToCmdbEnrichmentService.java`
- **Migration Files:** `vapt-management-web-service/src/main/resources/db/migration/V1__baseline.sql`, `V2__cmdb_normalized_lookup.sql`
