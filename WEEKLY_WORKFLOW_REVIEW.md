# Weekly VAPT workflow readiness

**Decision — hold enterprise rollout and automated CTO reporting.** The ingestion design is viable. The current backend fails compilation, manager sign-off is unreachable for ordinary managers, and the executive figures cannot be certified. The workload still depends on InfoSec to chase responses.

## Evidence and limits

I reviewed the working tree, [handoff](HANDOFF.md), [issue log](BUGS.md) and all 12 slides of the supplied VAPT Combined Deck. The deck includes sample values. No source workbooks were supplied for column-by-column comparison. This review changed no application code or database settings.

- **Fresh checks** — Frontend TypeScript passed with `tsc --noEmit`. Offline Maven `-o -Pdev test-compile` on a clean temporary copy failed in main compilation. No backend tests could run on this revision.
- **Earlier evidence** — [Local validation](HANDOFF.md#validation-follow-up--2026-12-26) covered synthetic 150,123-row Admin Excel, 4,842 scoped User rows, cancellation, contention, partial precedence, finalization, recovery and rollback. Those results predate the current build break. Real weekly files, all six sections at scale, year-long history and production recovery remain unverified.

## Workflow assessment

Source references below use the Java package [com.company.vapt](vapt-management-web-service/src/main/java/com/company/vapt) or [vapt-management-web-app/src](vapt-management-web-app/src).

| Requirement | What exists | What prevents sign-off |
|---|---|---|
| Login and three roles | Local accounts, activation, IP or application scopes, owner email matching, admin operations and read-only executive dashboards | Confirm whether email alone grants ownership. AppSec data and workflow are admin-only until mapping is defined. The UI offers PPT to ordinary users and hides it from executives, contrary to the controller. No SSO integration found. See `ReportSectionPage.tsx` 248–249, 325, 853–858 and `ReportExportController.java` 67–88. |
| Weekly intake | Per-section admission lock, pinned CMDB versions, cancellation, same-date partial merge, impact review, private publication and latest-only rollback | A retained file hash blocks identical content even for a later week. Confirm repeated scans separately from same-week duplicates. Expose conflicting partial rows before applying final-file precedence. Older dates cannot be replayed. See `ImportBatchService.java` 115–151 and `SourceFileRepository.java` 25–30. |
| Finding identity and detail | Five sources use section plus UID. AppSec uses Record Id. Missing and duplicate UID outcomes are recorded. The first snapshot skips missing detection. | A recycled UID may inherit another asset's history. A changed UID may look like closure plus a new finding. Flag conflicts for review. Never infer closure from an incomplete or materially rejected scan. Verify each scanner's key contract with actual files. |
| New spreadsheet fields | Typed fields and stored source values | Unrecognized headers are skipped in parsed rows. Two names mapping to one canonical field can overwrite each other. Preserve extras by original header in JSONB, version mappings, reject ambiguous aliases and check round-trip to history and Excel. See `ReportFileParser.java` 308–317, 341–353, 374–380. |
| Owner accountability | Missing dates, overdue dates, pending approval, unmapped owners and severity by application are partly covered in `FindingReadRepository.java` 561–594 and `DateCoverage.tsx`. | An old promise is insufficient evidence of this week's response. Show owner, application, open, no response, last meaningful update, next due, missed dates and overdue RCA. Drill into the exact findings. Keep unassigned work in a separate InfoSec queue. |
| Repeat RCA | Reopen events, narrative submission, review records and audit exist | Submission chooses the latest reopen. A second repeat can strand an earlier unsubmitted RCA. Review is admin-only in the route and UI. The repository does not load CM5. See `FindingWorkflowService.java` 374–432, `FindingRcaRepository.java` 67–83, `FindingWorkspaceController.java` 225–228 and `ReportSectionPage.tsx` 1508–1524. |
| Historical status | Per-finding events, changes, as-of value reconstruction, lifecycle and remediation history, report charts | Historical rows still project latest batch, classification and update time. The executive page combines five independently fetched sections, excludes AppSec and lacks a common cutoff. See `FindingReadRepository.java` 58–65, 272–306, `FindingWorkspaceService.java` 151–174 and `ExecutiveDashboardPage.tsx` 11–44. |
| Outlook | No post-publication mail workflow found | Queue a scoped digest after commit. Deduplicate by publication, recipient and message type. Recheck scope before delivery, suppress superseded jobs, issue corrections after rollback, and audit retries and failures. Send links to assigned work and a due date. Escalate overdue items to the mapped manager. |

## What the CTO deck must measure

The [PowerPoint generator](vapt-management-web-service/src/main/java/com/company/vapt/finding/service/PowerPointExportService.java) contains a 12-slide layout. Its proposed calculations differ from the supplied deck.

| Slides | Required correction |
|---|---|
| 1 | Lines 221–243 label closed divided by total as response and leave the owner table unfinished. Count distinct **open** findings with a remediation date, validation request or false-positive request in the current lifecycle. Show missing responses, distinct affected reports and missed dates by accountable owner. Keep weekly freshness separate. |
| 2–6 | Lines 174–180 and 263–284 reuse overall Internal VA figures for Server, GCP, Network and EUC. Group each date by asset, environment, SLA and severity. Reconcile unknown categories. On 12 Nov the sample shows 56,159 Server within SLA on slide 2 and 58,549 on slide 3. Its five environment rows sum to 58,139. Resolve these differences from source rows. |
| 7–10 | Lines 296–325 use cumulative closures and top applications. Track the same baseline open IDs through the comparison date. For 100 baseline findings, 30 resolved and 20 new, report 70 still open from baseline and 90 currently open. Show new arrivals separately. Distinguish accepted exceptions from remediation. |
| 11–12 | Lines 190–191 reuse one AppSec result. Split by approved exposure mapping, disclose unknowns and reconcile all three groups with AppSec total. |

An unavailable section must never produce a clean zero. Block an official export or label it incomplete. The same snapshot must drive the dashboard, slides and supporting data. Confirm SLA durations, calendar, reopen clock, exception treatment and exposure mapping with InfoSec.

## Architecture and delivery order

**High-level design.** Keep the modular Spring application, React client and PostgreSQL on the shared 16-vCPU, 32-GB host. Keep separate section tables and atomic publication. Add a shared reporting service, a durable workflow queue and a transactional notification outbox. Use the same scope rules across screens, downloads and recipients.

**Low-level design and release gates**

1. **Restore the build.** `FindingWorkflowService.java` 399 and 428 reference absent `Finding.getCm5()` and `UserContext.email()`. `PowerPointExportService.java` 89, 91 and 209 pass dates to string asset/exposure filters in `FindingWorkspaceService.java` 117. Resolve reviewer IDs explicitly. Implement a typed snapshot query or disable unsupported dated exports. Require a clean build and role tests.
2. **Make accountability durable.** Create one task per reopen event with assignee, manager ID, due date, status and decision history. Require cause, corrective action, prevention and target date. Prevent self-review. Route missing or ambiguous managers to an exception queue. Preserve pending tasks across closure and repeat reopening. Test rejection, resubmission, reassignment and simultaneous decisions. Resolve intake and identity exceptions before automated closure.
3. **Make reports reproducible.** Store each cutoff with selected committed batch IDs, report dates, publication timestamps, rule versions and missing or stale sections. Distinguish scan date from what was known at publication. Apply workflow events through the cutoff. Test late uploads, scope changes, rollback, corrected files and repeated exports. Require zero unexplained differences between detail, dashboard and all 12 slides.
4. **Prove capacity.** [Earlier laptop measurements](HANDOFF.md#enrichment-thread-and-http-load-comparison) show 35, 106 and 55 failed requests in the three 100-user runs. At 50 users during publication, all 20 connections were busy. Start with one import and four enrichment workers. Profile scoped counts and grouping queries, use cursor paging, precompute authorized totals and select narrow missing IDs before fetching wide rows. Measure the full candidate and backup copies. Keep WAL unchanged for comparison.
5. **Validate operations and rollout.** At the tested weekly volume, one section generates about 7.8 million source rows per year. Budget storage for evidence, indexes, source files, WAL, history and backup copies. Extend retention to enrichment evidence and links. Restore both files and DB together. Rehearse SSO, scoped mail, failure retries and correction notices before a controlled pilot.

**Proposed pilot criteria** — Test 25, 50 and 100 mixed-role sessions on the shared server while publishing and exporting, with realistic scope distribution and production durability. Target Data p95 below 2 seconds, summary p95 below 3 seconds, zero timeouts or pool exhaustion, and no missing or duplicate tasks. Run two weekly cycles alongside InfoSec's manual totals before replacing the manual process.
