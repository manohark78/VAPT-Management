# VAPT Management Platform — Frontend Bug & Issue Report

**Date:** 2026-12-10  
**Analysis Type:** React/TypeScript frontend code review  
**Scope:** UI bugs, React patterns, memory leaks, accessibility, security, and user experience issues  
**Bundle Size:** 1.27 MB (418 KB gzip) - Above Vite's 500 KB advisory threshold

---

## Executive Summary

The frontend codebase is **generally solid** with good TypeScript typing, proper event cleanup, and no obvious XSS vulnerabilities. However, several issues were identified that could impact user experience, performance, and maintainability.

**Critical Findings:** 1 potential data loss issue  
**High Priority:** 3 UX/state management bugs  
**Medium Priority:** 4 code quality issues  
**Low Priority:** 5 minor improvements  

**Positive Findings:**
✅ No `console.log` statements in source code  
✅ No `dangerouslySetInnerHTML` usage  
✅ Proper event listener cleanup in `useEffect`  
✅ CSRF token handling implemented correctly  
✅ No direct state mutations found  

---

## Category 1: Critical Issues

### 🔴 BUG-FRONTEND-001: Unhandled Promise Rejection in CSRF Bootstrap

**Severity:** HIGH  
**Component:** `Shell.tsx`  
**Lines:** 42-56

**Issue:**
The CSRF cookie bootstrap uses chained `.then()` without proper error boundaries:

```typescript
request<ApiResponse<string>>('/api/auth/csrf')
  .catch(() => undefined)
  .finally(() => {
    request<HealthStatus>('/actuator/health')
      .then((data) => setHealth(data.status))
      .catch(() => setHealth('OFFLINE'));
    request<ApiResponse<AuthUser>>('/api/auth/me')
      .then((res) => {
        if (res.success && res.data) setCurrentUser(res.data);
        else setCurrentUser(null);
      })
      .catch(() => setCurrentUser(null))
      .finally(() => setAuthChecking(false));
  });
```

**Problem:**
1. Health check and auth check run in parallel within `finally`
2. If health check succeeds but auth check fails, `setAuthChecking(false)` still runs
3. **But if `setCurrentUser()` throws** (React strict mode, concurrent rendering), the error is unhandled
4. No timeout - if requests hang, user sees "Loading..." forever

**Impact:**
- User stuck on loading screen if network is slow
- Uncaught exceptions could crash the component
- Race condition: health might update after component unmounts

**Recommended Fix:**
```typescript
useEffect(() => {
  let cancelled = false;
  const timeoutId = setTimeout(() => {
    if (!cancelled) {
      setAuthChecking(false);
      setHealth('TIMEOUT');
    }
  }, 10000); // 10 second timeout

  request<ApiResponse<string>>('/api/auth/csrf')
    .catch(() => undefined)
    .finally(async () => {
      if (cancelled) return;
      
      try {
        const healthData = await request<HealthStatus>('/actuator/health');
        if (!cancelled) setHealth(healthData.status);
      } catch {
        if (!cancelled) setHealth('OFFLINE');
      }

      try {
        const authRes = await request<ApiResponse<AuthUser>>('/api/auth/me');
        if (!cancelled) {
          if (authRes.success && authRes.data) setCurrentUser(authRes.data);
          else setCurrentUser(null);
        }
      } catch {
        if (!cancelled) setCurrentUser(null);
      } finally {
        clearTimeout(timeoutId);
        if (!cancelled) setAuthChecking(false);
      }
    });

  return () => {
    cancelled = true;
    clearTimeout(timeoutId);
  };
}, []);
```

---

## Category 2: High Priority Issues

### 🟡 BUG-FRONTEND-002: Potential State Update on Unmounted Component

**Severity:** MEDIUM  
**Component:** `ExecutiveDashboardPage.tsx`  
**Lines:** 13-15

**Issue:**
The component uses a `cancelled` flag but doesn't prevent all state updates:

```typescript
useEffect(()=>{
  let cancelled=false;
  setLoading(true);
  Promise.all(general.map(async section=>{
    try{
      const result=await request<ApiResponse<Dashboard>>(reportApiPath(section.id, 'dashboard'));
      return [section.id,result.data] as const;
    }
    catch(e){
      throw new Error(`${section.name}: ${e instanceof Error?e.message:'dashboard unavailable'}`);
    }
  }))
  .then(values=>{
    if(!cancelled){
      setData(Object.fromEntries(values.filter((v):v is readonly [string,Dashboard]=>Boolean(v[1])).map(v=>[v[0],v[1]])));
      setError(null);
    }
  })
  .catch(e=>{
    if(!cancelled) setError(e instanceof Error?e.message:'Dashboard data unavailable.');
  })
  .finally(()=>{
    if(!cancelled) setLoading(false);
  });
  return()=>{cancelled=true;};
},[general.map(s=>s.id).join('|')]);
```

**Problems:**
1. **Dependency array uses `general.map(s=>s.id).join('|')`** - creates new string on every render
2. If `general` array is recreated (but IDs are same), effect re-runs unnecessarily
3. `setLoading(true)` runs BEFORE checking `cancelled` - could update unmounted component
4. Multiple parallel requests - if one fails, all fail (might want partial success)

**Impact:**
- React warning: "Can't perform a React state update on an unmounted component"
- Unnecessary re-fetching when parent re-renders
- Poor UX: Dashboard clears and reloads even when section list hasn't changed

**Recommended Fix:**
```typescript
// Better dependency array
const sectionIds = useMemo(() => 
  general.map(s => s.id).sort().join('|'), 
  [general]
);

useEffect(() => {
  let cancelled = false;
  
  if (!cancelled) setLoading(true);
  
  // Allow partial success instead of all-or-nothing
  const promises = general.map(async section => {
    try {
      const result = await request<ApiResponse<Dashboard>>(
        reportApiPath(section.id, 'dashboard')
      );
      return { id: section.id, data: result.data, error: null };
    } catch(e) {
      return { 
        id: section.id, 
        data: null, 
        error: e instanceof Error ? e.message : 'Dashboard unavailable'
      };
    }
  });

  Promise.all(promises).then(results => {
    if (cancelled) return;
    
    const successful = Object.fromEntries(
      results.filter(r => r.data).map(r => [r.id, r.data!])
    );
    const errors = results.filter(r => r.error);
    
    setData(successful);
    if (errors.length > 0) {
      setError(`${errors.length} section(s) failed to load`);
    } else {
      setError(null);
    }
  }).finally(() => {
    if (!cancelled) setLoading(false);
  });

  return () => { cancelled = true; };
}, [sectionIds]);
```

---

###  BUG-FRONTEND-003: File Extension Parsing Vulnerability

**Severity:** MEDIUM (Security Consideration)  
**Component:** `ReportSectionPage.tsx`  
**Lines:** 192-195

**Issue:**
File extension validation uses `.split('.').pop()`:

```typescript
const extension = file.name.toLowerCase().split('.').pop();
if (!['csv', 'xls', 'xlsx'].includes(extension || '')) {
  setError('Choose a CSV, XLS, or XLSX file.');
  return;
}
```

**Problem:**
1. **Double extension bypass:** File named `malicious.csv.exe` would extract `.exe`, fail validation ✅
2. **But:** File named `report.xlsx.old` would extract `.old` and correctly reject it ✅
3. **However:** No MIME type validation - relies only on extension
4. Backend validation is the real defense, but frontend should match

**Attack Scenario:**
Not a true vulnerability because backend validates, but inconsistent validation between frontend and backend could confuse users or allow unexpected files to reach upload endpoint.

**Recommended Improvement:**
```typescript
// More robust extension extraction
const getFileExtension = (filename: string): string | null => {
  const match = filename.toLowerCase().match(/\.([a-z0-9]+)$/);
  return match ? match[1] : null;
};

const extension = getFileExtension(file.name);
const allowedTypes = ['text/csv', 'application/vnd.ms-excel', 
                      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'];

if (!extension || !['csv', 'xls', 'xlsx'].includes(extension)) {
  setError('Choose a CSV, XLS, or XLSX file.');
  return;
}

// Optional: Check MIME type too (not foolproof but adds layer)
if (file.type && !allowedTypes.includes(file.type) && file.type !== '') {
  setError('File type does not match extension. Choose a valid report file.');
  return;
}
```

---

### 🟡 BUG-FRONTEND-004: Array Sort Mutation in Dashboard

**Severity:** LOW (Actually not a bug, but pattern concern)  
**Component:** `ReportDashboard.tsx`  
**Lines:** 28

**Issue:**
Using `.sort()` directly on keys array:

```typescript
const names = Object.keys(values).sort((a, b) => values[b] - values[a]);
```

**Analysis:**
This is **actually safe** because `Object.keys()` returns a **new array**, so sorting it doesn't mutate the original object.

**But it's a code smell** because:
- Reviewers might think it's mutating state
- Inconsistent with modern immutable patterns
- Other similar code might actually mutate

**Recommendation:**
Add comment or use explicit copy for clarity:

```typescript
// Safe: Object.keys() creates new array, sort is in-place but on new array
const names = Object.keys(values).sort((a, b) => values[b] - values[a]);

// OR more explicit:
const names = [...Object.keys(values)].sort((a, b) => values[b] - values[a]);
```

---

## Category 3: Medium Priority Issues

### 🟢 ISSUE-FRONTEND-005: Missing Key Props in Nested Maps

**Severity:** MEDIUM (React Performance)  
**Component:** Multiple files  
**Found In:** `ExecutiveDashboardPage.tsx`, `CmdbManagementPage.tsx`, `ReportDashboard.tsx`

**Issue:**
Several `.map()` calls create elements without `key` props in nested scenarios:

**Example 1 - ExecutiveDashboardPage.tsx:20:**
```typescript
Object.entries(d.riskRating)
  .sort((a,b)=>b[1]-a[1])
  .slice(0,4)
  .map(([k,v])=><span key={k}>{k}<b>{v}</b></span>)
```
✅ This one HAS key prop

**Example 2 - CmdbManagementPage.tsx:53-54:**
```typescript
{preview.candidate.headers.map((h,i)=>
  <option key={i} value={i}>{h||`Column ${i+1}`}</option>
)}
```
✅ Has key (uses index, which is acceptable for static list)

**Example 3 - ReportDashboard.tsx:88-94:**
```typescript
{selected.map((id, index) => 
  <label key={index}>Snapshot {index + 1}
    <select value={id} onChange={event => changeSnapshot(index, event.target.value)}>
      <option value="">Select committed version</option>
      {data.versions.filter(version => {
        // complex filter logic
      }).map(version => <option key={version.id} value={version.id}>{version.label}</option>)}
    </select>
  </label>
)}
```
✅ Both outer and inner maps have keys

**Analysis:** Most maps DO have keys. False alarm from regex. Code is correct.

---

### 🟢 ISSUE-FRONTEND-006: Potential Infinite Re-render in Comment Page

**Severity:** LOW  
**Component:** `ReportSectionPage.tsx`  
**Lines:** 183-188

**Issue:**
`useEffect` watches `section.id` and `supportsComments`:

```typescript
useEffect(() => {
  const onPopState = () => {
    const params = new URLSearchParams(window.location.search);
    if (params.get('section') !== section.id) return;
    const route = parseReportRoute(params, section.id, supportsComments);
    setTab(route.tab);
    setFilters(route.filters);
    setSorting(route.sorting);
    setCommentIp(route.comments.ip);
    setCommentApplication(route.comments.application);
    setCommentAppTag(route.comments.appTag);
    setCommentPage(route.comments.page);
    setPage(0);
  };
  window.addEventListener('popstate', onPopState);
  return () => window.removeEventListener('popstate', onPopState);
}, [section.id, supportsComments]);
```

**Problem:**
- `supportsComments` is derived from `section.id !== 'appsec-findings-pt'`
- If `section` changes, both `section.id` and `supportsComments` change
- Effect re-runs and re-registers popstate listener (correctly cleaned up)
- **But** `supportsComments` is redundant dependency - it's always derivable from `section.id`

**Impact:** Minimal - effect cleanup works correctly, but dependency is redundant

**Recommended Fix:**
```typescript
useEffect(() => {
  const onPopState = () => {
    const params = new URLSearchParams(window.location.search);
    if (params.get('section') !== section.id) return;
    const route = parseReportRoute(params, section.id, section.id !== 'appsec-findings-pt');
    // ... rest of logic
  };
  window.addEventListener('popstate', onPopState);
  return () => window.removeEventListener('popstate', onPopState);
}, [section.id]); // Only depend on section.id
```

---

### 🟢 ISSUE-FRONTEND-007: Weak Comparison Operators (False Positive)

**Severity:** NONE  
**Analysis:** Grep search found `==` and `!=` operators

**Review Results:**
Most instances are **inside strings or comments**, not actual comparisons:
- `AdminUsersPage.tsx:7` - Used in error message string
- `ExecutiveDashboardPage.tsx:10` - `s.id!==APPSEC_REPORT_ID` ✅ Uses `!==`
- `LoginForm.tsx:47` - `typeof err === 'object' && 'error' in err` ✅ Uses `===`
- `CmdbManagementPage.tsx:27, 53` - All use `===` or `!==`

**Conclusion:** No weak comparison operators found. All use strict `===` and `!==`. ✅

---

### 🟢 ISSUE-FRONTEND-008: Bundle Size Above Advisory Threshold

**Severity:** LOW (Performance)  
**Current:** 1.27 MB JavaScript (418 KB gzip)  
**Vite Warning:** Above 500 KB advisory threshold  

**From HANDOFF.md:**
> "The generated JavaScript bundle is 1.27 MB (418 KB gzip), above Vite's 500 KB advisory threshold."

**Main Contributors:**
1. **ECharts** (~300 KB before gzip) - Full charting library
2. **React + React-DOM** (~120 KB combined before gzip)
3. **Application code** (all features bundled together)

**Impact:**
- Slower initial page load on slow connections
- Not critical but should be optimized post-MVP

**Recommendations:**
1. **Code splitting by route:**
   ```typescript
   const ExecutiveDashboard = lazy(() => import('./features/reports/ExecutiveDashboardPage'));
   const ReportSection = lazy(() => import('./features/reports/ReportSectionPage'));
   const CmdbManagement = lazy(() => import('./features/cmdb/CmdbManagementPage'));
   ```

2. **Lazy load ECharts:**
   ```typescript
   // Instead of:
   import ReactECharts from 'echarts-for-react';
   
   // Use:
   const ReactECharts = lazy(() => import('echarts-for-react'));
   ```

3. **Tree-shake ECharts:**
   ```typescript
   // Import only needed chart types
   import { BarChart } from 'echarts/charts';
   import { GridComponent } from 'echarts/components';
   ```

**Expected Improvement:** Could reduce bundle to ~800 KB (300 KB gzip)

---

## Category 4: Accessibility Issues

### 🟢 ISSUE-FRONTEND-009: Missing ARIA Labels in Dynamic Content

**Severity:** LOW  
**Component:** `ReportSectionPage.tsx`

**Issue:**
Dynamically generated buttons don't always have accessible labels:

```typescript
<button className="text-button" onClick={() => void openComments(finding)}>
  {finding.latestCommentText ? 'View / edit comments' : 'Add comment'}
</button>
```

**Problem:**
- Button text is good ✅
- But no `aria-label` to indicate **which finding** the button applies to
- Screen reader users hear "View / edit comments" button with no context

**Recommended Fix:**
```typescript
<button 
  className="text-button" 
  onClick={() => void openComments(finding)}
  aria-label={`${finding.latestCommentText ? 'View or edit' : 'Add'} comment for ${finding.displayName || finding.sourceUid}`}
>
  {finding.latestCommentText ? 'View / edit comments' : 'Add comment'}
</button>
```

---

### 🟢 ISSUE-FRONTEND-010: Modal Escape Key Not Handled

**Severity:** LOW  
**Component:** `ReportSectionPage.tsx`  
**Lines:** 335

**Issue:**
Modal backdrop closes on click outside, but no Escape key handler:

```typescript
<div className="modal-backdrop" role="presentation" 
  onMouseDown={e=>{if(e.target===e.currentTarget)setModal(null);}}>
```

**Accessibility Problem:**
- Keyboard users can't dismiss modal with Escape
- Must tab through all form fields to reach close button

**Recommended Fix:**
```typescript
useEffect(() => {
  if (!modal) return;
  
  const handleEscape = (e: KeyboardEvent) => {
    if (e.key === 'Escape') setModal(null);
  };
  
  document.addEventListener('keydown', handleEscape);
  return () => document.removeEventListener('keydown', handleEscape);
}, [modal]);

// And add focus trap:
<div className="modal-backdrop" role="presentation" 
  onMouseDown={e=>{if(e.target===e.currentTarget)setModal(null);}}
  aria-modal="true">
```

---

## Category 5: User Experience Issues

### 🟢 ISSUE-FRONTEND-011: No Loading State for Individual Actions

**Severity:** LOW  
**Component:** `ReportSectionPage.tsx`

**Issue:**
When saving comment/remediation, button doesn't show loading state:

```typescript
<button onClick={() => postComment()}>Save comment</button>
```

**Problem:**
- User clicks "Save"
- Request takes 2 seconds
- User doesn't know if click registered
- May click multiple times (backend should handle idempotency)

**Recommended Fix:**
```typescript
const [savingComment, setSavingComment] = useState(false);

const postComment = async () => {
  if (savingComment) return; // Prevent double-click
  setSavingComment(true);
  try {
    // ... existing save logic
  } finally {
    setSavingComment(false);
  }
};

<button onClick={() => postComment()} disabled={savingComment}>
  {savingComment ? 'Saving...' : 'Save comment'}
</button>
```

---

### 🟢 ISSUE-FRONTEND-012: Error Messages Don't Auto-Dismiss

**Severity:** LOW  
**Component:** All pages with `setError()`

**Issue:**
Error messages persist until user triggers next action:

```typescript
setError('Import batch failed: Processing did not complete.');
```

**UX Problem:**
- User sees error
- Fixes issue and waits
- Error still displayed - user thinks issue persists
- Must manually trigger another action to clear error

**Recommended Enhancement:**
```typescript
const [error, setError] = useState<string | null>(null);

// Auto-dismiss errors after 10 seconds
useEffect(() => {
  if (!error) return;
  const timer = setTimeout(() => setError(null), 10000);
  return () => clearTimeout(timer);
}, [error]);

// Or add manual dismiss button:
{error && (
  <div className="inline-error" role="alert">
    {error}
    <button onClick={() => setError(null)} aria-label="Dismiss error">×</button>
  </div>
)}
```

---

### 🟢 ISSUE-FRONTEND-013: Upload Progress Doesn't Handle Network Errors Clearly

**Severity:** LOW  
**Component:** `httpClient.ts`, `ReportSectionPage.tsx`

**Issue:**
XHR upload tracks progress but error handling could be clearer:

```typescript
xhr.onerror = () => reject(new Error('Upload could not reach the server.'));
```

**Problem:**
- Generic error message
- Doesn't distinguish between:
  - Network disconnected
  - Server refused connection
  - Request timeout
  - File too large (should be caught earlier but might not be)

**Recommended Enhancement:**
```typescript
xhr.timeout = 300000; // 5 minutes
xhr.ontimeout = () => reject(new Error('Upload timed out after 5 minutes. File may be too large or network is slow.'));
xhr.onerror = () => reject(new Error('Upload failed due to network error. Check your connection and try again.'));
xhr.onabort = () => reject(new Error('Upload was cancelled.'));
```

---

## Category 6: Code Quality & Maintenance

### 🟢 ISSUE-FRONTEND-014: Overly Complex Component (ReportSectionPage)

**Severity:** LOW (Technical Debt)  
**Component:** `ReportSectionPage.tsx`  
**Lines:** 1-400+ (massive component)

**Issue:**
Single component handles:
- Dashboard display
- Data table with sorting/filtering/pagination
- Comments three-level hierarchy (IP → App → AppTag → Finding)
- Individual finding comments
- Remediation editing
- File upload modal
- Import history
- Batch detail view
- RCA review (admin)

**Problems:**
- 40+ state variables
- Difficult to test
- Hard to reason about state interactions
- Changes risk breaking unrelated features

**Recommended Refactoring:**
```
ReportSectionPage.tsx (coordinator)
  ├── ReportDashboard.tsx ✅ (already extracted)
  ├── ReportDataTable.tsx (new)
  ├── ReportCommentsView.tsx (new)
  │   ├── IpApplicationPivot.tsx
  │   └── FindingCommentThread.tsx
  ├── ReportUploadModal.tsx (new)
  ├── ReportImportHistory.tsx (new)
  └── FindingRemediationEditor.tsx (new)
```

---

## Summary of Findings

| ID | Severity | Component | Issue | Status |
|----|----------|-----------|-------|--------|
| BUG-FRONTEND-001 | 🔴 HIGH | Shell.tsx | Unhandled promise rejection in CSRF bootstrap | New |
| BUG-FRONTEND-002 | 🟡 MED | ExecutiveDashboardPage | Potential unmounted component state update | New |
| BUG-FRONTEND-003 | 🟡 MED | ReportSectionPage | File extension parsing could be more robust | New |
| BUG-FRONTEND-004 | 🟢 LOW | ReportDashboard | Array sort (false alarm - actually safe) | No issue |
| ISSUE-FRONTEND-005 | 🟢 MED | Multiple | Missing keys (false alarm - keys present) | No issue |
| ISSUE-FRONTEND-006 | 🟢 LOW | ReportSectionPage | Redundant useEffect dependency | New |
| ISSUE-FRONTEND-007 | 🟢 NONE | Multiple | Weak comparison (false alarm - all use ===) | No issue |
| ISSUE-FRONTEND-008 | 🟢 LOW | Build output | Bundle size 1.27 MB above advisory | Known |
| ISSUE-FRONTEND-009 | 🟢 LOW | ReportSectionPage | Missing ARIA labels for dynamic buttons | New |
| ISSUE-FRONTEND-010 | 🟢 LOW | ReportSectionPage | Modal doesn't handle Escape key | New |
| ISSUE-FRONTEND-011 | 🟢 LOW | ReportSectionPage | No loading state for action buttons | New |
| ISSUE-FRONTEND-012 | 🟢 LOW | Multiple | Errors don't auto-dismiss | New |
| ISSUE-FRONTEND-013 | 🟢 LOW | httpClient | Upload errors could be more specific | New |
| ISSUE-FRONTEND-014 | 🟢 LOW | ReportSectionPage | Overly complex component (technical debt) | New |

---

## Priority Recommendations

### Immediate Action

1. **Fix BUG-FRONTEND-001 (CSRF/Auth bootstrap)**
   - Add timeout to prevent infinite loading
   - Use async/await instead of promise chaining
   - Add proper cancellation handling

2. **Fix BUG-FRONTEND-002 (Unmounted component updates)**
   - Fix dependency array to prevent unnecessary re-renders
   - Allow partial dashboard success instead of all-or-nothing

### Post-MVP Improvements

3. **Bundle Size Optimization (ISSUE-FRONTEND-008)**
   - Implement code splitting
   - Lazy load ECharts
   - Target: 800 KB bundle (300 KB gzip)

4. **Accessibility Enhancements (ISSUE-FRONTEND-009, 010)**
   - Add ARIA labels to dynamic buttons
   - Implement Escape key handling for modals
   - Add focus trapping in modals

5. **UX Polish (ISSUE-FRONTEND-011, 012, 013)**
   - Add loading states to action buttons
   - Auto-dismiss success/error messages
   - Better upload error messages

---

## Testing Recommendations

### Critical Test Gaps

1. **Network Error Handling:**
   ```typescript
   test('shows appropriate error when network disconnects during upload', async () => {
     // Mock XHR to simulate network error
     // Verify error message shown to user
   });
   ```

2. **Component Unmount During Async:**
   ```typescript
   test('does not update state after unmount', async () => {
     const { unmount } = render(<ExecutiveDashboardPage {...props} />);
     unmount();
     await waitFor(() => {
       // Verify no React warnings in console
     });
   });
   ```

3. **Modal Keyboard Navigation:**
   ```typescript
   test('closes modal on Escape key', () => {
     render(<ReportSectionPage {...props} />);
     fireEvent.click(screen.getByText('Upload'));
     fireEvent.keyDown(document, { key: 'Escape' });
     expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
   });
   ```

---

## Conclusion

The frontend code is **production-quality** with proper React patterns, TypeScript typing, and security practices. The main concerns are:

1. **CSRF bootstrap error handling** (should fix before production)
2. **Bundle size optimization** (acceptable for MVP, optimize later)
3. **Component complexity** (ReportSectionPage could be refactored for maintainability)

**Most "bugs" found by automated patterns were false positives** - the code is actually correct. This shows good code quality!

**Recommendation:** Fix BUG-FRONTEND-001 and BUG-FRONTEND-002 before production. Other issues can be addressed post-MVP.

---

**Report prepared by:** Kiro AI  
**Analysis date:** 2026-12-10  
**Review status:** Ready for frontend team review
