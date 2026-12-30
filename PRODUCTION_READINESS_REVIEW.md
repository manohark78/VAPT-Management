# Production Readiness Review

**Review date:** 2026-12-23  
**Review type:** Static source, configuration, API, UI, and project-document review  
**Verdict:** **Not ready for production**

This review examined the current project source and the operational/product documentation. It did not run a compile, automated tests, a deployment, a database migration, or a load/security scan. Findings below are therefore source-confirmed defects or risks inferred from the implementation; dynamic behavior still needs verification in a controlled environment. No claim of literal exhaustiveness is possible without runtime and infrastructure evidence.

## Implementation follow-up

Source changes have addressed the failed-login rollback/race, group-comment authorization/deleted rows, repeatable-read export consistency, export row-limit handling, queued-export checks against active imports, export expiry ordering, and anonymous API 401 handling. The UI adds a second confirmation before a complete snapshot upload. These changes have not been compiled or runtime-tested. The server still has no suspicious snapshot-drop hold/approval flow, and the import resume, cluster coordination, infrastructure, and release evidence items below remain open.

## Release blockers

### P1 — Failed login state and audit records roll back

`vapt-management-web-service/src/main/java/com/company/vapt/user/service/AuthenticationService.java:59-60` puts `login` in a transaction. The invalid-password path updates and saves the failed-attempt count at lines 84-86, records the audit at line 92, then throws a runtime `VaptException` at lines 95-98. Spring rolls the transaction back by default for runtime exceptions. The same pattern affects missing, inactive, and locked account audit events at lines 67-81. As written, the account lockout counter and failure audit may never persist, undermining brute-force protection and incident evidence.

**Required:** Persist failed-attempt and failure-audit state in a transaction that commits before returning the authentication error; make counter increments atomic or lock the user row to prevent concurrent lost updates. Add tests for each failure reason, threshold crossing, concurrent attempts, and success reset.

### P1 — Legacy comment listing can disclose comments outside the requester’s scope

`FindingWorkflowService.comments` validates that a user can access *some* current finding in the requested `(section, IP, application, AppTag)` group (`FindingWorkflowService.java:73-78, 415-421`). It then calls `FindingCommentRepository.findByReportTypeAndIpAddressIgnoreCaseAndApplicationNameIgnoreCaseAndAppTagIgnoreCaseOrderByCreatedAtDesc` (`FindingCommentRepository.java:59`), which filters only by those group fields and does not constrain each comment’s finding to the user’s permitted scope. If an owner-email grant authorizes one finding in a group that also contains findings owned by other users, the response can include those other findings’ comments.

**Required:** Apply the same row-level scope predicate in the listing query that is used for finding access; add two users with different owner-only access to findings sharing a group and prove each sees only authorized comments. Also filter deleted comments from active comment listings: this repository query includes deleted rows while the finding-specific method has an active-only option.

### P1 — Export is not a consistent snapshot and can overlap an import

`ReportExportService.writeExcel` fetches a sequence of paged results (`ReportExportService.java:32-54`). Each page is obtained through a separate `FindingWorkspaceService.data` call; there is no transaction or snapshot token spanning the export. Changes between OFFSET pages can shift records and yield duplicate or omitted rows, while a concurrent snapshot commit can mix two report states in one workbook.

The export job checks for an import only at creation (`ExportJobService.java:73-76, 96-100`). The worker later starts the export without rechecking (`ExportJobService.java:125-162`), so an import can begin after job submission and overlap export generation.

**Required:** Export from a pinned committed batch/version or a database snapshot with stable keyset pagination, and coordinate import/export with a shared per-report lock that is checked at worker execution. Verify concurrent upload/export behavior and exact row uniqueness/completeness.

### P1 — Full snapshot upload can cause large unintended closures

The product documentation and upload UI state that a complete report can close findings missing from that snapshot (`README.md:103-105`; `ReportSectionPage.tsx` upload flow). A mistakenly selected complete file, truncated source, changed filter, or report covering only a subset can therefore trigger mass lifecycle changes. Current flow has no large-drop threshold, hold, second-person confirmation, or preview of proposed closures (also recorded in `BUGS.md:61`).

**Required:** Before activation, compare accepted identities and proposed closures with the last complete snapshot; reject or hold suspicious drops, expose a reviewable diff, require an explicit authorized confirmation, and retain an auditable override. Exercise empty, near-empty, truncated, changed-filter, duplicate-heavy, and legitimate large-reduction snapshots.

## High-priority reliability and security risks

### P1 — One application instance is an implicit deployment constraint

The application uses instance-local session state, worker coordination, and caches/limiters. The documentation itself says to run one instance until shared infrastructure is introduced (`README.md:127`). A second replica can produce inconsistent cache invalidation and session behavior, and instance-local import throttling does not provide a cluster-wide admission limit. Export claiming uses PostgreSQL locking, but that does not make the rest of the application cluster-safe.

**Required:** Either enforce and monitor a single-replica deployment or move sessions, cache invalidation, and import admission/coordination to shared infrastructure and test failover/rolling restarts.

### P1 — Import restart/failure recovery has no durable resume boundary

The import worker marks stale active batches failed after 15 minutes (`ImportJobWorker.java:66`). The architecture and handoff state that a large reconciliation runs in one outer transaction and its checkpoints are not durable before final commit (`ARCHITECTURE.md:103, 199-201`; `BUGS.md:102`). A worker restart or late-stage failure can require the entire large import to be repeated; the recorded 150,000-row example took about 14m49s, close to the stale threshold. Long GC pauses, database stalls, or heartbeat failures are additional false-stale edges.

**Required:** Provide a durable, idempotent resume/publication model or prove the current one-transaction model can complete within the supported operating envelope. Make stale detection lease/heartbeat-aware and test restart at every stage, long-running chunks, and database disconnects.

### P1 — Authentication failure responses are not configured centrally

`SecurityConfig.java:80-97` configures an access-denied handler that always returns 403, but no explicit authentication entry point is visible. Protected endpoint requests after session expiry may not produce the 401 response expected by frontend session handling. Confirm Spring Security’s effective behavior for anonymous requests and standardize the API envelope and status codes.

**Required:** Configure and verify a JSON 401 entry point, retain 403 for authenticated-but-forbidden requests, and test expired sessions, missing CSRF token, revoked roles, and direct API calls.

### P1 — Upload/import admission and resource limits need production validation

The parser streams CSV/XLS/XLSX and limits header scanning and columns, which is useful, but the review did not find an explicit end-to-end limit for uncompressed XLSX size, row count, cell text length, parse duration, queued batch count, or disk quota. Multipart request limits exist in `application.yml`, but the review did not establish their proxy/container alignment. Malformed workbook structures, compressed expansion, huge shared-string tables, storage exhaustion, and queue flooding remain important denial-of-service edges.

**Required:** Set and align proxy, servlet, workbook, row/cell, queue, and storage quotas; reject safely with a useful job error; alert on free disk, queue age, import duration, and parser failures. Run malformed and oversized file tests in a constrained environment.

## Confirmed product and operational gaps

- **No computed SLA:** the app preserves source `Compliance Status`; no approved due-date source or SLA policy exists (`PRD.md:358-374`). Do not describe source compliance as calculated SLA.
- **No approved exposure classification:** AppSec `Public Facing Application` is optional and no approved Yes/No normalization or exposure dashboard rule is implemented (`PRD.md` as-built status; `ReportFileParser.java:73-76`). Test blanks, inconsistent casing, aliases, and unknown values when defined.
- **No combined executive deck:** the current PowerPoint endpoint is per-report; combined template validation and cross-report consistency are deferred (`ARCHITECTURE.md:117`, `PRD.md:424`).
- **No safe historical replay / multi-part finalize operation:** partial uploads are combined when the complete report arrives, but historical report-date replay and an explicit reusable “finalize set” operation are absent. This can make corrections and multi-file operations hard to recover or explain (`ImportController.java` upload validation; `BUGS.md:62, 113-114`).
- **No general retry path for failed imports:** operators need a safe retry/re-upload procedure that is idempotent and preserves audit lineage (`BUGS.md:62`).
- **No verified backup/restore:** documentation requires separate database and file-store backups and a restore drill (`ARCHITECTURE.md:164-169`), but this review found no evidence that either has been run. Losing uploaded files while retaining database metadata, or vice versa, must be handled.
- **Performance acceptance is open:** the observed 150k-row run took about 14m49s, and current path improvements have not been measured (`ARCHITECTURE.md:199-201`). No production latency, throughput, concurrency, or recovery objectives have been demonstrated.
- **Migration and backend build are unverified:** docs say V12 is pending and Maven is unavailable (`BUGS.md:10`, `HANDOFF.md`). Production schema compatibility and startup must be validated against a clean and representative PostgreSQL database before release.

## Edge-case coverage required before production

| Area | Missing or high-value cases |
|---|---|
| Login and accounts | Simultaneous failed attempts; threshold boundary; lock expiry; inactive/deleted user; normalized email collisions; audit DB outage; password reset during active session; account disable while export is queued; session revocation across replicas. |
| Authorization | Same IP/application/AppTag with mixed ownership; scope removed during active session; user role changed during export; forged finding/comment IDs; owner email case/whitespace changes; access to deleted or archived findings. |
| Import files | Empty file; header at row 100/101; duplicate candidate headers; duplicate or blank UID/Record Id; formula/error cells; invalid UTF-8; BOM/quoted newlines; timezone/date serials; duplicate rows; unknown columns; encrypted/corrupt XLS/XLSX; zip bomb; huge shared strings; disk full. |
| Snapshot semantics | Empty “complete” report; drastic drop; changed filters; same date re-upload; partial before/after complete; duplicate identity across partials; report dates out of order; same file retried; interrupted worker at every stage; concurrent snapshot commit and dashboard read. |
| Export | User scope changing during a job; import begins after queueing; multiple replicas claim jobs; page boundary data changes; empty result; max Excel row boundary (1,048,576 total rows); oversized cell content; disk full; process crash between file rename and DB completion; download racing expiry; owner deactivation. |
| Comments/workflow | Deleted comment visibility; concurrent edit/delete; duplicate idempotency key; revision insert failure; authorization differences between group and finding endpoint; missing finding after archival; import starts between check and write; timezone/date boundary for remediation. |
| Operations | DB outage, slow query, pool exhaustion, filesystem permission loss, disk nearing full, SMTP/identity dependency outage if added, clock skew, timezone/DST changes, session cookie behind TLS proxy, backup restore with matching file store, graceful shutdown during jobs. |

## Architecture and maintainability observations

- Export pagination is OFFSET-based and not pinned to a snapshot. A maximum Excel row policy should fail early with an actionable message instead of relying on POI’s late sheet limit.
- Export job file publication and expiry have a filesystem/database boundary. A crash after rename and before DB completion can leave an orphan file; download may race expiry deleting the file after the job status was read. Add reconciliation for orphan files and atomically claim/mark expired jobs before deletion.
- Group comment mapping loads a finding entity per returned comment (`FindingCommentRepository.java:64`), creating an N+1 access pattern for large comment pages.
- Project documentation has stale historical claims: `HANDOFF.md:58` still describes synchronous imports, while its newer section and `ARCHITECTURE.md:103` describe queued imports. `BUGS.md` combines current findings with historical test/build claims and older schema descriptions. Consolidate a single current status section and clearly label historical entries to reduce deployment mistakes.
- Current docs describe the required one-instance constraint, pending migration/build, backup/restore, and performance work. Turn each into an owner, evidence, and release gate rather than leaving it as prose.

## Go-live decision

**Do not deploy this build to production yet.** At minimum, fix and verify the failed-login rollback and comment-scope leak, make export snapshot-consistent and coordinate it with imports, add safeguards for complete-snapshot mass closures, and complete a clean PostgreSQL migration/startup plus backup/restore and representative load/recovery validation. Until then, use only a controlled non-production environment with non-production data.

## Evidence needed to close this review

1. Backend compile and automated security/workflow tests on the target Java/PostgreSQL versions.
2. Clean database migration and upgrade rehearsal, including rollback/recovery procedure.
3. Authorization tests for every role and scope combination, especially cross-owner comments.
4. Import and export concurrency/restart tests, with before/after row counts and lifecycle assertions.
5. Representative load test with agreed latency, throughput, queue-age, and recovery targets.
6. Successful restore drill covering both PostgreSQL and uploaded-file storage.
7. Reverse-proxy/TLS/cookie/CSRF/session-expiry verification and production observability/alert checks.
