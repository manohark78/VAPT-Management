# VAPT Management – Problems, Root Causes and Fixes

**Scope:** analysis of `VAPT-Management-master.zip` (GitHub version) against `vapt_extraction_and_mapping_spec.md`, `comments_tab_pivot_and_data_drilldown.md` and `Implementatioin_Plan_scope_fix.md`.

**How reliable is this?** It is a static code read. Nothing was run. Items are tagged:

- **[Verified]** – seen directly in the code (file named).
- **[Inferred]** – follows from the code plus your description of the Copilot-edited laptop version, which I have not seen. Confirm against your laptop files.

Every fix lists the **why** and the **alternative**, so you can defend the choice in a review.

---

## 0. Quick map – which class does what

| Stage | Entry point | Key classes |
|---|---|---|
| Upload | `ImportController.uploadImport` | `FileStorageService`, `ImportBatchService`, `ImportConcurrencyLimiter` |
| Staging | `ReportIngestionService.process` | `ReportFileParser`, `ReportRecordPersistenceService.saveChunk` (JDBC batches), `scrubDuplicateRows`, `appendPartialBatches` |
| Enrichment | `ReportToCmdbEnrichmentService.enrichNewImport → execute → enrichChunk` | `ParallelEnrichmentEngine` (4 threads, 2000-row chunks), `UniversalCmdbCache`, `CmdbLookupResolver`, `HostnameNormalizer`, `TargetClassifier`, `BulkEnrichmentWriter` |
| Reconciliation (write) | `FindingReconciliationService.reconcileAndActivate` | `FindingReconciliationCoordinator`, `FindingReconciliationWorker.process` (250-row chunks), `FindingReconciliationFinalizer` |
| Reconciliation (read) | `ReportReconciliationService.reconcile` | `ReconciliationTrendRepository`, `FourSnapshotComparisonRepository`, `UnifiedDashboardService` |
| Reads / scope | `FindingWorkspaceService`, `FindingReadRepository` | `UserScopeService`, `FindingFilterSpecification` |
| Export | `ReportExportController` | `ReportExportService.writeExcel` (SXSSF), `PowerPointExportService` |

---

## 1. Your reported issues

### 1.1 Frozen IP + Application columns, fixed-size table  *(UI)*

**Problem:** the whole page scrolls instead of only the table. IP and Application are not frozen.

**Root cause [Verified]:** `.mapped-table-wrap` already has `max-height: 68vh; overflow: auto`, but only `th:first-child / td:first-child` is sticky. For VA reports the first column is *Display name*. IP is column 8 and Tu_AppName is column 12.

**Root cause [Inferred]:** the Copilot version probably lost `min-width: 0` or `max-width: 100%` on a flex/grid parent, so the table escapes and the page scrolls.

**Fix**
- In the Data tab only, render IP Address and Tu_AppName first. Keep the export order per the spec.
- Fixed widths: IP 160px, App 200px.
- Sticky offsets: `left: 0` and `left: 160px`. Header cells need a higher `z-index` than body cells, and every sticky cell needs an opaque background.
- Give the wrapper a real height, e.g. `height: calc(100vh - 340px)`, and put `min-width: 0` on its parents.

```css
.mapped-findings-table .col-ip  { position: sticky; left: 0;     min-width: 160px; max-width: 160px; z-index: 3; background: var(--color-surface); }
.mapped-findings-table .col-app { position: sticky; left: 160px; min-width: 200px; max-width: 200px; z-index: 3; background: var(--color-surface); }
.mapped-findings-table thead .col-ip,
.mapped-findings-table thead .col-app { z-index: 6; background: var(--color-surface-subtle); }
```

**Why:** `position: sticky; left: X` only pins a column once scrolling reaches X from the container edge, so it must be first in DOM order to be pinned from the start.
**Alternative:** keep the spec column order and use a second, frozen "pinned" table beside the scrolling one. That is more code and needs row-height syncing.

---

### 1.2 Compare two reports – should be dropdowns  *(UI + small API)*

**Problem:** the compare UI is a list of checkboxes with report names.

**Root cause [Verified]:** `ReportDashboard.tsx` → `Reconciliation` uses one checkbox per version (`changeSnapshot`). The 2-report table appears only when exactly two boxes are ticked.

**Fix**
- Two selects, *Report A* and *Report B*, listing complete reports only. Default to the latest two. Disable the options that would put B before A.
- Show the difference table (Open, Closed, New, Reopened, Carried) as B − A, computed from the per-report counts the trend endpoint already returns.
- Keep the multi-report line + bar chart separate, with its own "last N reports" selector.

**Why:** a comparison is exactly two inputs, so two dropdowns make an invalid state impossible. With checkboxes the user can tick 0, 1, 3 or 5 and every state needs handling.
**Alternative:** a range slider over report dates. Good for trends, poor for picking two specific reports.

---

### 1.3 With 4+ reports: random readings, pagination, duplicate cards, wrong numbers  *(Backend + UI)*

**Root cause [Verified]**
1. `UnifiedDashboardService.getFullDashboard` always takes the last 4 versions and calls `reconcile(..., 4 ids)`. That returns `comparison` plus `entries`, a 25-per-page identity table with `W1..W4` presence.
2. `Reconciliation` renders the second set of cards (`dashboard-recon-metrics`) whenever `data.comparison` is non-null. That is why you see duplicate New/Carried/Resolved/Returned/Reopened cards and the pagination row.
3. The top cards mix sources. Open and Closed come from the live finding table, filtered. New, Carried and Reopened come from `latestRun` (`FindingReconciliationRun`), which is global, unfiltered and unscoped. `added = baseline + new`, so on a first report "New" equals everything.

**Fix**
- Remove `comparison` and `entries` from the default `dashboard/full` payload. Put the identity table behind an explicit "Detailed comparison" action, or drop it.
- Compute all five numbers for the latest report from one source: `<type>_batch_presence_all`, grouped by classification. This is the same source as your good chart, so the cards and chart always agree. Apply the scope join (see 1.6).
- In `UnifiedDashboardService`, stop calling `reconcile` twice. It also loads *all* runs (`findByReportTypeOrderByStartedAtDesc`) just to take the first. Use a `findFirstBy…Completed…OrderByStartedAtDesc` query if you keep run counts.

**Why:** one number should have one source. Two sources with different filters and scope will always disagree.
**Alternative:** store per-batch counts in a small summary table at reconcile time. That is faster to read but needs a backfill for old batches.

---

### 1.4 Upload dialog: minimize / close does nothing  *(UI + architecture)*

**Root cause [Verified]**
- `submitFile` does `await upload(...)`, and `ImportController.uploadImportInternal` runs the whole pipeline (parse, stage, enrich, reconcile) inside that same HTTP request.
- The modal is closed only in `finally`, and the × button is `disabled={uploading}`.
- A long import therefore holds one HTTP connection open. Enterprise proxies often cut it after 60–120 s, even though the XHR timeout is 10 min.

**Quick fix (UI only):** add `modalMinimized`. When true, hide the dialog with CSS (don't unmount it, or the XHR callbacks go with it). Show a small chip or the in-page progress section, which already polls `/imports/progress`.

**Proper fix (backend):**
1. Upload stores the file, creates the batch and returns **202** with the batch id.
2. `reportIngestionService.process` runs on a bounded `ThreadPoolTaskExecutor`.
3. Release `ImportConcurrencyLimiter` inside that task.
4. The UI closes the dialog at 100% upload and follows progress by polling.
5. On startup, mark batches stuck in VALIDATING/STAGING/ENRICHING as FAILED or resumable.

**Why:** progress already lives in the database, so the HTTP request has no reason to wait for it.
**Alternative:** Server-Sent Events or WebSockets instead of polling. Smoother, but more infrastructure than 1.5 s polling for one admin at a time.

---

### 1.5 Tabs not showing "current report data"  *(Backend)*

**Root cause [Verified]**
- Dashboard charts use `lifecycle_state='OPEN'`.
- `findCurrentPage` (Data tab) and the comments queries `commentIpGroups`, `commentApplicationGroups`, `pivotGroups` have **no lifecycle filter**. Closed findings, meaning findings absent from the latest complete report, still appear.
- `aggregateLifecycle` counts OPEN and CLOSED together, which is correct for the lifecycle card only.

**Fix:** one shared SQL fragment, `currentPredicate(alias)` = `alias.lifecycle_state='OPEN'`. Use it in dashboard, comments, data, export and count queries. Add `last_seen_batch_id = :latestBatchId` only if you also want to exclude findings carried by partial uploads.

**Why:** if three tabs each write their own WHERE clause they drift apart, which is what happened here.
**Alternative:** a database view `<type>_current_finding`. Clean, but it adds migrations for six report types.

---

### 1.6 Scoped user sees whole-data reconciliation  *(Backend – security)*

**Root cause [Verified]**
- `ReconciliationTrendRepository.findByBatches` has no scope parameters. It groups `*_batch_presence_all` by batch for everyone.
- The run counts behind the cards are unscoped (1.3).
- Only `FourSnapshotComparisonRepository` is scoped.

**Fix:** for non-admins, join `<type>_batch_presence_all p` to `<type>_finding f ON f.id = p.finding_id` and apply the shared scope predicate (section 2.1).

**Why:** the presence table has no IP, app or owner column, so scope can only be applied through the finding row.

---

### 1.7 Auto-add owner emails as users with access  *(Backend)*

**Design**
1. **When:** after `reconcileAndActivate` succeeds in `ReportIngestionService.process`. `owner_email` is copied onto findings by `FindingReconciliationWorker`, not during enrichment.
2. **Users:** set-based insert of distinct emails as `PENDING` users (role `USER`, random unusable password hash, as `createUser` does).

```sql
insert into app_user (email, password_hash, full_name, role, status, created_at, updated_at)
select distinct lower(f.owner_email), :randomHash, lower(f.owner_email), 'USER', 'PENDING', now(), now()
from internal_va_finding f
where f.lifecycle_state='OPEN'
  and f.owner_email like '%@transunion.com'          -- vapt.security.allowed-email-domain
  and lower(f.owner_email) <> 'unidentified'
on conflict (email) do nothing;
```

   Column list is illustrative. Check `app_user` in `V1__baseline.sql`.
3. **Access:** add `or lower(f.owner_email) = lower(:userEmail)` to the shared scope predicate. It applies instantly, never goes stale, and creates no extra rows. The alternative is writing `user_scope` rows (email → IP). That is easier to show in the admin screen but can create 100k+ rows and goes stale when an owner changes.
4. **Activation:** there is no mailer in the code. Admin sees `/activate#token=…` links only. Auto-created users need either an "issue activation links" bulk action or SMTP.

**Guards**
- Never provision or scope on blank or `Unidentified` emails or IPs. The spec stores failed mappings as the literal `Unidentified`, so a scope on that value would expose all unmapped findings.
- Normalize email to lowercase and trim.
- "Login with KD": the app uses email + password. SSO or Windows-ID login is a separate change and does not exist yet.

---

### 1.8 Where enrichment / reconciliation / staging can be faster  *(Performance)*

**Measure first.** Stage durations are already stored in Import history, and enrichment logs `cachePrimeMs / enrichMs / writeMs`. Optimise the slowest stage first.

| Stage | Finding | Fix | Why |
|---|---|---|---|
| Reconciliation **[Verified]** | `FindingReconciliationWorker.process` is `@Transactional` over the whole run. It works per chunk through JPA entities (`findByIdentityIn`, `events.saveAll`, remediation lookups). | Set-based SQL: one `INSERT…SELECT` for NEW, one `UPDATE…FROM` joining staged rows to findings for CARRIED/REOPENED, one `UPDATE…WHERE NOT EXISTS` to close missing. Alternative: `JdbcTemplate.batchUpdate` with parallel chunks. | You already tried chunk sizes 500 and 1000 with no gain, which points at per-row ORM work, not chunk size. |
| Enrichment **[Verified]** | `execute` loads *all* source rows (`allSourceRows`) and *all* results (`allEntities`) before one bulk write. | Stream: read a page, enrich, write, repeat. Update progress per chunk. | Bounded memory, and it gives you the "x / y rows enriched" progress that is currently missing. |
| Enrichment | 4 threads × 2 concurrent imports, against a Hikari pool of 10. | Raise `VAPT_DB_POOL_MAX_SIZE` or lower the thread count. | Web requests can starve while an import runs. |
| Dashboard **[Verified]** | `reconcile` is called twice per load. All runs are loaded to find the latest. | One call, and a `findFirst…` query. | Wasted work on every dashboard open. |
| Search **[Verified]** | `lower(source_values) like '%q%'` is a full scan. | Search UID/display name only, or add a trigram index (`pg_trgm`). | Leading-wildcard `LIKE` cannot use a normal index. |

---

### 1.9 Excel export errors after some time  *(Backend)*

**Root causes [Verified]**
1. `ReportExportService.writeExcel` pages through `workspace.data(...)`. Each 1000-row page runs a full `count(*)` with the same WHERE as the page query, so a 5-lakh export does 500 counts.
2. `OFFSET` paging slows down on deeper pages (roughly O(n²) overall).
3. Comments and remediation are fetched per page.
4. `book.write(output)` runs only after all rows are done. No bytes reach the client for minutes, so a proxy or gateway idle timeout kills the connection. Spring's own async timeout is 10 min (`application.yml`).
5. `lower(col)=lower(?)` predicates cannot use the plain indexes (section 2.2).
6. Audit runs after the stream is written, so a failure there surfaces after the response has already started.

**Fix**
- Quick: keyset pagination (`where (sort_key, id) > (:lastKey, :lastId) order by … limit 1000`) and no count in export.
- Robust: make export a job. `POST /exports` returns a job id, the file is written to disk, the UI polls (as it does for imports), then downloads it.
- Optional: offer CSV for very large exports. Excel is capped at 1,048,576 rows per sheet.

**Why a job:** it makes the request short, so no proxy can time it out, and the user can leave the page.

---

## 2. Additional findings from the second pass

### 2.1 HIGH – Scope is implemented twice, and the second copy is in Java  **[Verified]**

SQL scope is repeated about 10 times in `FindingReadRepository` (and again in comment, remediation and four-snapshot repositories). **A second copy** lives in `UserScopeService.hasAccess`, which `FindingWorkflowService` uses for comment, remediation, history and RCA. It checks only IP and application.

**Consequence:** once you add owner-email scope in SQL, an owner will *see* a finding in the list but get 404 when opening its comments, history or remediation. Fixing only the queries from the plan would ship exactly that bug.

**Fix:** one `ScopePredicate` class that produces the SQL fragment, plus a Java `hasAccess(userId, email, finding)` that applies the same rule. Cover both with one test table of (user, finding, expected).
**Also update:** `existsCurrentContext`, `findCurrentAuthorizedFiltered`, `bulkAvailability`, `summarizeCurrentByAppTags`.

### 2.2 HIGH – Scope index cannot be used  **[Verified]**

The index is `idx_*_finding_scope (ip_address, application_name, app_tag)`, but every query uses `lower(f.ip_address)=lower(s.ip_address)`. A function on the column defeats a plain index. There is also no index on `owner_email`, which the new predicate needs.

**Fix (new migration, per report type):**
```sql
create index concurrently idx_internal_va_finding_ip_lower    on internal_va_finding (lower(ip_address));
create index concurrently idx_internal_va_finding_app_lower   on internal_va_finding (lower(application_name));
create index concurrently idx_internal_va_finding_owner_lower on internal_va_finding (lower(owner_email));
```
**Alternative:** store a normalised lowercase column at write time and index that. Simpler queries, one more column to maintain.

### 2.3 HIGH – A wrong "complete" upload can close every finding  **[Verified]**

Complete uploads close findings missing from the file (`vapt.reconciliation.close-missing-on-complete-snapshot=true`). A truncated file, a partial file with the box ticked, or the wrong report all close thousands of findings, and later uploads then log them as REOPENED. No confirmation exists.

**Fix / feature:** before reconcile, compare the row count with the previous complete report. If it drops by more than a threshold (e.g. 30–50%), pause in a "needs confirmation" state and show *"This will close N findings (X%)"* with Confirm / Cancel.

### 2.4 MEDIUM – Session fixation  **[Verified]**

`AuthenticationService.login` calls `getSession(true)` and sets the security context, but never rotates the session id. **Fix:** `httpRequest.changeSessionId()` when a session already exists, before storing the context.

### 2.5 MEDIUM – Default admin password  **[Verified]**

`application.yml` defaults `VAPT_ADMIN_INITIAL_PASSWORD` to `mk123`. Remove the default and fail startup in prod if it is unset (there is already a `ProdProfileFailFastTest` to build on).

### 2.6 MEDIUM – Report date vs server timezone  **[Inferred]**

The browser's `localDateInputValue()` is compared with the server's `LocalDate.now()`. If the server JVM runs in UTC and the user is in IST, an upload between 00:00 and 05:30 IST is rejected with "Report date cannot be in the future". Confirm the server zone. **Fix:** use one zone for date logic (`TimezoneUtils` exists), or accept today ±1 day.

### 2.7 MEDIUM – Reconciliation selection resets  **[Verified]**

In `Reconciliation`, the `useEffect` on `[initialData]` resets `selected` to the latest 4 on every dashboard reload. Changing any dashboard filter or refreshing after an import therefore wipes the user's report choice. **Fix:** only reset when the section changes or the selected ids no longer exist.

### 2.8 MEDIUM – Dashboard cache invalidation is incomplete  **[Verified]**

`UniversalDashboardCache` (60 s TTL) is invalidated only by reconciliation. Assigning or removing a user scope, changing remediation, or activating a new CMDB version leaves stale numbers for up to 60 s. **Fix:** call `invalidate(section)` in those paths, or put a scope-version number in the cache key.

### 2.9 LOW – Donut "Unspecified" filter  **[Verified]**

Clicking the "Unspecified" slice maps to `''`, which means "clear filter", so it can never be selected. Use a sentinel value such as `__UNSPECIFIED__` that the backend maps to `is null or = ''`. The centre label shows the generic "Filtered" instead of the selected value (Task 4 in the scope plan).

### 2.10 LOW – Import limiter is per instance  **[Verified]**

`ImportConcurrencyLimiter` is an in-memory `Semaphore`. It is fine for one server, but with two app instances the limit doubles. Use a DB advisory lock or a `batch status in (…)` check if you scale out.

---

## 3. What is already good (keep it)

- CSRF with a cookie token, and login lockout (5 attempts, 15 min).
- Spreadsheet formula-injection guard in the export (`safe()`).
- Out-of-scope finding ids return 404, not 403, which prevents id probing.
- Flyway migrations with `ddl-auto: validate`.
- "Not Applicable" is gone from remediation, and EUC asset type exists, per the specs.
- Audit events on login, export and workflow actions.
- Complete/partial upload model and pinned CMDB versions per enrichment run.

---

## 4. Feature ideas (optional)

1. **Import dry-run summary:** show "N new, N carried, N would close, N reopened" before committing. It builds on 2.3.
2. **Unmapped-findings report:** export all rows with `Unidentified` IP, owner or app, so the CMDB team can fix the source data. This also shrinks the unscoped bucket.
3. **Manager roll-up:** let CM4/CM5/CM6 emails see their reports' findings. This is a business decision, so check it with the VAPT owners first.
4. **My findings view:** default non-admins to their owned findings, and show their scope in the header so "why can't I see X" has an answer.
5. **Real SLA due dates:** the dashboard says it does not calculate SLA. `sla_due_at` already exists in the schema.
6. **Activation by email:** send the link instead of the admin copying it.
7. **Stuck-batch recovery on startup** (see 1.4).
8. **AppSec scoping by Primary Owner email.** It is admin-only today (`requireAppSecAdmin`).

---

## 5. Suggested order

1. **Scope foundation:** one `ScopePredicate` (SQL + Java) with owner email, `UserContext` gets email, functional indexes (2.1, 2.2, 1.7). Everything else depends on it.
2. **Current-data predicate** across tabs (1.5), and scoped reconciliation counts (1.6).
3. **Dashboard cleanup:** one source for cards, remove the auto 4-way comparison, two-report dropdowns, selection reset fix (1.2, 1.3, 2.7).
4. **Upload UX:** minimize now, async pipeline next (1.4), then the closure guard (2.3).
5. **Export job** (1.9).
6. **Performance** of reconciliation and enrichment (1.8), after measuring.
7. **Hardening:** session id, default password, timezone, cache invalidation (2.4–2.8).
8. **Table freeze CSS** (1.1) can go in any time. It is independent.

## 6. Test checklist

- Non-admin with IP scope only, app scope only, owner-only and no scope: Dashboard, Comments, Data, reconciliation chart, export, and open comments, history and remediation on a row. Check all of them, not just the lists.
- Finding with owner = user but IP/app not in scope: visible, and actions work.
- Finding with `Unidentified` IP or email: not visible to scoped users and creates no user.
- Upload with 3, 4 and 5 complete reports: no extra cards, selection persists across filter changes.
- Complete upload with half the previous row count: confirmation shown.
- 5-lakh export: first bytes or a job id within seconds; completes behind the enterprise proxy.
- Upload at 02:00 IST with the server in UTC.
