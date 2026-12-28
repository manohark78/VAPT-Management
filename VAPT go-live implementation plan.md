npm run # VAPT go-live implementation plan

For Manohar · 23 December 2026 · Based on the earlier backend/frontend code, your change summary, and VAPT\_Combined\_Deck.pptx. Your newest code has not been reviewed, and the Java snippets here are not compiled.

## 0. Settle these first

These change what the code must do. Get answers from your manager or the data owner.

| # | Question | What I found | Suggested answer |
| --- | --- | --- | --- |
| 1 | How is **Within / Out of SLA** decided? | The code stores no due date (`sla_due_at` is null on purpose) and nothing reads the `sla_policy` table. **The deck cannot be produced without this.** | Days per risk rating in `sla_policy`, counted from *First found* |
| 2 | Where does **AppSec Internal / External** come from? | The AppSec parser expects Record Id, Primary Owner, Title, Severity and Description. AppSec is also skipped by application-inventory enrichment, so it has no public-facing value. | Add a *Public Facing Application* column to the AppSec file |
| 3 | Which **cover page**? | Your combined deck has no company cover. Slide 1 is the accountability summary. | Add your fixed first page to the template |
| 4 | **Number format**? | Slide 2 shows 1,93,002 and slide 7 shows 131,671. | One format everywhere |
| 5 | Who may **edit a comment**? | Anyone with access to the finding. | Author only; admin may delete |

**The sample deck does not add up, so check the real figures before presenting.** The Server card says 56,159 within SLA on 12 Nov, its severity table says 58,549 and its environment rows sum to 58,139. GCP environment rows for 12 Nov within SLA sum to 9,119 against a total of 13,019. Generated slides must be checked automatically (section 9.8).

## 1. Order of work

| Step | Work | Blocks release? |
| --- | --- | --- |
| 1 | Build, test, migration check | Yes |
| 2 | Production configuration | Yes |
| 3 | Comment ownership and concurrency | Yes |
| 4 | API error codes | Yes |
| 5 | Verify background jobs | Yes |
| 6 | Safe publishing of imports | Yes, or use the stopgap |
| 7 | SLA and exposure rules | Yes, for PPT |
| 8 | PPT export and executive view | If leadership needs it at launch |
| 9 | Performance tuning | After measuring |

Steps 7 and 8 depend on each other in that order. Do one step, test it, commit, then move on. That keeps any breakage easy to trace.

## 2. Build and configuration

### 2.1 Build first

1. Run `mvn clean verify` in the backend folder. IntelliJ’s bundled Maven works.
2. Run V1 to V11 on an empty PostgreSQL database, then on a copy of one that already has data. The second run catches migrations that fail on existing rows.
3. Never edit a migration that has already run. Add a new one, because Flyway compares checksums.

### 2.2 Production settings

**Why:** today the default profile is `dev`, so a missed setting starts an embedded database that looks healthy and holds no real data.

- Remove `spring.profiles.default: dev` and set `SPRING_PROFILES_ACTIVE=prod` on the server. Developers set `dev` in their run configuration.
- Mark the embedded PostgreSQL dependencies as test scope, and move the dev embedded setup with them or into a Maven dev profile.
- Set secure cookies in `application-prod.yml`:

```yaml
server:
  servlet:
    session:
      timeout: 30m
      cookie:
        secure: true
        http-only: true
        same-site: lax
```

- Serve only over HTTPS. Behind a proxy, set `server.forward-headers-strategy: framework`.
- Keep database passwords in environment variables or your secrets tool.
- Put upload, export and template folders on a persistent disk.
- Run **one application instance**. Sessions, the import limiter, locks and the dashboard cache are in memory. Running two needs shared sessions and database-based locks.
- Schedule `pg_dump` and **restore it once** to prove it works.

**Edge cases:** disk full during upload (return a clear error and delete the partial file); database restart (the worker retries, not crashes); bootstrap admin password left set after first start (remove it).

## 3. Comments, remediation and RCA

### 3.1 Concept

**MVCC** lets readers see committed data without blocking writers. It does not stop two people overwriting each other. **Optimistic locking** does: each row has a version, and a save succeeds only if the version is still the one the user saw. **Pessimistic locking** (`FOR UPDATE`) makes the second request wait.

Use optimistic for human edits, because a user may keep a dialog open for minutes and you cannot hold a database lock that long. Use pessimistic for short server-side check-then-write steps.

### 3.2 Comment edit and delete

```sql
-- V12__comment_version.sql
ALTER TABLE finding_comment ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
```

Check the table name against V1. Add `@Version private Long version;` to `FindingComment`, return it in the DTO and have the UI send it back.

```java
if (!actor.actorId().equals(comment.getActorUserId()))
    throw new AccessDeniedException("Only the author can edit this comment");
if (!Objects.equals(expectedVersion, comment.getVersion()))
    throw new ConflictException("This comment changed. Reload and try again.");
```

Adapt `ConflictException` to its real constructor. **Why the explicit comparison:** the server loads a fresh row on every request, so `@Version` alone only catches two transactions that overlap, not a stale screen. For delete, allow the author or an admin, and hide the buttons in the UI too (the server check is still the real one).

### 3.3 Remediation

```java
@Query(value = "select id from finding where id = :id for update", nativeQuery = true)
UUID lockFinding(UUID id);
```

Use your actual per-report table. Inside one `@Transactional` method: lock the finding, read the latest action ID, compare it with the client’s, then insert. The alternative, a unique index on `(finding_id, previous_action_id)`, also works but needs a new column and special handling for the first action.

**Bulk updates:** lock findings in ID order so two bulk requests cannot deadlock. Decide between all-or-nothing (simpler, recommended) and reporting skipped rows.

### 3.4 RCA review

```sql
UPDATE finding_rca SET status = ?, reviewed_by = ?, reviewed_at = now()
WHERE id = ? AND status = 'PENDING';
```

Zero rows updated means someone else reviewed it: return 409. For double submission, add a unique index on the reopen event for rows in PENDING or APPROVED.

### 3.5 Double submit

Disable the button while saving. For comments, also send an `Idempotency-Key` header (a UUID created when the dialog opens), store it in a unique column and return the existing comment on a repeat. A disabled button alone does not cover network retries.

**Edge cases:** edit after delete; empty or over 10,000 characters; user loses scope while the dialog is open; false positive approved while the owner adds a date; finding closes by import while being edited.

## 4. API errors

**Why:** the catch-all handler turns client mistakes into 500, which hides real server faults.

```java
@ExceptionHandler(ResponseStatusException.class)
ResponseEntity<ApiResponse<Void>> status(ResponseStatusException ex) {
    String id = getCorrelationId();
    ApiError e = ApiError.of("REQUEST_REJECTED", ex.getReason(), id);
    return ResponseEntity.status(ex.getStatusCode()).body(ApiResponse.error(e, id));
}
```

Add handlers the same way:

| Situation | Status |
| --- | --- |
| Missing or wrongly typed parameter, bad JSON | 400 |
| Not logged in / not allowed | 401 / 403 |
| Unknown or out-of-scope ID | 404 |
| Wrong method | 405 |
| Stale version, `OptimisticLockingFailureException`, duplicate key | 409 |
| File too large / wrong type | 413 / 415 |
| Valid request, bad file content | 422 |
| Import or export already running | 429 |

The UI should handle 401 (go to login), 409 (reload the row, keep the typed text) and 429 (show what is running). Never return stack traces or SQL.

## 5. Background jobs

You have built these. Verify each point.

**States:** `QUEUED → RUNNING → COMPLETED` or `FAILED`; exports also `EXPIRED`.

**Claim a job atomically:**

```sql
UPDATE export_job SET status = 'RUNNING', heartbeat_at = now()
WHERE id = (SELECT id FROM export_job WHERE status = 'QUEUED'
            ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1)
RETURNING *;
```

Match your V11 column names. `SKIP LOCKED` means two workers never take the same job. Kafka or RabbitMQ would add a server to operate for a few jobs a day.

- **Heartbeat:** update every 30 seconds; a RUNNING job silent for several minutes is stale. Do not judge by total duration, since a large import is legitimately long.
- **Ownership:** status and download check the job’s user. Return 404 to others.
- **Scope:** store the filters, and reapply the user’s scope when the job runs. If scope changes later, expire that user’s files.
- **Files:** write to `.part`, rename when complete, delete after 24 hours. A half file must never be downloadable.
- **Limits:** one active export per user, a small global number.
- **Excel:** read with keyset paging (`WHERE id > :lastId ORDER BY id LIMIT 1000`) in place of OFFSET, inside one `REPEATABLE READ` read-only transaction so all pages show the same moment. Keep the formula-injection guard. Stop with a clear message above 1,048,575 rows. Align AppSec export columns with its Data tab.

**SSE or polling?** Keep polling every few seconds and stop on a final state. SSE is worth adding only if many users watch live progress.

**Edge cases:** restart while queued; double-click upload; same file uploaded twice (compare a SHA-256 hash and warn); user deactivated with a queued job; browser closed (the job continues).

## 6. Safe publishing of imports

### 6.1 The problem

Reconciliation commits each chunk into the live findings tables. A failure leaves the report half old and half new, and uploading again does not undo it.

**First, today:** keep the resume-from-checkpoint path. If your new startup recovery marks a RECONCILING import as FAILED, change it to RESUMABLE.

### 6.2 Stopgap if release is very close

While a report has an import in RECONCILING or RESUMABLE, show a banner (*Update in progress, figures are incomplete*), block PPT and Excel export and block edits for that report. Upload outside office hours. This hides the risk without removing it.

### 6.3 Proper fix: stage, then publish

1. A migration creates staging tables for each report type: findings, events, changes and presence, keyed by `batch_id`.
2. The chunk worker writes **only to staging**, still committing per chunk, so resume works.
3. Missing findings are computed with one set-based query and staged too.
4. Publish in **one** transaction: take the section lock, upsert into live, insert events and presence, write summary statistics (section 8.3), mark the batch COMMITTED.
5. Clear the dashboard cache after commit, then delete staging rows.

```sql
INSERT INTO wiz_va_finding (id, uid, risk_rating, lifecycle_state, last_seen_batch_id)
SELECT id, uid, risk_rating, lifecycle_state, batch_id
FROM wiz_va_finding_staged WHERE batch_id = ?
ON CONFLICT (id) DO UPDATE SET
  risk_rating = excluded.risk_rating,
  lifecycle_state = excluded.lifecycle_state,
  last_seen_batch_id = excluded.last_seen_batch_id;
```

This shows only a few columns; list all report-derived ones. Do not overwrite user-owned data.

**Alternative:** one transaction for the whole import is less code, but it holds locks for many minutes and loses all progress on failure.

**Edge cases:** foreign keys that expect the finding to exist already; an admin closing a finding during an import (block it for that report); duplicate or missing UID; first ever baseline; partial report (must not close missing findings); a complete report that is suspiciously small, for example under half the previous one (ask for confirmation before closing thousands); older report date (reject); publish fails (staging stays, retry).

**Test:** kill the app halfway. The dashboard must show exactly the old figures. Resume, and it must show exactly the new ones.

## 7. SLA, exposure and definitions

Put each rule in one Java class used by dashboard, Excel and PPT, so they cannot disagree.

```java
enum Exposure { INTERNAL, EXTERNAL, UNCLASSIFIED }

static Exposure exposure(String raw) {
    if (raw == null) return Exposure.UNCLASSIFIED;
    return switch (raw.trim().toLowerCase(Locale.ROOT)) {
        case "internal", "intranet" -> Exposure.INTERNAL;
        case "external", "both", "internet" -> Exposure.EXTERNAL;
        default -> Exposure.UNCLASSIFIED;
    };
}
```

An enum with three values is safer than a boolean, because blank or *Unidentified* must not silently count as Internal. Show the unclassified count. If the real column holds Yes/No, you need that mapping confirmed.

**SLA:** `due = firstFound + days(reportType, rating)`. Out of SLA when the report date is after `due`; on the due date is still within. No first-found date or no policy means **SLA unknown**, never *Within*. Let admins edit the days, and audit changes. A reopened finding needs a decision: keep the original date (recommended) or restart.

| Term | Definition |
| --- | --- |
| Baseline | Open findings in the chosen earlier report |
| Remediated | Baseline findings no longer open in the current report |
| New | Open now and not in the baseline |
| Still open | Baseline − Remediated + New |
| Response | A remediation date, validation request (*Remediated* action) or false positive raised |
| Date missed | Given date has passed and the finding is still open |
| Owner | Owner email, else Owned By, else Unassigned; AppSec uses Primary Owner |

The sample slides treat *Still open* as baseline minus remediated. That is only true with no new findings, so show New in the subtitle.

## 8. PPT export design

### 8.1 Concept: template for looks, code for data

Colours, fonts, positions and the cover live in a `.pptx` template you can edit in PowerPoint. Code finds named shapes and fills them. A design change then needs no Java change. The alternative, drawing every box with coordinates, means a release for every visual tweak.

### 8.2 Template slides

| Key | Slide | From your deck | Repeats |
| --- | --- | --- | --- |
| `cover` | Your fixed first page | Not in the file | Once, only the date changes |
| `accountability` | Who is holding the risk | 1 | Once |
| `internal.overview` | Internal VA totals and four asset cards | 2 | Once |
| `internal.asset` | Environment and severity tables | 3 (delete 4 to 6) | Cloned per asset group |
| `summary.wiz_va` | Remediation summary | 7 | Once |
| `summary.gcp_va` | Remediation summary | 8 | Once |
| `summary.verizon_network_pt` | Remediation summary | 9 | Once |
| `summary.verizon_gcp_pt` | Remediation summary | 10 | Once |
| `appsec.internal` | AppSec summary | 11 | Once |
| `appsec.external` | Same layout | Duplicate 11 | Once |

Each summary stays a physical slide because it holds native charts, which are hard to clone correctly in Apache POI. The asset slide has only tables and shapes, so cloning is safe.

**Prepare the template:**

1. Remove every *SAMPLE DATA* badge and replace sample values with `-`.
2. Open Home → Select → Selection Pane and name each changing shape: `title`, `asof`, `kpi.baseline`, `kpi.remediated`, `kpi.open`, `kpi.noResponse` (plus `.sub` lines), `chart.severity`, `chart.status`, `table.owners`, `sowhat`.
3. On each slide, name one static shape `slide.<key>`, for example `slide.summary.wiz_va`.
4. Keep each value in one text box. Names are more reliable than `{{tokens}}`, which PowerPoint often splits into several text runs.

### 8.3 Where numbers come from

Live tables hold only the current state, so a baseline by asset and SLA cannot be read from them later. At publish time, store one summary:

```sql
CREATE TABLE report_batch_stats (
  batch_id uuid NOT NULL, report_type varchar(40) NOT NULL,
  asset varchar(120) NOT NULL, environment varchar(500) NOT NULL,
  rating varchar(120) NOT NULL, sla_state varchar(10) NOT NULL,
  exposure varchar(12) NOT NULL, finding_count bigint NOT NULL,
  PRIMARY KEY (batch_id, asset, environment, rating, sla_state, exposure)
);
```

Use `Unidentified` rather than null. The export then reads a few hundred rows instead of five lakh. For imports made before this exists, backfill only if history is complete; otherwise print **N/R**, never 0.

Owner response and remediation status are read live. Print both dates in the footer: *SLA as of report date; responses as of export time*. Read everything inside one `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)` method, so all slides describe the same moment.

### 8.4 Classes

| Class | Job |
| --- | --- |
| `DeckDataService` | Queries and returns Java records. No POI |
| `DeckValidator` | Checks totals |
| `DeckRenderer` | Fills the template. No SQL |
| `DeckNarrative` | Builds headlines and *So what* text |
| `DeckFormat` | Numbers, dates, percentages |

Splitting them lets you test numbers without opening PowerPoint.

## 9. PPT implementation

### 9.1 Request and access

`GET/POST /api/exports/pptx` with `baselineDate` and `currentDate`, run as an export job like Excel. One combined deck covers all reports. By default each report uses its latest two complete snapshots, so dates can differ between reports: print each slide’s own dates.

Allow **ADMIN and EXECUTIVE** only. The stored statistics are organisation-wide, so a scoped user would see everyone’s data. Add `EXECUTIVE` to the controller and the UI button.

### 9.2 Configuration

```yaml
vapt:
  export:
    pptx-template: ${VAPT_PPTX_TEMPLATE}
  deck:
    top-owners: 5
    environment-order: [PROD, UAT, STG, DR, QA, DEV]
    asset-groups: [Server, GCP/Cloud, Network, EUC]
    rating-order: [Critical, Emerging threat, High, Medium, Low]
    amber-from: 55
    green-from: 75
```

At startup, open the template and check that every slide key and shape name exists. A renamed shape should fail then, not during a CTO review.

### 9.3 Fill text without losing style

```java
static XSLFShape shape(XSLFSlide slide, String name) {
    return slide.getShapes().stream()
        .filter(s -> name.equals(s.getShapeName()))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("Missing shape: " + name));
}

static void setText(XSLFTextShape box, String value) {
    List<XSLFTextRun> runs = box.getTextParagraphs().stream()
        .flatMap(p -> p.getTextRuns().stream()).toList();
    if (runs.isEmpty()) { box.setText(value); return; }
    runs.get(0).setText(value);
    runs.stream().skip(1).forEach(r -> r.setText(""));
}
```

Writing into the first run keeps its font and colour; `box.setText` can reset them. Keep grouped shapes ungrouped, or search groups recursively.

### 9.4 Tables

Put the maximum number of rows in the template (for owners 5; for environments about 8), fill them, then remove unused rows from the bottom with `table.removeRow(i)`. Added rows would lose the styling.

- Environment rows must include **every** value, with leftovers merged into *Others*, plus a Total row. Then rows always add up.
- Severity table: add **Low** (your deck omits it) or footnote that the total includes it.
- Status colours (red *No response*, amber *Date missed*, green *Date given*) are set in code on the run.

### 9.5 Charts

```java
static void fill(XSLFChart chart, String[] cats, Integer[] values) throws Exception {
    int n = cats.length;
    var c = XDDFDataSourcesFactory.fromArray(cats,
        chart.formatRange(new CellRangeAddress(1, n, 0, 0)), 0);
    var v = XDDFDataSourcesFactory.fromArray(values,
        chart.formatRange(new CellRangeAddress(1, n, 1, 1)), 1);
    for (XDDFChartData data : chart.getChartSeries()) {
        data.getSeries(0).replaceData(c, v);
        chart.plot(data);
    }
}
```

Find each chart by its frame name (on recent POI, `XSLFGraphicFrame.getChart()`). This also updates the embedded sheet, so *Edit data* in PowerPoint shows real numbers. Bar colours are set per position, so keep a fixed category order per report and send 0 for a missing category. Prove this on one slide before building the rest.

### 9.6 Repeating, removing and ordering

```java
XSLFSlide copy = deck.createSlide(prototype.getSlideLayout());
copy.importContent(prototype);
deck.setSlideOrder(copy, position);
```

Clone the asset prototype once per asset with data, then remove the prototype with `deck.removeSlide(index)`. Find slides by key, never by fixed number. For a report with no data, keep its slide with *No report uploaded*, so nobody assumes zero risk.

### 9.7 Slide by slide

| Slide | Fill | Rules |
| --- | --- | --- |
| Accountability | Open, no response, response % per report; top owners across reports | Include AppSec. Colour by thresholds. Owners ranked by open with no response |
| Internal overview | Total, within, out, change; four asset cards | Add *SLA unknown* and *Unidentified asset* footnotes so totals reconcile |
| Asset detail | Environment by SLA, severity by SLA, both dates | Arrows compare the two values; no arrow if unchanged |
| Report summary | Baseline, remediated, still open, no response, two charts, owners, *So what* | Show New; remediation rate = remediated ÷ baseline |
| AppSec internal / external | Open, out, within, no response, charts, owners | Same code, filtered by `Exposure`; footnote unclassified |

**Headlines** come from rules, for example on out-of-SLA change: falls of 40% or more, *nearly halved* only between 45% and 55%, *down x%*, *up x%*, or *unchanged*. Name an asset as the exception only if it moved against the total. Handle grammar (*1 has not*, *2 have not*) and *top N* where fewer than five owners exist.

### 9.8 Validate before rendering

- within + out + unknown = total
- asset totals = report total
- environment rows = severity table total
- severity chart sum = still open; status chart sum = still open
- baseline − remediated + new = still open
- internal + external + unclassified = AppSec total

If a check fails, fail the job with the name of the check. A missing deck is better than a wrong one.

Remediation status needs one bucket per finding: take the latest action (*No status, Date given, In validation, False positive raised*). Decide whether an **approved** false positive leaves *Still open*; I suggest showing it separately and excluding it.

### 9.9 Edge cases

| Case | Handling |
| --- | --- |
| Only one report uploaded | Current values; baseline and change show N/R |
| Baseline is zero | Percentages show N/A, never divide by zero |
| Selected date has no report | Reject and list available dates |
| Baseline later than current | Reject |
| Partial report | Do not use it for comparison |
| Import running | Use the last published data, or block under the stopgap |
| New environment or asset value | Goes to Others, with a logged warning |
| Very long owner name | Truncate with an ellipsis |
| Millions in a KPI box | Test the widest number for overflow |
| AppSec has no items on one side | Keep the slide and show 0 |
| Template missing or broken | Fail with a clear message; never produce a blank deck |

Write the whole file to disk before marking the job COMPLETED. Audit who exported, with which dates.

### 9.10 Build in this order

1. Template loads and the cover date changes.
2. One summary slide with fake Java data.
3. Real queries and validation for that report.
4. The other summaries and AppSec.
5. Internal VA overview and cloned detail slides.
6. Accountability and headlines.

Open the output in real PowerPoint after each step.

## 10. Executive view

Show, per report: open, out of SLA, change since baseline, no-response %, and dates missed; then top owners, a trend of the last six reports, and AppSec Internal/External. Add a *data as of* date and the PPT button. Use `DeckDataService` for these numbers so screen and slides always match. Read-only: check that every write endpoint returns 403 for this role.

## 11. Performance

Measure before changing. Upload a 1.5 lakh and a 5 lakh file and record the `CACHE_PRIME`, `LOAD_SOURCE_ROWS`, `PARALLEL_ENRICH`, `BULK_WRITE` and reconciliation log timings.

| Change | Why | Cost or limit |
| --- | --- | --- |
| Set `vapt.reconciliation.batch-size` to 1000 for prod and compare | Prod appears to use 250 | More memory per chunk |
| `ANALYZE` staging tables after loading | Gives the query planner real row counts | Small |
| Set-based reconciliation in SQL | Removes Java row-by-row work | Biggest rewrite |
| `COPY` for staging | Faster than batched inserts | PostgreSQL-specific |
| `pg_trgm` index for search | `LIKE '%x%'` cannot use a normal index | Slower writes, needs the extension |
| Keyset paging on Data tab | OFFSET slows on deep pages | No jumping to page N |

Use `EXPLAIN (ANALYZE, BUFFERS)` on slow queries and add only the indexes it justifies.

## 12. Release checklist

**Roles**

- A user cannot see or change anything outside their scope, including by editing IDs in the URL, export files and filter lists.
- Removing a scope takes effect immediately; check the 60-second dashboard cache.
- AppSec stays admin-only for row data.

**Concurrency**

- Two browsers edit one comment: the second gets 409.
- Two admins review one RCA: one succeeds.
- Two uploads at once: one queues or gets 429.

**Failure**

- Kill during import and during export; restart.
- Stop PostgreSQL mid-request.
- Upload an empty file, wrong columns, a renamed .exe, a duplicate, an oversized file.

**Numbers**

- For one report, match dashboard, Excel row count, PPT and a manual SQL count.

**Go live**

1. Back up the database and note the current build.
2. Deploy to UAT with a production-like copy and get sign-off.
3. Deploy, check `/actuator/health`, log in with each role, run one export.
4. **Rollback:** restore the old build and the backup together, since migrations do not reverse themselves.

## 13. Likely review questions

| Question | Short answer |
| --- | --- |
| Why optimistic locking for comments? | People hold dialogs open; database locks cannot be held that long |
| Why a database queue, not Kafka? | Few jobs a day; no extra server |
| Why staging tables? | Readers see old or new data, never a mix, and resume still works |
| Why a PPT template? | Design changes without a release |
| Why store batch statistics? | Past values are not in live tables, and export stays fast |
| Why one app instance? | Locks, sessions and cache are in memory |
