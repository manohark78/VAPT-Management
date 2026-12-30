# VAPT Management application review

This is the original review before implementation. See [BUGS.md](BUGS.md) for the changes and [HANDOFF.md](HANDOFF.md) for validation and rollout notes.

**Recommendation — Hold production rollout until the four data integrity issues below are resolved.** A report can silently close existing findings, and a filtered bulk update can change more findings than its confirmation shows. Correct those paths before relying on dashboard totals or adding executive reporting.

Reviewed the working tree based on `7d0a87e`, including local changes. The review covered report uploads, CMDB versions, reconciliation, comments, remediation, dashboards, Excel jobs, and deployment settings. It did not change application code or data. The future PowerPoint template is planned work and is excluded from the defect count.

## Verification

| Check | Result |
| --- | --- |
| Java 21 offline Maven compile of an isolated copy | Passed for 171 production sources |
| Maven dev profile with test compilation | Passed for 171 production and 40 test sources. Warnings included deprecated APIs and unchecked operations. |
| TypeScript strict check and Vite production build | Passed. Vite transformed 625 modules. Build output went to a temporary directory. |
| Runtime checks | No automated tests, migrations, benchmarks or live database changes were run, in line with the repository's validation instructions. |

The findings below come from tracing source and schema definitions. Examples are proposed regression checks, not observed production incidents. Timing, concurrent requests and process interruptions still require controlled validation. This review did not include vulnerability discovery or penetration testing and provides no security certification.

Source references use paths relative to [the backend Java package](vapt-management-web-service/src/main/java/com/company/vapt/) and [the frontend reports folder](vapt-management-web-app/src/features/reports/) unless indicated. Line numbers refer to this working tree.

## P1 · Data integrity

### 1. A complete report can close the entire previous population without review

The review threshold uses `max(0, previousOpen − acceptedRows)`. A report with 1,000 open UIDs followed by 1,000 different UIDs predicts zero closures. Reconciliation records the new findings, then closes the 1,000 old ones. A repeated UID is also excluded from matching, so a finding present twice can be treated as absent. The default minimum of 100 previous findings leaves smaller sections outside this check.

**Fix and acceptance.** Compute the exact set of open identities missing from the combined, validated report after merging partials. Quarantine ambiguous identities and show their count separately. Hold large changes before any live write. With 1,000 old and 1,000 unrelated new identities, show 1,000 proposed closures and 1,000 additions. Verify unchanged, duplicate-heavy and small reports too.

Evidence in [ReportIngestionService.java](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ReportIngestionService.java#L142) lines 48–55, 124–153 and 323–334, [FindingReconciliationWorker.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationWorker.java#L153) lines 153–205 and 244–267, and `finding/repository/ReportFindingRepository.java` lines 213–217.

### 2. Readers can see a partially reconciled report

Each worker call commits a chunk directly to the current finding tables. Activation happens after the loop. Data and dashboard queries read those tables directly, so the active batch label can still refer to the previous report while rows and totals already reflect some of the next one. Pausing a run can prolong this mismatch.

**Fix and acceptance.** Write candidates under a new version, then publish findings, lifecycle effects and the active version together. Keep readers on the last published version. Pause after a source chunk and again after a closure chunk. Data, counts and history should all stay on the previous version until one successful publication.

Evidence in [FindingReconciliationService.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingReconciliationService.java#L42) lines 42–51 and 98–101, `finding/service/FindingReconciliationWorker.java` lines 82–88, 203–214 and 265–273, and [FindingReadRepository.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/FindingReadRepository.java#L102) lines 102–126 and 143–166.

### 3. A late approval can replace a newer report

The upload guard leaves out `REVIEW_REQUIRED`. A later date can be accepted and committed while an older report awaits review. Approval and activation do not recheck chronological order. A second issue compounds this risk. Approval and rejection read the status separately from the write, and the update checks only the ID. Opposing reviewers can both read a pending decision. The generic state machine also permits transitions from ordinary processing states that a review action should never accept.

**Fix and acceptance.** Pin each review to a predecessor batch. Require the exact pending state and expected version in a conditional update. Recheck the predecessor under a section lock before reconciliation and publication. Supersede an outdated review or explicitly recalculate it. Hold Monday, publish Tuesday, then approve Monday. Tuesday must stay active. Concurrent approval and rejection must produce one decision and one conflict.

Evidence in [ImportBatchRepository.java](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/repository/ImportBatchRepository.java#L134) lines 36–46 and 133–139, [ImportBatchService.java](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ImportBatchService.java#L296) lines 111–135, 296–324 and 470–490, and `ingestion/domain/ImportStateMachine.java` lines 27–32.

### 4. Bulk updates can affect more rows than the user confirmed

Data displays the count after applying all filters. The bulk request carries only IP, application, AppTag and risk. A query narrowing ten matching findings to two can show “Apply to 2 findings” while the server selects all ten. The server does not compare the selected set with the preview.

**Fix and acceptance.** Share the Data selection logic with a server-side bulk preview. Bind confirmation to the report version and exact selected IDs. Reconfirm if that set changes. Until then, disable bulk actions when extra filters are active. With two matches out of ten, exactly those two should change, even across pagination.

Evidence in [ReportSectionPage.tsx](vapt-management-web-app/src/features/reports/ReportSectionPage.tsx#L1207) lines 413–420, 754–765, 1207–1215 and 1434–1454, `finding/service/FindingWorkflowService.java` lines 257–271 and [ReportFindingRepository.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/repository/ReportFindingRepository.java#L48) lines 48–60.

## P2 · Workflows and recovery

| # | What can go wrong | Recommended correction and check | Source |
| --- | --- | --- | --- |
| 5 | **Excel job status and download fail for UI routes.** Creation stores `internal_va`, while both follow-up routes compare it directly with `internal-va`. The checks return 404 even for the correct job. All six public names differ this way. | Resolve the route through the section registry before comparing. Exercise creation, polling and download through all six public names. Keep the wrong-section rejection. | `reportTypes.ts` 7–14, `finding/service/ExportJobService.java` 76–96 and 106–110, [ReportExportController.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/controller/ReportExportController.java#L30) 30–38 |
| 6 | **Single comments and manual reconciliation retry have the same naming mismatch.** The comment validator accepts underscore names only. Retry compares the raw public name with the stored name. Bulk remediation already normalizes it. | Resolve once at the controller boundary. Add an individual comment in each UID section, then exercise a paused batch through the actual Resume button. | `finding/controller/FindingWorkspaceController.java` 147–152, [FindingWorkflowService.java](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/FindingWorkflowService.java#L415) 99–112 and 415–421, `ingestion/controller/ImportController.java` 395–402 |
| 7 | **AppSec comments and required remediation notes cannot complete.** The inline editor posts to a GET-only finding comments route. The existing report comment workflow excludes AppSec and requires IP, application and AppTag. A date-only action is returned separately from status, but the date input depends on status equalling `REMEDIATION_DATE`. | Support a finding-ID-based AppSec action that saves the note, expected revision and remediation in one transaction. Render the date from its own field. Check a URL-only record, a note with a date, a stale edit and a failed save with no orphan note. | `ReportSectionPage.tsx` 639–653 and 960–999, `finding/controller/FindingWorkspaceController.java` 147–152 and 171–182, `finding/service/FindingWorkflowService.java` 84–88 and 415–421, `finding/service/FindingWorkspaceService.java` 85–100 |
| 8 | **Progress can stop at queue acceptance.** The upload returns 202 with a received batch. The UI immediately emits the finished event, which clears the timer. Section polling omits held reviews and staged partials. The history dialog offers decisions without rendering the review counts returned by the API. | Track the returned batch ID via the existing batch progress endpoint. Show staged, held, paused, failed and committed outcomes explicitly. Resume polling after approval. Test a fast partial, a long import, a held review and a previous completion within 60 seconds. | `ReportSectionPage.tsx` 579–614 and 1355–1377, [useImportProgress.ts](vapt-management-web-app/src/features/reports/useImportProgress.ts#L81) 44–73 and 81–90, `ingestion/controller/ImportController.java` 237–239 and 291–358, `ingestion/repository/ImportBatchRepository.java` 134–139 and 185–191 |
| 9 | **Restarting a staged import can create a duplicate-row failure.** Requeue resets counters but keeps persisted rows. Replaying the source from row one issues plain inserts against unique batch and row keys. A separate crash window exists after entering reconciliation but before creating its run. Resume requires that run. | Persist a phase cursor or atomically rebuild only unpublished staging and dependent data. Create the initial reconciliation cursor together with the status change. Interrupt after a staging chunk, during enrichment and before the first reconciliation chunk. Compare with an uninterrupted import. | `ingestion/repository/ImportBatchRepository.java` 154–169, `ingestion/service/ReportRecordPersistenceService.java` 34–54, [V1 baseline](vapt-management-web-service/src/main/resources/db/migration/postgresql/V1__baseline.sql#L93) 93–99, `ingestion/service/ReportIngestionService.java` 228–235, `finding/service/FindingReconciliationService.java` 58–60 |
| 10 | **Successful resume skips normal completion work.** The ordinary path provisions mapped owners and clears complete-batch staging. Resume finalizes partials and records a stage but skips those two steps. | Share an idempotent post-publication routine. Compare owner provisioning, remaining staging rows, merged partials and stage history after a normal run and a resumed one. | [ReportIngestionService.java](vapt-management-web-service/src/main/java/com/company/vapt/ingestion/service/ReportIngestionService.java#L243) 243–259 versus 262–285 |
| 11 | **Interrupted CMDB processing can block a dataset.** Processing status commits before the file is fully imported. A crash leaves a status that blocks uploads. Continue and Cancel only accept inspecting drafts. | Add a worker heartbeat and recovery for abandoned processing, preserving the last ready version. Interrupt after one chunk and verify the dataset can be imported again without manual database edits. | `cmdb/service/CmdbVersionTransactionService.java` 22–29, `cmdb/service/CmdbManagementService.java` 76–79, 126–165 and 223, [CmdbManagementPage.tsx](vapt-management-web-app/src/features/cmdb/CmdbManagementPage.tsx#L319) 319–348 |
| 12 | **Startup behavior conflicts with the deployment guide.** The README says an omitted profile cannot start development mode. The configuration defaults to dev, and embedded PostgreSQL dependencies also appear outside the Maven dev profile. | Align packaging and startup with the documented deployment policy. Verify the packaged service with an omitted profile, explicit dev and explicit prod in disposable environments. | [application.yml](vapt-management-web-service/src/main/resources/application.yml#L4) 4–5, `config/EmbeddedPostgresConfiguration.java` 32, [pom.xml](vapt-management-web-service/pom.xml#L74) 73–81 and 114–131, [README](README.md#L60) |

## P3 · Reporting, usability and maintenance

| # | Finding | Recommended check and improvement |
| --- | --- | --- |
| 13 | **Executive totals look complete when a section fails.** The total uses successful responses but the included count always uses all five requested sections. Trend failures are silent. See `ExecutiveDashboardPage.tsx` 18–41. | Fail one summary and delay a trend. Show “4 of 5 loaded”, mark totals partial, and distinguish unavailable history from empty history. Keep AppSec separate as designed. |
| 14 | **Pagination can hide records.** AppSec Comments fetches 25 rows with no pager. The finding comment dialog requests only the first 50. Data and Import history share one page index. See `ReportSectionPage.tsx` 413–420, 462–470, 633–635, 960–1003, 1264 and 1426. | Add independent pagination. Verify finding 26, comment 51 and opening a one-page history from Data page five. |
| 15 | **Reconciliation repeatedly reads all historical batches.** Each run lookup loads batches for all six sections, then decodes diagnostics until it finds a match. Source chunks look up the run at least twice. See `finding/repository/FindingReconciliationRunRepository.java` 32–37, `ingestion/repository/ImportBatchRepository.java` 60–64 and `finding/service/FindingReconciliationWorker.java` 84 and 210. | Pass section and batch ID to the worker or index a dedicated run table. Compare query counts and bytes read for the same import with short and long histories. No timing improvement is assumed. |
| 16 | **Existing integration assertions describe synchronous uploads.** [ImportControllerIntegrationTest.java](vapt-management-web-service/src/test/java/com/company/vapt/ingestion/ImportControllerIntegrationTest.java#L356) 356–397 expects 201 and immediately staged or committed rows. The controller returns 202 before the worker processes the batch. | Assert 202 and a batch ID, trigger the worker deterministically in the test fixture, then assert final state and row counts. Include the hyphenated UI names. Compilation alone cannot detect these mismatches. |

## Feature roadmap

| Order | Feature | First useful release |
| --- | --- | --- |
| 1 | **Snapshot comparison and approval** | Show previous and proposed report dates, additions, closures, reopens, ambiguous identities and affected owners. Let the reviewer inspect the exact rows and record a reason. Reuse the same comparison for publication. |
| 2 | **Import and export activity center** | Keep job IDs across refreshes. Show progress, last update, held decisions, recoverable failures and completed downloads with expiry. Opening a running job should resume tracking it. |
| 3 | **CMDB data quality queue** | Group unmatched and ambiguous records by dataset and owner. Show which versions produced each match and preview how a corrected mapping changes coverage. |
| 4 | **Owner worklist and reminders** | Offer saved views for unassigned, reopened, due soon and overdue findings. Start with explicit remediation dates. Add SLA calculations after severity thresholds, reopen rules and exception handling are approved. |
| 5 | **Executive reporting** | Show coverage, report age and a link from each total to the underlying snapshot. Once the template is supplied, populate it from the same committed data and compare every slide total with the dashboard. Keep unapproved exposure mappings unset. |

## Suggested validation order

1. Exercise the four P1 scenarios against disposable PostgreSQL with synthetic report and CMDB data. Compare exact finding IDs, lifecycle events and active dates as well as totals.
2. Run browser-to-API checks using the six actual public report names. Include AppSec-specific workflows, queued Excel jobs and recovery after a refresh.
3. Interrupt and resume each import phase. Repeat with multipart files and two simultaneous review decisions. Confirm retries produce one publication and one set of events.
4. Verify production startup, migrations on fresh and upgraded disposable databases, backup restoration and dashboard consistency before rollout. Record evidence separately from build success.
