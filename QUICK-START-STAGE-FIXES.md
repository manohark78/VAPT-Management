# ⚡ Quick Start: Stage Details Fixes

## 🎯 What Was Fixed

1. **Added Close Button** - You can now close stage details without closing the entire modal
2. **Added Continue Button** - Resume pending RECONCILING stages directly from stage details

---

## 🚀 Build & Deploy

```powershell
# 1. Build frontend (from frontend directory)
cd c:\Users\Manohar\Development\VAPT-Management\frontend
npm run build

# 2. The build automatically syncs to vapt-management-web-service/src/main/resources/static

# 3. Restart the VAPT backend through its normal terminal or service controls if you want to verify it in the browser.
# Stop only the VAPT backend process; leave unrelated Java processes running.
cd c:\Users\Manohar\Development\VAPT-Management\backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

---

## ✅ Quick Test

1. **Open browser:** http://localhost:8080
2. **Login as admin**
3. **Navigate:** Report Section → History
4. **Click:** "Stage details" on any batch
5. **Verify:** ✓ Close button appears in header
6. **Click:** Close button
7. **Verify:** ✓ Details collapse

### Report snapshot and count consistency

Each new report upload is the authoritative full report for that section; the upload dialog has no full/partial toggle. When reconciliation commits, findings that do not appear in the new report are marked closed. Open findings and dashboard risk/compliance/distribution charts then count the same open population. The historical accepted-rows chart remains an import-row measure, so rejected or unmatched source rows can make that history count differ from canonical findings.

To check the workflow, upload a report that omits a previously open finding, wait for batch status `COMMITTED`, then confirm that the omitted finding appears as closed and that the Open findings metric matches the total of the dashboard's current open-finding charts. If a batch remains `RECONCILING`, open Import history → Stage details → Continue and wait for it to commit before checking the dashboard.

For a large import, use the dev profile and inspect the backend log for reconciliation checkpoints with `chunkRows=1000` and periodic `operation=finding.reconciliation event=progress` records. Progress logging is visibility into completed work; it does not promise a particular completion time.

### Test Continue Button:

1. **Find:** A batch with status = RECONCILING (retryable paused imports retain this status)
2. **Click:** "Stage details"
3. **Look for:** RECONCILING stage with PENDING status
4. **Verify:** ✓ "Continue" button appears
5. **Click:** Continue
6. **Verify:** ✓ Button shows "Continuing…"
7. **Wait:** Process completes
8. **Verify:** ✓ Batch changes to COMMITTED

---

## 📸 Visual Guide

### Before (No close button):
```
┌──────────────────────────────────────────┐
│ CSV · 1234.5 KB · 185000 rows processed │  ← No way to close!
├──────────────────────────────────────────┤
│ Stage Details...                         │
└──────────────────────────────────────────┘
```

### After (With close button):
```
┌──────────────────────────────────────────┐
│ CSV · 1234.5 KB · 185000 rows      [Close] │  ← New!
├──────────────────────────────────────────┤
│ Stage Details...                         │
└──────────────────────────────────────────┘
```

### Continue Button (New Actions column):
```
Stage       │ Status  │ Actions
────────────┼─────────┼────────────
VALIDATING  │ DONE    │
STAGING     │ DONE    │
ENRICHING   │ DONE    │
RECONCILING │ PENDING │ [Continue]  ← New!
```

---

## 🔧 Technical Details

### Files Modified:
- ✅ `vapt-management-web-app/src/features/reports/ReportSectionPage.tsx`
- ✅ `vapt-management-web-app/src/index.css`

### Backend Endpoint Used:
- `POST /api/reports/{reportType}/imports/{batchId}/reconciliation/retry`

### Why Only RECONCILING?
- Backend only supports resuming RECONCILING stage
- ENRICHING failures cannot be retried (they clean up and fail)
- This is by design in `ReportIngestionService.java`

---

## 🐛 Troubleshooting

### Build fails?
```powershell
# Retry the frontend build first; installed dependencies are kept.
cd vapt-management-web-app
npm run build
```

### Changes not showing?
```powershell
# Hard refresh browser: Ctrl+F5
# Or clear cache and reload
```

### Continue button not working?
- Check backend logs for errors
- Verify batch status is RECONCILING
- Verify stage status is PENDING
- Check browser console for errors

---

## 📋 Related Docs

- `FRONTEND-FIXES-STAGE-DETAILS.md` - Full technical documentation
- `QUICK-FIX-RECONCILIATION.md` - Performance optimization
- `RECONCILIATION-ANALYSIS.md` - Complete analysis

---

**Status:** Frontend tests passed (10/10), production build passed, backend package passed, snapshot integration passed (2/2), and performance suite passed (7/7) with `chunkRows=1000`; manual browser interaction remains a separate check.  
**Next:** Use the browser steps above to verify the close and resume controls against a running dev backend





You are working on my Spring Boot 4.1.2 / Java repo "VAPT-Management" (vapt-management-web-service/ folder). Dev DB is H2 (file), UAT/prod is PostgreSQL. 6 report types: internal_va, gcp_va, wiz_va, verizon_network_pt, verizon_gcp_pt, appsec_findings_pt. Reconciliation is O(N^2): 500 rows = 707 rows/s, 185k rows = ~10 rows/s.

GOAL: apply ALL changes below in ONE pass, with identical business output (same findings, classifications, lineage links). These are performance-only changes.

STEP 0 - SAFETY NET (before any edit)
- Create git branch perf-fix-one-go.
- Run `mvn test` and note which tests already fail (baseline).
- Using an import file of about 20k rows, run import + enrichment + reconciliation on a fresh H2 DB. Save these numbers to baseline.txt: count of findings per lifecycle_state, count of rows per classification in <type>_batch_presence, count of <type>_finding_change rows, count of lineage rows where finding_id is not null, and total reconciliation durationMs.

CHANGES

1. linkFindings is O(N^2) (CRITICAL)
- enrichment/repository/ReportRecordEnrichmentRepository.java, method linkFindings(ReportType, UUID batchId, Map<Integer,UUID>).
- Now: update <type>_enrichment_lineage set finding_id=? where batch_id=? and source_row_number=?. Only index with batch_id is (batch_id, run_id), so every row update scans the whole batch.
- Change to: where run_id=? and batch_id=? and source_row_number=? and pass enrichmentRunId (uses existing unique constraint uq_*_lineage_target (run_id, source_row_number, target_ordinal), no migration needed). Keeping batch_id in the predicate keeps the old safety semantics.
- Caller: finding/service/FindingReconciliationWorker.java (~line 210). Pass enrichmentRunId; if it is null the map is empty, so skip the call.

2. countIdentities scans the whole batch on every chunk
- FindingReconciliationWorker (~line 122) and ingestion/repository/ReportImportRecordRepository.java countIdentities.
- Compute the set of duplicate identities ONCE per run: select <stageIdentityColumn> from <type>_stage where batch_id=? and <col> is not null group by <col> having count(*)>1 (same pattern as scrubDuplicateSourceValues). Do it in FindingReconciliationService.processUntilComplete (so resume also works) and pass it to worker.process(). Per chunk, replace countByIdentity logic with a set lookup: duplicate if in the set, valid otherwise. Keep MISSING_UID / DUPLICATE_UID classification exactly the same.

3. Flyway target
- application.yml:21 and application-postgresql.yml:25 use target: ${VAPT_FLYWAY_TARGET:4}. First check flyway_schema_history on my DB. If V5 was never applied anywhere, delete the redundant lineage index lines from V5 in both h2/ and postgresql/ folders (it duplicates the unique constraint), then change the default target to "latest". If V5 was already applied, do NOT edit it; only change the target. Check the test yml files too.

4. H2 cache
- application-dev.yml line 3: add ;CACHE_SIZE=262144 to the H2 URL. Note in README that the JVM needs -Xmx2g or more.

5. Duplicate JSON payload
- enrichment/service/ReportToCmdbEnrichmentService.java toEntity (~line 501): remove enriched.put("inventory", inventoryValues). First grep backend, frontend, tests and golden files for "inventory" key readers. If something reads it, stop and tell me.

6. Dead code
- Delete enrichment/service/EnrichmentRunCache.java (582 lines) only after grep proves nothing references it.

DO NOT TOUCH: reconciliation classification logic, TRACKED_FIELDS, mergeDiagnostics, findOpenMissingFromBatch, enrichment matching logic, memory/transaction design of enrichment.

RULES
- For every change explain: why this change, what the alternative was and why not chosen.
- Add tests: (a) linkFindings sets finding_id only for the intended run, (b) the duplicate-identity set gives the same MISSING_UID/DUPLICATE_UID outcomes as before.

FINAL VERIFICATION (mandatory)
- Run `mvn test`. Compare with the baseline failures. Any NEW failure must be fixed or reported.
- Re-run the same 20k-row import on a fresh H2 DB and compare every number to baseline.txt. All counts must be identical. Only the duration should drop.
- Run EXPLAIN for the new linkFindings update and show it uses the uq_*_lineage_target index.
- Output: list of changed files, a before/after table, and anything you were unsure about.
