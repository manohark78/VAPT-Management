# VAPT Management — Current Handoff & Specification Implementation

Verified: 2026-11-22 (local Windows development environment; clean H2 test database)

## 1. Current Status

The application fully implements the **VAPT Data Extraction and Mapping Specification (`vapt_extraction_and_mapping_spec.md`)**. All 10 specification sections have been implemented, verified, and integrated into the backend and frontend.

- **Backend tests:** 15 test classes, **140 tests run, 0 failures, 0 errors**, 1 skipped (opt-in 100k scale test).
- **Frontend build:** TypeScript check passed (`tsc`), Vite 6.4.6 production build succeeded.

---

## 2. Implemented Specification Changes

### 2.1 CMDB Datasets & Database Schema Migrations (Flyway V11 & V12)
- Added `NETWORK` (Network Inventory) and `GCP` (GCP Inventory) to `cmdb_dataset` and `CmdbDatasetType` enum alongside `SERVER`, `APPLICATION_INVENTORY`, and `OWNER_EMAIL_MAPPING`.
- Created Flyway migration `V11__add_network_and_gcp_cmdb_datasets.sql` to register the new CMDB datasets.
- Created Flyway migration `V12__vapt_extraction_and_mapping_spec.sql`:
  - Added `network_version_id` and `gcp_version_id` foreign keys to `enrichment_run`.
  - Added `asset` (VARCHAR(50)) and `public_facing_application` (VARCHAR(255)) columns to `finding_observation`.
- `CmdbLookupProjection` indexes `Host`, `HostShortLabel`, `FQDN`, `IP Address`, `OwnedBy`, and `Application ID` for SERVER, Network, and GCP inventories.
- `CmdbVersionSnapshot` and `CmdbVersionSnapshotService` now capture and validate versions for all 5 CMDB datasets.

### 2.2 Source Column Extraction (Section 2 & 10)
- General VA report datasets (`INTERNAL_VA_BRINQA`, `GCP_VA_REPORT`, `WIZ`, `VERIZON_26_NETWORK_PT`, `PT_VERIZON_GCP`):
  - Extracted 12 canonical fields: `Display name` (and `Display Name`), `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets`.
  - **`Severity` column is excluded** from the final processed outputs and exports for these 5 datasets.
- AppSec Findings PT (`APPSEC_FINDINGS_PT`):
  - Extracted 6 canonical fields: `Finding ID`, `Record Id`, `Primary Owner`, `Title`, `Severity`, `Detailed Finding Description`.

### 2.3 Hostname Normalization & Matching (Section 4)
- Created `HostnameMatcher` (`com.company.vapt.enrichment.service`):
  - Trims whitespace, converts to lowercase for case-insensitive matching, strips trailing DNS dots (`.` e.g. `server01.company.com.` -> `server01.company.com`).
  - Supports short hostnames (`server01`) and FQDNs (`server01.company.com`).
  - Implements exact match on Host and FQDN.
  - Implements unambiguous short-to-FQDN (`HostShortLabel`) and FQDN-to-short middle-label fallback (`CONFIGURED_FQDN_TO_HOST`).
  - Never mutates the original source target string; stores normalized keys strictly for lookups.

### 2.4 Internal VA Brinqa Independent 3-Inventory Mapping & Asset Classification (Section 5)
- In `ReportToCmdbEnrichmentService.resolveInternalVa()`:
  - Performs independent lookups against SERVER, Network, and GCP inventories (no priority/fallback chain).
  - Determines `Asset` classification:
    - Match in SERVER Inventory -> `Server`
    - Match in Network Inventory -> `Network`
    - Match in GCP Inventory -> `GCP/Cloud`
    - No match or multiple conflicting inventory matches -> `Unidentified`
  - Populates inventory attributes: `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, and `Application ID`.
  - Resolves `OwnedBy` -> `TuHeadCount EE & CWR.Preferred Name` -> `Email`, `CM4`, `CM5`, `CM6`.
  - Resolves `Application ID` -> `Application Inventory.ApplicationId` -> `Plan Application Owner 1`, `Plan Application Owner 2`.
  - Any unmapped or missing field defaults to literal `"Unidentified"`.

### 2.5 Single-Inventory Mapping for Other Vulnerability Reports (Section 6)
- In `ReportToCmdbEnrichmentService.resolveSingleInventory()`:
  - `VERIZON_26_NETWORK_PT` matches **exclusively** against Network Inventory — no SERVER fallback.
  - `PT_VERIZON_GCP`, `WIZ`, and `GCP_VA_REPORT` match **exclusively** against GCP Inventory — no SERVER fallback.
  - If the required inventory is not configured, the enrichment run fails with `CMDB_VERSION_MISSING`; targets are never matched against SERVER as a substitute.
  - Populates inventory attributes, employee ownerEmailMapping, and application inventory owners.
  - No `Asset` column is emitted for these reports.
- `CmdbVersionSnapshot.missingFor()` updated to enforce strict single-inventory requirements:
  - `VERIZON_26_NETWORK_PT` requires Network Inventory (no SERVER bypass).
  - All GCP-type reports require GCP Inventory (no SERVER bypass).
- `EnrichmentController.runDto()` now exposes `networkVersionId` and `gcpVersionId` alongside `serverVersionId` in the API response.

### 2.6 AppSec Findings PT Mapping (Section 7)
- AppSec Findings PT now participates in CMDB enrichment:
  - Maps `Primary Owner` directly against `TuHeadCount EE & CWR.Preferred Name`.
  - On match, retrieves `Email`, `CM4`, `CM5`, `CM6`.
  - If unmapped, blank, or ambiguous, sets `Email`, `CM4`, `CM5`, and `CM6` to `"Unidentified"`.
  - Preserves original `Primary Owner`.
  - No asset or application inventory lookups are run.
  - Reconciliation stage is safely skipped for AppSec because Finding ID reconciliation is decoupled from host UID reconciliation.

### 2.7 AppTags / Findings Label Derivation (Section 8)
- Created `AppTagDerivation` (`com.company.vapt.ingestion.service`):
  - 1. If `Display name` does not contain `:`, returns text before the 3rd space.
  - 2. If starts with `CVE-`, returns text after `:` up to the 3rd space.
  - 3. If contains `Microsoft CVE-`, returns `Microsoft`.
  - 4. If contains `CVE`, returns text before `:`.
  - 5. Otherwise returns `Others`.
- For Internal VA, column is named `AppTags/Findings`.
- For other vulnerability reports, column is named `AppTags`.

### 2.8 Final Output Export Column Order (Section 9)
- Updated `ReportExportService.writeExcel()` with section-specific column structures:
  - **Internal VA Brinqa (26 columns):**
    `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `Targets`, `IP Address`, `Results`, `UID`, `Asset`, `Environment`, `Tu_AppName`, `AppTags/Findings`, `OwnedBy`, `Email`, `CM4`, `CM5`, `CM6`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `Public Facing Application`, `Application ID`, `Plan Application Owner 1`, `Plan Application Owner 2`
  - **General Reports (GCP VA, WIZ VA, Verizon Network PT, Verizon GCP PT) (25 columns):**
    `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `Targets`, `IP Address`, `Results`, `UID`, `Environment`, `Tu_AppName`, `AppTags`, `OwnedBy`, `Email`, `CM4`, `CM5`, `CM6`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `Public Facing Application`, `Application ID`, `Plan Application Owner 1`, `Plan Application Owner 2`
  - **AppSec Findings PT (10 columns):**
    `Finding ID`, `Record Id`, `Primary Owner`, `Email`, `Title`, `Severity`, `Detailed Finding Description`, `CM4`, `CM5`, `CM6`
  - All unmapped fields consistently fallback to `"Unidentified"`.

### 2.9 Frontend UI Enhancements
- **Sidebar Navigation:**
  - Group headers bolded: `Executive Summary`, `Vulnerability Assessment (VA)`, `Penetration Testing (PT)`, `CMDB`, `User & Scope Management`.
  - `CMDB` section simplified to show a single unified `CMDB` item leading directly to the CMDB Management page.
- **CMDB Management Page:**
  - Expanded dataset management grid to display all 5 CMDB datasets side-by-side: `ApplicationInventory`, `TuHeadCount EE & CWR`, `SERVER Inventory`, `Network Inventory`, and `GCP Inventory`.
  - Each card supports file selection (CSV/XLS/XLSX), active version inspection, and diagnostic profiles.

---

## 3. Verification Commands & Results

### Backend Verification
From `backend`:
```powershell
.\mvnw.cmd '-Dmaven.repo.local=../.m2/repository' test '-DargLine=-javaagent:../.m2/repository/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar'
```
**Result:** `[INFO] Tests run: 140, Failures: 0, Errors: 0, Skipped: 1` — **BUILD SUCCESS**.

### Frontend Verification
From `frontend`:
```powershell
npm.cmd run build
```
**Result:** TypeScript compile passed, Vite built dist bundle, assets synced to `backend/src/main/resources/static/`.

---

## 4. Key Files Modified / Created

| File | Change Summary |
|---|---|
| `V11__add_network_and_gcp_cmdb_datasets.sql` | Migration adding `NETWORK` and `GCP` datasets |
| `V12__vapt_extraction_and_mapping_spec.sql` | Migration adding `network_version_id`, `gcp_version_id`, `asset`, `public_facing_application` |
| `HostnameMatcher.java` | Section 4 hostname normalization & matching utility |
| `AppTagDerivation.java` | Section 8 AppTags decision logic utility |
| `ReportFileParser.java` | Canonical field extraction, AppTag derivation wiring, case preservation |
| `CmdbLookupNormalizer.java` | Integrated `HostnameMatcher.normalize` for Host/FQDN/ShortLabel |
| `CmdbLookupProjection.java` | Indexes Host, HostShortLabel, FQDN, IP Address, OwnedBy, Application ID |
| `CmdbLookupResolver.java` | Exact + unambiguous label matching with match method output |
| `CmdbVersionSnapshot.java` & `Service` | Tracks all 5 dataset versions; strict single-inventory completeness — no SERVER fallback for GCP/Network reports |
| `ReportToCmdbEnrichmentService.java` | Complete rewrite implementing independent 3-inventory Internal VA lookup, strict single-inventory lookups (no SERVER fallback), AppSec ownerEmailMapping lookup, and `"Unidentified"` defaults |
| `EnrichmentController.java` | Exposes `networkVersionId` and `gcpVersionId` in run DTO API response |
| `ReportToCmdbEnrichmentIntegrationTest.java` | Updated all tests that test GCP/WIZ/Network PT reports to seed the correct (GCP/Network) inventory instead of SERVER; assertions updated to match spec-correct version IDs |
| `ImportControllerIntegrationTest.java` | `@BeforeEach` now seeds all 5 CMDB datasets (SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, APPLICATION_INVENTORY) so upload tests pass for all section types |
| `FindingObservation.java` | Added `asset` and `publicFacingApplication` fields |
| `FindingRowDto.java` | Added `asset` and `publicFacingApplication` fields to DTO |
| `FindingReconciliationWorker.java` | Extracts `asset` and `publicFacingApplication` from enriched payload |
| `ReportIngestionService.java` | AppSec enrichment enabled; reconciliation stage skipped cleanly |
| `ReportExportService.java` | Implements exact Section 9 export column schemas (26, 25, and 10 columns) |
| `Shell.tsx` | Bold group headers; unified CMDB sidebar entry |
| `CmdbManagementPage.tsx` | 5-dataset upload and versioning cards |
# Phase Dashboard — Implementation Status (2026-11-23)

The report dashboards now use Apache ECharts through `echarts-for-react` and the existing scoped report data APIs. Internal VA renders eight graph cards; the other VA/PT reports render seven; AppSec renders Report Reconciliation and Severity only. Filters, horizontal and stacked charts, donut legends, responsive card layouts, and one-minute SLA refresh are implemented. The dashboard uses persisted enriched observations and preserves source `Reintroduced date` values.

Historical reconciliation is served by `GET /api/reports/sections/{sectionId}/dashboard/reconciliation`. The backend limits versions to committed imports from that section, enforces chronological/distinct selection, calculates comparisons from scope-filtered observations, uses UID for VA/PT and Finding ID for AppSec, and returns Resolved as unavailable unless the newer committed version has `completeSnapshot=true`. Version trend counts are scope-filtered. AppSec severity is aggregated from the active section snapshot; Record Id is displayed only as a secondary reference.

SLA dashboard classifications use `First found (UTC)` and the risk-rating thresholds in `dashboard.md`; missing/unrecognized timestamps or ratings remain unclassified. Derived dashboard SLA does not overwrite source Compliance Status. AppSec remains outside VA/PT SLA charts.

Verification on 2026-11-23:
- Backend: 142 tests, 0 failures, 0 errors, 1 skipped; Maven `BUILD SUCCESS`.
- Frontend: TypeScript compilation and Vite production build succeeded; backend static asset synchronization completed. Vite reports a 1.26 MB main JavaScript chunk (414 KB gzip), above its 500 KB warning threshold.
- Manual organizational UAT has not been performed.

## Comments Pivot and Data Drill-Down — Implementation Status (2026-11-23)

Implemented the existing Comments-tab pivot and Data-tab drill-down using persisted `FindingObservation` data. The server aggregates counts in the database by the existing AppTag/Finding grouping key and distinct finding identity; VA/PT uses `Risk Rating`, while AppSec uses its `Severity` field and Finding ID identity. Drill-down filters, allowlisted sort fields, and pagination are applied by backend queries, with matching count filters and scope checks. The existing Data tab displays the finalized dataset columns, supports horizontal scrolling and wrapped values, and synchronizes section, tab, filters, and sorting with the URL.

Finding remediation is stored per finding identity and report section. The Data view allows the three supported status values (`FALSE_POSITIVE_RAISED`, `FALSE_POSITIVE_APPROVED`, `REMEDIATED`) and stores `REMEDIATION_DATE` separately. AppSec data access remains ADMIN-only under the existing policy because user scope for AppSec has not been defined. AppSec Comments remains unavailable under the existing unresolved Comments policy. Migration `V13__standardize_finding_remediation_statuses.sql` standardizes persisted remediation values; applied migrations V1–V12 were not changed.

Verification on 2026-11-23:
- Backend: `clean test` completed successfully; 144 tests, 0 failures, 0 errors, 1 skipped.
- Frontend: `npm.cmd run build` completed successfully, including TypeScript compilation, Vite production bundle, and backend static asset synchronization. Vite reports the main JavaScript chunk at 1,266.36 kB (415.65 kB gzip), above its 500 kB warning threshold.
- Manual organizational UAT has not been performed. Large-dataset behavior is database-side with bounded-page rendering; no separate browser-based UAT or production-scale test was run for this change.

Remaining policy limitation: the product has not defined USER permissions/scope for AppSec data or AppSec Comments grouping/workflow. Access remains restricted as described above until those rules are approved.

## Report Import Enrichment Failure Investigation (2026-11-23)

The supplied console log shows ENRICHING failures for Internal VA batch `0f5b5c5f-4e7e-4518-b908-29f7f682c1d4` (correlation `48847fc5-7910-4345-9e62-b7b97bcf543f`), GCP VA batch `c643ad53-90a6-4151-ad38-600e41be569a` (correlation `15a3d816-3bc9-40f4-9496-a5a640ae4377`), and WIZ batch `b0e1f7f9-a3b3-4561-9d0c-c37fc9016007` (correlation `7e965b39-a615-4824-882e-5da76ff4f55b`). An earlier Internal VA batch also failed at ENRICHING. The historical log does not contain the original exception, diagnostic code, pinned CMDB version IDs, or per-batch missing dependency; it is therefore not possible to prove which exact CMDB dataset was absent for each historical batch.

The code path shows that a missing or non-READY required active CMDB version fails the run before row matching starts. The prior Internal VA readiness check only reported an inventory dependency missing when **all three** of SERVER, Network, and GCP were missing. It now checks each required inventory independently. GCP VA/WIZ continue to require GCP Inventory; no SERVER fallback or mapping changes were introduced. The affected CMDB lookup requirements remain validated against active `READY` versions captured by the enrichment run.

Failure logs now include report section, batch/run ID, failed stage, diagnostic code, safe dependency names, exception/root exception types where present, and correlation ID; uploaded report cell contents and exception messages are not logged. Failed report processing returns HTTP 422 with the persisted `FAILED` batch and diagnostic envelope. The API duration metric therefore records `CLIENT_ERROR` instead of `SUCCESS`, and the upload UI displays the final status, batch ID, safe failure message, and correlation ID.

Regression coverage verifies missing GCP causes explicit failures for Internal VA, GCP VA, and WIZ, then verifies those report types import and commit sequentially once a valid GCP version is activated. Tests assert that the correct active versions are pinned and that the failure log contains dependency and correlation data without report cell values.

Verification on 2026-11-23:
- Backend clean suite: 147 tests, 0 failures, 0 errors, 1 skipped; Maven `BUILD SUCCESS`.
- Frontend `npm.cmd run build`: TypeScript and production build succeeded; Vite reports a 1,266.71 kB JavaScript chunk (415.79 kB gzip), above the 500 kB advisory threshold.
- Sequential import verification used temporary H2 and test CMDB fixtures; the actual historical report and CMDB files were not reprocessed. Review the failed batches in the development database and confirm/activate the required current reference versions before retrying business imports.

## Current implementation handoff — 2026-11-29

The newer status is recorded in `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md`; those files supersede this document's older verification claims for the current working tree. Phase 8 has started with a PowerShell API latency probe and a read-only PostgreSQL table/index footprint and `EXPLAIN` script. The probe's PowerShell parser check and `git diff --check` passed, but it has not been run against an application or dataset. No Phase 8 performance numbers are verified. Maven, PostgreSQL measurements, scale runs and Phase 6/7 database acceptance remain pending. See `backend/scripts/performance/README.md` for safe invocation and limitations.

## Phase 9 handoff — 2026-11-29

The README now uses direct Maven commands and current Node/Java prerequisites. `SECOND-LAPTOP-SETUP.md` documents fresh-clone setup and coordinated H2/PostgreSQL plus upload backup/restore procedures. Root ignore rules cover local PostgreSQL data and common dump files. These procedures have not been exercised; no fresh-clone build or restore result is claimed. Continue recording verified status in `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md`.



# VAPT Management — Current Handoff & Specification Implementation

Verified: 2026-11-22 (local Windows development environment; clean H2 test database)

## 1. Current Status

The application fully implements the **VAPT Data Extraction and Mapping Specification (`vapt_extraction_and_mapping_spec.md`)**. All 10 specification sections have been implemented, verified, and integrated into the backend and frontend.

- **Backend tests:** 15 test classes, **140 tests run, 0 failures, 0 errors**, 1 skipped (opt-in 100k scale test).
- **Frontend build:** TypeScript check passed (`tsc`), Vite 6.4.6 production build succeeded.

---

## 2. Implemented Specification Changes

### 2.1 CMDB Datasets & Database Schema Migrations (Flyway V11 & V12)
- Added `NETWORK` (Network Inventory) and `GCP` (GCP Inventory) to `cmdb_dataset` and `CmdbDatasetType` enum alongside `SERVER`, `APPLICATION_INVENTORY`, and `OWNER_EMAIL_MAPPING`.
- Created Flyway migration `V11__add_network_and_gcp_cmdb_datasets.sql` to register the new CMDB datasets.
- Created Flyway migration `V12__vapt_extraction_and_mapping_spec.sql`:
  - Added `network_version_id` and `gcp_version_id` foreign keys to `enrichment_run`.
  - Added `asset` (VARCHAR(50)) and `public_facing_application` (VARCHAR(255)) columns to `finding_observation`.
- `CmdbLookupProjection` indexes `Host`, `HostShortLabel`, `FQDN`, `IP Address`, `OwnedBy`, and `Application ID` for SERVER, Network, and GCP inventories.
- `CmdbVersionSnapshot` and `CmdbVersionSnapshotService` now capture and validate versions for all 5 CMDB datasets.

### 2.2 Source Column Extraction (Section 2 & 10)
- General VA report datasets (`INTERNAL_VA_BRINQA`, `GCP_VA_REPORT`, `WIZ`, `VERIZON_26_NETWORK_PT`, `PT_VERIZON_GCP`):
  - Extracted 12 canonical fields: `Display name` (and `Display Name`), `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets`.
  - **`Severity` column is excluded** from the final processed outputs and exports for these 5 datasets.
- AppSec Findings PT (`APPSEC_FINDINGS_PT`):
  - Extracted 6 canonical fields: `Finding ID`, `Record Id`, `Primary Owner`, `Title`, `Severity`, `Detailed Finding Description`.

### 2.3 Hostname Normalization & Matching (Section 4)
- Created `HostnameMatcher` (`com.company.vapt.enrichment.service`):
  - Trims whitespace, converts to lowercase for case-insensitive matching, strips trailing DNS dots (`.` e.g. `server01.company.com.` -> `server01.company.com`).
  - Supports short hostnames (`server01`) and FQDNs (`server01.company.com`).
  - Implements exact match on Host and FQDN.
  - Implements unambiguous short-to-FQDN (`HostShortLabel`) and FQDN-to-short middle-label fallback (`CONFIGURED_FQDN_TO_HOST`).
  - Never mutates the original source target string; stores normalized keys strictly for lookups.

### 2.4 Internal VA Brinqa Independent 3-Inventory Mapping & Asset Classification (Section 5)
- In `ReportToCmdbEnrichmentService.resolveInternalVa()`:
  - Performs independent lookups against SERVER, Network, and GCP inventories (no priority/fallback chain).
  - Determines `Asset` classification:
    - Match in SERVER Inventory -> `Server`
    - Match in Network Inventory -> `Network`
    - Match in GCP Inventory -> `GCP/Cloud`
    - No match or multiple conflicting inventory matches -> `Unidentified`
  - Populates inventory attributes: `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, and `Application ID`.
  - Resolves `OwnedBy` -> `TuHeadCount EE & CWR.Preferred Name` -> `Email`, `CM4`, `CM5`, `CM6`.
  - Resolves `Application ID` -> `Application Inventory.ApplicationId` -> `Plan Application Owner 1`, `Plan Application Owner 2`.
  - Any unmapped or missing field defaults to literal `"Unidentified"`.

### 2.5 Single-Inventory Mapping for Other Vulnerability Reports (Section 6)
- In `ReportToCmdbEnrichmentService.resolveSingleInventory()`:
  - `VERIZON_26_NETWORK_PT` matches **exclusively** against Network Inventory — no SERVER fallback.
  - `PT_VERIZON_GCP`, `WIZ`, and `GCP_VA_REPORT` match **exclusively** against GCP Inventory — no SERVER fallback.
  - If the required inventory is not configured, the enrichment run fails with `CMDB_VERSION_MISSING`; targets are never matched against SERVER as a substitute.
  - Populates inventory attributes, employee ownerEmailMapping, and application inventory owners.
  - No `Asset` column is emitted for these reports.
- `CmdbVersionSnapshot.missingFor()` updated to enforce strict single-inventory requirements:
  - `VERIZON_26_NETWORK_PT` requires Network Inventory (no SERVER bypass).
  - All GCP-type reports require GCP Inventory (no SERVER bypass).
- `EnrichmentController.runDto()` now exposes `networkVersionId` and `gcpVersionId` alongside `serverVersionId` in the API response.

### 2.6 AppSec Findings PT Mapping (Section 7)
- AppSec Findings PT now participates in CMDB enrichment:
  - Maps `Primary Owner` directly against `TuHeadCount EE & CWR.Preferred Name`.
  - On match, retrieves `Email`, `CM4`, `CM5`, `CM6`.
  - If unmapped, blank, or ambiguous, sets `Email`, `CM4`, `CM5`, and `CM6` to `"Unidentified"`.
  - Preserves original `Primary Owner`.
  - No asset or application inventory lookups are run.
  - Reconciliation stage is safely skipped for AppSec because Finding ID reconciliation is decoupled from host UID reconciliation.

### 2.7 AppTags / Findings Label Derivation (Section 8)
- Created `AppTagDerivation` (`com.company.vapt.ingestion.service`):
  - 1. If `Display name` does not contain `:`, returns text before the 3rd space.
  - 2. If starts with `CVE-`, returns text after `:` up to the 3rd space.
  - 3. If contains `Microsoft CVE-`, returns `Microsoft`.
  - 4. If contains `CVE`, returns text before `:`.
  - 5. Otherwise returns `Others`.
- For Internal VA, column is named `AppTags/Findings`.
- For other vulnerability reports, column is named `AppTags`.

### 2.8 Final Output Export Column Order (Section 9)
- Updated `ReportExportService.writeExcel()` with section-specific column structures:
  - **Internal VA Brinqa (26 columns):**
    `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `Targets`, `IP Address`, `Results`, `UID`, `Asset`, `Environment`, `Tu_AppName`, `AppTags/Findings`, `OwnedBy`, `Email`, `CM4`, `CM5`, `CM6`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `Public Facing Application`, `Application ID`, `Plan Application Owner 1`, `Plan Application Owner 2`
  - **General Reports (GCP VA, WIZ VA, Verizon Network PT, Verizon GCP PT) (25 columns):**
    `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `Targets`, `IP Address`, `Results`, `UID`, `Environment`, `Tu_AppName`, `AppTags`, `OwnedBy`, `Email`, `CM4`, `CM5`, `CM6`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `Public Facing Application`, `Application ID`, `Plan Application Owner 1`, `Plan Application Owner 2`
  - **AppSec Findings PT (10 columns):**
    `Finding ID`, `Record Id`, `Primary Owner`, `Email`, `Title`, `Severity`, `Detailed Finding Description`, `CM4`, `CM5`, `CM6`
  - All unmapped fields consistently fallback to `"Unidentified"`.

### 2.9 Frontend UI Enhancements
- **Sidebar Navigation:**
  - Group headers bolded: `Executive Summary`, `Vulnerability Assessment (VA)`, `Penetration Testing (PT)`, `CMDB`, `User & Scope Management`.
  - `CMDB` section simplified to show a single unified `CMDB` item leading directly to the CMDB Management page.
- **CMDB Management Page:**
  - Expanded dataset management grid to display all 5 CMDB datasets side-by-side: `ApplicationInventory`, `TuHeadCount EE & CWR`, `SERVER Inventory`, `Network Inventory`, and `GCP Inventory`.
  - Each card supports file selection (CSV/XLS/XLSX), active version inspection, and diagnostic profiles.

---

## 3. Verification Commands & Results

### Backend Verification
From `backend`:
```powershell
.\mvnw.cmd '-Dmaven.repo.local=../.m2/repository' test '-DargLine=-javaagent:../.m2/repository/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar'
```
**Result:** `[INFO] Tests run: 140, Failures: 0, Errors: 0, Skipped: 1` — **BUILD SUCCESS**.

### Frontend Verification
From `frontend`:
```powershell
npm.cmd run build
```
**Result:** TypeScript compile passed, Vite built dist bundle, assets synced to `backend/src/main/resources/static/`.

---

## 4. Key Files Modified / Created

| File | Change Summary |
|---|---|
| `V11__add_network_and_gcp_cmdb_datasets.sql` | Migration adding `NETWORK` and `GCP` datasets |
| `V12__vapt_extraction_and_mapping_spec.sql` | Migration adding `network_version_id`, `gcp_version_id`, `asset`, `public_facing_application` |
| `HostnameMatcher.java` | Section 4 hostname normalization & matching utility |
| `AppTagDerivation.java` | Section 8 AppTags decision logic utility |
| `ReportFileParser.java` | Canonical field extraction, AppTag derivation wiring, case preservation |
| `CmdbLookupNormalizer.java` | Integrated `HostnameMatcher.normalize` for Host/FQDN/ShortLabel |
| `CmdbLookupProjection.java` | Indexes Host, HostShortLabel, FQDN, IP Address, OwnedBy, Application ID |
| `CmdbLookupResolver.java` | Exact + unambiguous label matching with match method output |
| `CmdbVersionSnapshot.java` & `Service` | Tracks all 5 dataset versions; strict single-inventory completeness — no SERVER fallback for GCP/Network reports |
| `ReportToCmdbEnrichmentService.java` | Complete rewrite implementing independent 3-inventory Internal VA lookup, strict single-inventory lookups (no SERVER fallback), AppSec ownerEmailMapping lookup, and `"Unidentified"` defaults |
| `EnrichmentController.java` | Exposes `networkVersionId` and `gcpVersionId` in run DTO API response |
| `ReportToCmdbEnrichmentIntegrationTest.java` | Updated all tests that test GCP/WIZ/Network PT reports to seed the correct (GCP/Network) inventory instead of SERVER; assertions updated to match spec-correct version IDs |
| `ImportControllerIntegrationTest.java` | `@BeforeEach` now seeds all 5 CMDB datasets (SERVER, NETWORK, GCP, OWNER_EMAIL_MAPPING, APPLICATION_INVENTORY) so upload tests pass for all section types |
| `FindingObservation.java` | Added `asset` and `publicFacingApplication` fields |
| `FindingRowDto.java` | Added `asset` and `publicFacingApplication` fields to DTO |
| `FindingReconciliationWorker.java` | Extracts `asset` and `publicFacingApplication` from enriched payload |
| `ReportIngestionService.java` | AppSec enrichment enabled; reconciliation stage skipped cleanly |
| `ReportExportService.java` | Implements exact Section 9 export column schemas (26, 25, and 10 columns) |
| `Shell.tsx` | Bold group headers; unified CMDB sidebar entry |
| `CmdbManagementPage.tsx` | 5-dataset upload and versioning cards |
# Phase Dashboard — Implementation Status (2026-11-23)

The report dashboards now use Apache ECharts through `echarts-for-react` and the existing scoped report data APIs. Internal VA renders eight graph cards; the other VA/PT reports render seven; AppSec renders Report Reconciliation and Severity only. Filters, horizontal and stacked charts, donut legends, responsive card layouts, and one-minute SLA refresh are implemented. The dashboard uses persisted enriched observations and preserves source `Reintroduced date` values.

Historical reconciliation is served by `GET /api/reports/sections/{sectionId}/dashboard/reconciliation`. The backend limits versions to committed imports from that section, enforces chronological/distinct selection, calculates comparisons from scope-filtered observations, uses UID for VA/PT and Finding ID for AppSec, and returns Resolved as unavailable unless the newer committed version has `completeSnapshot=true`. Version trend counts are scope-filtered. AppSec severity is aggregated from the active section snapshot; Record Id is displayed only as a secondary reference.

SLA dashboard classifications use `First found (UTC)` and the risk-rating thresholds in `dashboard.md`; missing/unrecognized timestamps or ratings remain unclassified. Derived dashboard SLA does not overwrite source Compliance Status. AppSec remains outside VA/PT SLA charts.

Verification on 2026-11-23:
- Backend: 142 tests, 0 failures, 0 errors, 1 skipped; Maven `BUILD SUCCESS`.
- Frontend: TypeScript compilation and Vite production build succeeded; backend static asset synchronization completed. Vite reports a 1.26 MB main JavaScript chunk (414 KB gzip), above its 500 KB warning threshold.
- Manual organizational UAT has not been performed.

## Comments Pivot and Data Drill-Down — Implementation Status (2026-11-23)

Implemented the existing Comments-tab pivot and Data-tab drill-down using persisted `FindingObservation` data. The server aggregates counts in the database by the existing AppTag/Finding grouping key and distinct finding identity; VA/PT uses `Risk Rating`, while AppSec uses its `Severity` field and Finding ID identity. Drill-down filters, allowlisted sort fields, and pagination are applied by backend queries, with matching count filters and scope checks. The existing Data tab displays the finalized dataset columns, supports horizontal scrolling and wrapped values, and synchronizes section, tab, filters, and sorting with the URL.

Finding remediation is stored per finding identity and report section. The Data view allows the three supported status values (`FALSE_POSITIVE_RAISED`, `FALSE_POSITIVE_APPROVED`, `REMEDIATED`) and stores `REMEDIATION_DATE` separately. AppSec data access remains ADMIN-only under the existing policy because user scope for AppSec has not been defined. AppSec Comments remains unavailable under the existing unresolved Comments policy. Migration `V13__standardize_finding_remediation_statuses.sql` standardizes persisted remediation values; applied migrations V1–V12 were not changed.

Verification on 2026-11-23:
- Backend: `clean test` completed successfully; 144 tests, 0 failures, 0 errors, 1 skipped.
- Frontend: `npm.cmd run build` completed successfully, including TypeScript compilation, Vite production bundle, and backend static asset synchronization. Vite reports the main JavaScript chunk at 1,266.36 kB (415.65 kB gzip), above its 500 kB warning threshold.
- Manual organizational UAT has not been performed. Large-dataset behavior is database-side with bounded-page rendering; no separate browser-based UAT or production-scale test was run for this change.

Remaining policy limitation: the product has not defined USER permissions/scope for AppSec data or AppSec Comments grouping/workflow. Access remains restricted as described above until those rules are approved.

## Report Import Enrichment Failure Investigation (2026-11-23)

The supplied console log shows ENRICHING failures for Internal VA batch `0f5b5c5f-4e7e-4518-b908-29f7f682c1d4` (correlation `48847fc5-7910-4345-9e62-b7b97bcf543f`), GCP VA batch `c643ad53-90a6-4151-ad38-600e41be569a` (correlation `15a3d816-3bc9-40f4-9496-a5a640ae4377`), and WIZ batch `b0e1f7f9-a3b3-4561-9d0c-c37fc9016007` (correlation `7e965b39-a615-4824-882e-5da76ff4f55b`). An earlier Internal VA batch also failed at ENRICHING. The historical log does not contain the original exception, diagnostic code, pinned CMDB version IDs, or per-batch missing dependency; it is therefore not possible to prove which exact CMDB dataset was absent for each historical batch.

The code path shows that a missing or non-READY required active CMDB version fails the run before row matching starts. The prior Internal VA readiness check only reported an inventory dependency missing when **all three** of SERVER, Network, and GCP were missing. It now checks each required inventory independently. GCP VA/WIZ continue to require GCP Inventory; no SERVER fallback or mapping changes were introduced. The affected CMDB lookup requirements remain validated against active `READY` versions captured by the enrichment run.

Failure logs now include report section, batch/run ID, failed stage, diagnostic code, safe dependency names, exception/root exception types where present, and correlation ID; uploaded report cell contents and exception messages are not logged. Failed report processing returns HTTP 422 with the persisted `FAILED` batch and diagnostic envelope. The API duration metric therefore records `CLIENT_ERROR` instead of `SUCCESS`, and the upload UI displays the final status, batch ID, safe failure message, and correlation ID.

Regression coverage verifies missing GCP causes explicit failures for Internal VA, GCP VA, and WIZ, then verifies those report types import and commit sequentially once a valid GCP version is activated. Tests assert that the correct active versions are pinned and that the failure log contains dependency and correlation data without report cell values.

Verification on 2026-11-23:
- Backend clean suite: 147 tests, 0 failures, 0 errors, 1 skipped; Maven `BUILD SUCCESS`.
- Frontend `npm.cmd run build`: TypeScript and production build succeeded; Vite reports a 1,266.71 kB JavaScript chunk (415.79 kB gzip), above the 500 kB advisory threshold.
- Sequential import verification used temporary H2 and test CMDB fixtures; the actual historical report and CMDB files were not reprocessed. Review the failed batches in the development database and confirm/activate the required current reference versions before retrying business imports.

## Current implementation handoff — 2026-11-29

The newer status is recorded in `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md`; those files supersede this document's older verification claims for the current working tree. Phase 8 has started with a PowerShell API latency probe and a read-only PostgreSQL table/index footprint and `EXPLAIN` script. The probe's PowerShell parser check and `git diff --check` passed, but it has not been run against an application or dataset. No Phase 8 performance numbers are verified. Maven, PostgreSQL measurements, scale runs and Phase 6/7 database acceptance remain pending. See `backend/scripts/performance/README.md` for safe invocation and limitations.

## Phase 9 handoff — 2026-11-29

The README now uses direct Maven commands and current Node/Java prerequisites. `SECOND-LAPTOP-SETUP.md` documents fresh-clone setup and coordinated H2/PostgreSQL plus upload backup/restore procedures. Root ignore rules cover local PostgreSQL data and common dump files. These procedures have not been exercised; no fresh-clone build or restore result is claimed. Continue recording verified status in `IMPLEMENTATION-PROGRESS.md` and `BASELINE-STATUS.md`.



Complete Remaining VAPT Implementation

Complete the remaining work in this order.

PHASE 2 — Backend Completion

1. Complete all remaining read-side migrations to the six report-specific tables:
   
   - Finding Workspace (Comments, Data, Finding History).
   - Comments and revision history.
   - Remediation and RCA history.
   - Dashboards and KPI queries.
   - Four-snapshot comparison and all six metrics: New, Carried, Returned, Resolved, Awaiting Review, Reopened.
   - Changed-fields view and field history.
   - Import History, batch details and stage timeline.
   - Excel and PowerPoint exports.

2. Complete CMDB and enrichment read integration using:
   
   - "asset_inventory"
   - "application_inventory"
   - "owner_email_mapping"
   - "cmdb_import_batch"

3. Remove remaining active dependencies on retired shared persistence:
   
   - "finding", "finding_observation", "report_import_record".
   - "report_section", shared import/file tables.
   - Legacy comment, event and workflow tables.
   - Legacy CMDB dataset/version/record and lookup infrastructure.
   - Obsolete repositories, entities and native SQL.

4. Verify all API responses, permissions, report isolation and existing feature behavior.

5. Verify the approved single portable "V1__baseline.sql" migration and Hibernate "ddl-auto=validate". Do not split or modify V1 without approval.

6. Run backend compilation, fresh H2 startup, Hibernate validation and backend tests. Fix failures before completion.

Stop and report Phase 2 results for approval.

PHASE 3 — Frontend Completion

1. Update all frontend routes, API calls, navigation, labels and tests to the six canonical report types:
   
   "internal_va", "gcp_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt", "appsec_findings_pt".

2. Use the corresponding kebab-case routes:
   "/api/reports/{reportType}/..."

3. Update all report pages to work with the new backend APIs:
   
   - Executive Dashboard.
   - Report Dashboard.
   - Comments.
   - Data.
   - Import History.
   - Reconciliation.
   - Finding History and RCA.
   - Exports.

4. Implement exactly five CMDB cards:
   
   - Server
   - Network
   - GCP
   - Application Inventory
   - Owner Email Mapping

5. Display upload diagnostics including sheet, header row, data range, accepted/rejected rows and missing/ignored columns.

6. Preserve the existing TransUnion CIBIL-inspired UI design and all existing functionality.

7. Run frontend unit tests, TypeScript checks and production build.

Stop and report Phase 3 results for approval.

PHASE 4 — Final Verification

Run and fix failures in:

1. Empty-H2 migration, Spring startup and Hibernate validation.
2. Full backend and frontend test suites.
3. Golden Master comparison for all six reports.
4. Report isolation across findings, comments, imports, dashboards, reconciliation and exports.
5. Duplicate SHA-256 uploads, concurrent uploads and retry after FAILED/CANCELLED.
6. WorkbookReader fixtures: header rows 1/7/20, multiple/hidden sheets, ambiguous sheets, title/footer, blank rows, duplicate headers, numeric IDs and renamed extensions.
7. Extraction, AppTags, hostname matching and CMDB enrichment rules.
8. Comments, revisions, remediation, RCA, audit, history and exports.
9. Four-snapshot metrics and field history.
10. Legacy-name and retired-schema dependency scan.
11. PostgreSQL compatibility where a disposable PostgreSQL instance is available.

Do not overwrite Golden Master expected files. If expected files are missing, report this instead of silently generating new baselines.

Finish with a table:

Check| Result| Evidence

Use PASS, FAIL, BLOCKED or NOT RUN.

Report actual test results and remaining defects.
