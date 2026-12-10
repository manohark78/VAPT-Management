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

# 2. The build automatically syncs to backend/src/main/resources/static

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
- ✅ `frontend/src/features/reports/ReportSectionPage.tsx`
- ✅ `frontend/src/index.css`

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
cd frontend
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

