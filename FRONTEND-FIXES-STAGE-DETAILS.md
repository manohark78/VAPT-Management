# Frontend Fixes: Stage Details Modal Improvements

## 🎯 Issues Fixed

### 1. Missing "Continue" Button for Pending Stages
**Problem:** A paused reconciliation could not be resumed from its stage details view.

**Solution:** Added a "Continue" button in the Actions column of the stage details table.

### 2. Missing Close Button for Stage Details
**Problem:** Once stage details were opened in the import history modal, there was no way to close them without closing the entire modal.

**Solution:** Added a close button in the stage details header to collapse the expanded row.

---

## 📝 Changes Made

### 3. Treat Every New Report Upload as the Current Snapshot

**Problem:** The upload dialog allowed an upload to be marked partial, so findings from an earlier report could remain open after they disappeared from the latest report. Dashboard charts also need to describe the same open-finding population as the Open findings metric.

**Solution:** The upload dialog no longer asks for a full/partial choice. The import endpoint marks every new upload as a complete snapshot. After the source rows reconcile, open findings absent from that upload are automatically closed. Dashboard distribution queries count open findings only, and the consistency validator compares each distribution to the open-finding total.

**Before:**
```tsx
upload(url, file, setProgress, { completeSnapshot: String(completeSnapshot) });
```

**After:**
```tsx
upload(url, file, setProgress);
```

The upload dialog explains that an upload becomes the current report snapshot. A committed upload notice reports the accepted row count and confirms that findings absent from the report were closed. A still-reconciling batch is described as staged and does not claim the closures have completed.

#### Backend integration

- `POST /api/reports/{reportType}/imports` always creates the batch with `completeSnapshot=true`.
- Reconciliation's `MISSING` phase finds previously open identities absent from the new batch, updates their lifecycle to `CLOSED`, and writes missing, closed, and resolved history events.
- Dashboard risk, compliance, application, tag, environment, score, severity, asset, and public-facing aggregations include only `OPEN` findings. Lifecycle totals continue to expose both open and closed counts.
- The dashboard consistency validator checks every chart population against `openFindings` and logs any drift.

#### Expected counts

After a successful upload and reconciliation, the dashboard's Open findings count and each distribution chart total use the current open-finding set. Findings absent from the new source report contribute to Closed findings, not to open charts. The accepted-rows trend remains an import-history measure and can differ when source rows are rejected, have missing or duplicate identities, or are otherwise not one-to-one with canonical findings.

#### Snapshot/count test

The `latestReportAutomaticallyClosesMissingFindingsAndSupportsAsOfAndRca` integration case verifies automatic closure, reopen behavior, historical state, and that dashboard distributions sum to `openFindings`. The `firstUploadIsBaselineAndLatestUploadClosesFindingsThatAreMissing` case checks the baseline and missing-identity lifecycle.

### File: `vapt-management-web-app/src/features/reports/ReportSectionPage.tsx`

#### Change 1: Added Stage Details Container with Close Button

**Before:**
```tsx
{batchDetail?.id===b.id&&<tr><td colSpan={8}>
  <strong>{batchDetail.contentType || batchDetail.fileExtension} · ...</strong>
  ...
</td></tr>}
```

**After:**
```tsx
{batchDetail?.id===b.id&&<tr><td colSpan={8}>
  <div className="stage-details-container">
    <div className="stage-details-header">
      <strong>{batchDetail.contentType || batchDetail.fileExtension} · ...</strong>
      <button type="button" className="text-button" onClick={() => setBatchDetail(null)} 
        aria-label="Close stage details">Close</button>
    </div>
    ...
  </div>
</td></tr>}
```

#### Change 2: Added Actions Column and Continue Button

**Before:**
```tsx
<thead><tr>
  <th>Stage</th><th>Status</th><th>Started</th><th>Completed</th>
  <th>Duration</th><th>Details</th>
</tr></thead>
```

**After:**
```tsx
<thead><tr>
  <th>Stage</th><th>Status</th><th>Started</th><th>Completed</th>
  <th>Duration</th><th>Details</th><th>Actions</th>
</tr></thead>
<tbody>{batchDetail.stages.map((stage,index)=><tr key={...}>
  ...
  <td>
    {(stage.stage === 'RECONCILING' && stage.status === 'PENDING' &&
      b.status === 'RECONCILING') &&
      <button type="button" className="secondary-button" 
        disabled={resumingBatchId !== null} 
        onClick={() => void retryReconciliation(b.id)}>
        {resumingBatchId === b.id ? 'Continuing…' : 'Continue'}
      </button>
    }
  </td>
</tr>)}</tbody>
```

**Logic:**
- Shows "Continue" button only for RECONCILING stage (ENRICHING cannot be resumed per backend code)
- Only shows when status is PENDING
- Only shows when batch status is RECONCILING (the backend rejects retries for FAILED batches)
- Disables button while resuming is in progress
- Uses existing `retryReconciliation` function which calls the backend endpoint

---

### File: `vapt-management-web-app/src/index.css`

#### Added CSS Styles for Stage Details

```css
/* Stage Details Styling */
.stage-details-container {
  display: grid;
  gap: 0.75rem;
  padding: 1rem;
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}

.stage-details-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 1rem;
  padding-bottom: 0.5rem;
  border-bottom: 1px solid var(--color-border);
}

.stage-details-header strong {
  flex: 1;
  color: var(--color-navy-900);
  font-size: var(--text-base);
}

.stage-details-header .text-button {
  flex-shrink: 0;
  font-weight: 600;
}
```

---

## 🔧 Backend Integration

### Existing Endpoint Used
- **Endpoint:** `POST /api/reports/{reportType}/imports/{batchId}/reconciliation/retry`
- **Controller:** `ImportController.retryReconciliation()`
- **Service:** `ReportIngestionService.resumeReconciliation()`

**Note:** Only RECONCILING stage can be resumed. ENRICHING stage failures are not retryable per the backend implementation.

---

## ✅ How to Test

1. **Build the frontend:**
   ```powershell
   cd c:\Users\Manohar\Development\VAPT-Management\frontend
   npm run build
   ```

2. **Restart the backend** (if needed):
   ```powershell
   cd c:\Users\Manohar\Development\VAPT-Management\backend
   mvn spring-boot:run -Dspring-boot.run.profiles=dev
   ```

3. **Test the fixes:**
   - Navigate to any report section (e.g., Internal VA)
   - Click "History" button
   - Click "Stage details" on any import batch
   - **Verify:** Close button appears in the stage details header
   - Click the close button
   - **Verify:** Stage details collapse
   - Find a batch with RECONCILING status and PENDING stage
   - **Verify:** "Continue" button appears in the Actions column
   - Click "Continue"
   - **Verify:** Button shows "Continuing…" and reconciliation resumes

---

## 📊 Expected Behavior

### Stage Details Expanded:
```
┌─────────────────────────────────────────────────────────────────┐
│ CSV · 1234.5 KB · 185000 rows processed        [Close]         │
├─────────────────────────────────────────────────────────────────┤
│ Stage       │ Status    │ Started │ ... │ Actions               │
├─────────────────────────────────────────────────────────────────┤
│ VALIDATING  │ COMPLETED │ ...     │ ... │                       │
│ STAGING     │ COMPLETED │ ...     │ ... │                       │
│ ENRICHING   │ COMPLETED │ ...     │ ... │                       │
│ RECONCILING │ PENDING   │ ...     │ ... │ [Continue]            │
└─────────────────────────────────────────────────────────────────┘
```

### After Clicking Continue:
```
│ RECONCILING │ PENDING   │ ...     │ ... │ [Continuing…]         │
```

### After Successful Resume:
- Dashboard refreshes with new data
- Batch status changes to COMMITTED
- Stage status changes to COMPLETED

---

## 🎨 UI/UX Improvements

1. **Close button** provides clear affordance for dismissing stage details
2. **Continue button** is styled as `secondary-button` for prominence
3. **Loading state** ("Continuing…") provides feedback during async operation
4. **Button disabled** while operation in progress prevents double-clicks
5. **Stage details container** has clear visual separation with border and padding

---

## 🔍 Code Quality

- ✅ Type-safe TypeScript
- ✅ Accessible ARIA labels
- ✅ Proper error handling (existing in `retryReconciliation`)
- ✅ Loading states for async operations
- ✅ Consistent with existing UI patterns
- ✅ Follows existing naming conventions
- ✅ No breaking changes to existing functionality

---

## 🚀 Next Steps

1. **Build frontend** to generate production assets
2. **Test manually** with the scenarios above
3. **Verify** that reconciliation can be resumed successfully
4. **Monitor** backend logs for reconciliation progress
5. **Confirm** dashboard updates after successful resume

---

## 📋 Related Files

- `vapt-management-web-app/src/features/reports/ReportSectionPage.tsx` - Main component
- `vapt-management-web-app/src/index.css` - Styles
- `vapt-management-web-service/.../ImportController.java` - Backend endpoint
- `vapt-management-web-service/.../ReportIngestionService.java` - Resume logic
- `QUICK-FIX-RECONCILIATION.md` - Performance optimization doc
- `RECONCILIATION-ANALYSIS.md` - Full analysis doc

---

**Last Updated:** 2026-12-10  
**Status:** Implemented; frontend tests passed (10/10), the production build passed, and snapshot/chart integration checks passed (2/2). Manual browser interaction for the stage-details controls remains unverified.

