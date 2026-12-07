# Approved Behavior Changes

This file records the approved behavior changes for the report-schema cleanup. It distinguishes implemented behavior from items that remain to be wired in later Phase 2 work.

## Implemented in the current Phase 2 work-in-progress

- Canonical backend `ReportType` values are being introduced: `internal_va`, `gcp_va`, `wiz_va`, `verizon_network_pt`, `verizon_gcp_pt`, and `appsec_findings_pt`.
- Report file format selection now uses content signatures, so a supported CSV/XLS/XLSX file is recognized even when renamed with another extension.
- Report parser header search now scans the first 100 rows; missing required report columns reject the upload; blank/whitespace cell values normalize to null while literal text such as `NA` remains unchanged; footer-like total rows are skipped.
- AppTags marker matching is case-insensitive, preserving the approved decision order. Values with fewer than three words return the full available phrase.
- Hostname matching now compares short hostnames only with the first label of an FQDN. Middle-label matches are removed (for example, `company.web01.com` no longer matches `web01`). This is a deliberate fix to spec section 4.3.
- CMDB dataset labels and source fields are being renamed from JAS/HEADCOUNT to Server/owner email mapping; IDs remain string fields in extraction and the approved baseline.

## Approved behavior still to implement

- Remaining per-report history/dashboard/workspace/export query conversion and full `/api/reports/{reportType}/...` integration across all retained workflows. Current finding writes, ingestion batches, reconciliation history, and comment/remediation/RCA persistence now use per-report storage.
- Application-level, race-safe duplicate SHA-256 upload blocking with lock release on FAILED/CANCELLED.
- Full shared streaming WorkbookReader behavior, workbook ambiguity/hidden-sheet handling, and per-report diagnostics.
- NULL-to-`NA` presentation, complete Excel-like AppTags validation, and new-schema mapping of all enrichment/user workflow fields.
- Retention jobs/configuration, removal of legacy entity/repository/service infrastructure after dependency review, and complete schema/entity validation.

## Existing duplicate-UID behavior (preserved)

If an identity occurs more than once in a report upload, every row for that identity receives the `DUPLICATE_UID` outcome in batch diagnostics; no existing finding is selected or updated. Duplicate stage payloads are scrubbed, and committed imports leave no staged/raw report rows in the database.

## Finding persistence vertical slice — 2026-12-07

- The ingestion worker now reads per-report transient stage rows and writes the current finding to the selected `<reportType>_finding` table. VA/PT reports use `uid`; AppSec uses `record_id`.
- Each selected finding write records `<reportType>_batch_presence`, tracked field changes in `<reportType>_finding_change`, and reconciliation events in `<reportType>_reconciliation`. The existing 13 reconciliation values remain unchanged.
- Reconciliation run checkpoints, including source row cursor, missing-finding cursor, metrics, and final status, are persisted in the import batch diagnostics. This fixes a worker loop that repeated a committed chunk after the old JPA checkpoint entity was removed.
- Shared Finding, FindingObservation, ReportImportRecord, comment, comment revision, remediation, RCA, and reconciliation-run classes no longer map the removed shared tables. Current Finding reads use a read-only union over the six finding tables. Comments, revisions, remediation, RCA, events, and batch writes now select per-report tables through the canonical ReportType registry.
- Finding lifecycle permissions and current context now read from current report findings; closure eligibility reads batch presence and the owning complete-snapshot batch.
- V1 was not changed. H2 `ddl-auto=validate` now permits Spring startup. Remaining Phase 2 work includes converting workspace/dashboard/history/export and comparison reads still in `SectionObservationRepository` and other legacy native SQL; retaining full feature parity requires those consumers to stop querying `finding_observation` and old shared table names.
