# ⚡ URGENT: Quick Fix for Reconciliation Performance

**Problem:** Reconciliation of a large import is taking hours.  
**Quick Fix:** Use 1,000-row reconciliation chunks in the dev profile.  
**Effect:** About 4x fewer source chunks than the 250-row default. This reduces checkpoint and query round trips; elapsed-time improvement depends on the database and import data.

---

## ✅ Fix Applied

**File:** `application-dev.yml`

**Added:**
```yaml
vapt:
  reconciliation:
    batch-size: 1000  # Changed from default 250
```

---

## Build and apply

```powershell
# 1. Rebuild (configuration changed)
cd c:\Users\Manohar\Development\VAPT-Management\backend
mvn clean package

# 2. Stop only the VAPT backend process using its normal service/terminal controls.
# Do not stop unrelated Java processes.

# 3. Restart the backend with the dev profile
java -Xmx4g -Xms2g -jar target\vapt-management-0.0.1-SNAPSHOT.jar --spring.profiles.active=dev

# 4. Retry the import from the application after confirming the backend is healthy.
```

---

## ✅ Verify Fix

The dev profile sets `vapt.reconciliation.batch-size: 1000`. During reconciliation, logs should show:
```
operation=finding.reconciliation event=checkpoint ... phase=SOURCE ... chunkRows=1000
operation=finding.reconciliation event=progress ... rowsProcessed=10000 totalRows=185000 percentComplete=5.4 ...
```

The `chunkRows` value confirms the reconciliation setting is active. Progress summaries are emitted every ten chunks and on the final source chunk.

---

## 📊 Expected Results

### Before Fix:
- Chunk size: 250 rows
- Source chunks for 185k accepted rows: about 740

### After Fix:
- Chunk size: 1000 rows  
- Source chunks for 185k accepted rows: about 185

The chunk count falls by about 4x. Do not infer a 4x wall-clock speedup from chunk count; measure an import on the target database.

---

## ⚠️ This Is a TEMPORARY Fix

The quick fix lowers the number of source chunks and progress logs show how the run advances. It does not establish a new wall-clock target. Use the next large import as a benchmark before planning query, flush, or database changes.

See `RECONCILIATION-ANALYSIS.md` for full analysis.

---

**Last Updated:** 2026-12-10  
**Status:** Dev configuration applied. Latest verification: frontend tests 10/10; frontend build passed; backend package passed; snapshot integration 2/2; performance suite 7/7. Logs confirmed `chunkRows=1000` across all six report types and showed aggregate progress. The full backend suite was not rerun for this change; an earlier workspace run reported failures in unrelated test groups.  
**Next Step:** Restart the dev backend and measure a real large reconciliation. Compare elapsed time on the same database and dataset before estimating the speedup.
