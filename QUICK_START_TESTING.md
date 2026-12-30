# Quick Start Testing Guide

## 🚀 Fast Track: 5-Minute Test

If you only have 5 minutes, test these critical features:

### 1. Compliance Filter (Fix 1) - 2 minutes
```
1. Open any report dashboard
2. Click "Out of SLA" in the compliance donut chart
3. ✅ Dashboard should filter to show only Out of SLA findings
4. ✅ Center text should change from "Total" to "Filtered"
5. Click the same segment again
6. ✅ Filter clears, all findings return
```

### 2. User Scope (Fix 5) - 2 minutes
```
1. Login as a normal user (not admin)
2. ✅ CMDB, User Management sections should be HIDDEN
3. ✅ Upload/History buttons should be HIDDEN
4. ✅ Only see findings for assigned IPs/Apps
5. Try accessing /api/admin/cmdb/datasets
6. ✅ Should get 403 Forbidden
```

### 3. Report Refresh (Fix 3) - 1 minute
```
1. Upload a new complete report
2. ✅ After reconciliation, Data tab auto-refreshes
3. ✅ Comments tab also auto-refreshes
4. ✅ No manual page reload needed
```

---

## 📋 Complete Test Checklist

### Before Starting
- [ ] Frontend built successfully: `npm run build`
- [ ] Backend tests passed: `mvn test`
- [ ] Application is running
- [ ] You have admin and normal user credentials

---

## Fix 1: Compliance Chart Click Filter ✅

**What to test:** Clicking compliance status segments filters the dashboard

**Steps:**
1. Navigate to any report section (e.g., Internal VA)
2. Click the Dashboard tab
3. Find the "Source compliance status" donut chart
4. Click on "Out of SLA" segment

**Expected Results:**
- ✅ All dashboard charts update to show only Out of SLA findings
- ✅ Risk Rating chart shows only Out of SLA items
- ✅ Application chart shows only apps with Out of SLA findings
- ✅ Center text in donut changes from "Total" to "Filtered"
- ✅ The filtered count is displayed

5. Click the "Out of SLA" segment again

**Expected Results:**
- ✅ Filter clears
- ✅ All findings return to view
- ✅ Center text returns to "Total"

**Browser Console Check:**
- ✅ Open DevTools → Network tab
- ✅ Look for `/dashboard/full?compliance=Out+of+SLA` API call
- ✅ Verify no JavaScript errors

---

## Fix 2: CSS Corrections ✅

### Test 2a: Dashboard Card Heights

**Steps:**
1. Open any report dashboard
2. View all dashboard cards

**Expected Results:**
- ✅ All cards have consistent max height (420px)
- ✅ Cards with many items scroll vertically
- ✅ No horizontal scrolling on cards
- ✅ Reconciliation section can be taller (exception)

### Test 2b: Chart Label Truncation

**Steps:**
1. Find a dashboard with 50+ applications
2. Look at the "Application" chart

**Expected Results:**
- ✅ Long application names truncate with "..."
- ✅ No text overlaps other labels
- ✅ All labels are readable

### Test 2c: Carried-Forward Comments

**Steps:**
1. Upload Report A with findings
2. Upload Report B (complete) where some findings remain
3. Add a comment to a finding in Report A
4. After Report B processes, go to Comments tab

**Expected Results:**
- ✅ Carried-forward comments have amber/orange background (#fff7e8)
- ✅ Orange left border is visible (#d97706)
- ✅ Badge says "Carried from previous report"
- ✅ Badge has brown text color (#8a4b08)

**Visual Check:**
```
┌─────────────────────────────────────┐
│ [Carried from previous report]      │ ← Badge in brown
│                                      │
│ This finding still exists...         │ ← Amber background
│                                      │
│ User Name · Dec 16, 2024             │
└─────────────────────────────────────┘
  ↑
  Orange border (3px solid)
```

---

## Fix 3: Current Report Data Tab Refresh ✅

**What to test:** Data and Comments tabs auto-refresh after report upload

**Setup:**
1. Have Report A currently active
2. Note the finding count in Data tab
3. Note comment count in Comments tab

**Steps:**
1. Click "Upload" button
2. Upload Report B (complete snapshot, checkbox CHECKED)
3. Wait for upload to complete
4. Wait for reconciliation to finish

**Expected Results:**
- ✅ Dashboard auto-refreshes with new metrics
- ✅ Data tab auto-refreshes without manual reload
- ✅ Comments tab auto-refreshes without manual reload
- ✅ Finding counts reflect Report B data
- ✅ Closed findings from Report A no longer appear
- ✅ New findings from Report B are visible

**Console Check:**
```
✅ Look for: "Report reconciliation completed, refreshing tabs..."
✅ No errors about stale data
```

---

## Fix 4: Correlation ID Verification ✅

**What to test:** Every API response includes correlation IDs

**Steps:**
1. Open browser DevTools → Network tab
2. Click around the app (dashboard, data tab, etc.)
3. Click any API call in Network tab
4. Check Response Headers

**Expected Results:**
- ✅ Every response has `X-Correlation-ID` header
- ✅ ID format: UUID (e.g., `7f8a9b2c-3d4e-5f6a-7b8c-9d0e1f2a3b4c`)
- ✅ Each request has a unique ID

**Error Test:**
1. Upload an invalid file (e.g., .txt file)
2. Check error response body

**Expected Results:**
```json
{
  "success": false,
  "error": {
    "message": "Validation error...",
    "correlationId": "7f8a9b2c-3d4e-5f6a-7b8c-9d0e1f2a3b4c"
  }
}
```
- ✅ Error response includes correlationId field

**Log Verification:**
1. Check `logs/vapt-application.log`
2. Search for a correlation ID from a request

**Expected Results:**
- ✅ All log entries for that request share the same correlation ID
- ✅ Format: `[correlationId=7f8a9b2c-...]`

---

## Fix 5: User Scope Authorization ✅

### Test 5a: Admin User (Full Access)

**Login as:** admin@transunion.com

**Expected Results:**
- ✅ Sidebar shows "Administration" section
- ✅ CMDB Management link visible
- ✅ User & Scope Management link visible
- ✅ Executive Dashboard accessible
- ✅ Upload button visible on report pages
- ✅ Import History button visible
- ✅ Can see ALL findings (no filtering)

**API Test:**
```
GET /api/admin/cmdb/datasets
✅ Should return 200 OK with dataset list
```

### Test 5b: Normal User (Scoped Access)

**Setup:**
1. Create test user: alice@transunion.com
2. Assign scope: IP = 10.1.0.1, Application = "Portal"

**Login as:** alice@transunion.com

**Expected Results - UI:**
- ❌ "Administration" section NOT visible
- ❌ CMDB Management link NOT visible
- ❌ User Management link NOT visible
- ❌ Upload button NOT visible
- ❌ Import History button NOT visible
- ✅ Report sections visible (gcp-va, internal-va, etc.)
- ✅ Can navigate to Data tab
- ✅ Can navigate to Comments tab

**Expected Results - Data:**
1. Go to Data tab
2. ✅ ONLY see findings where:
   - IP Address = 10.1.0.1 OR
   - Application Name = "Portal"
3. ❌ Should NOT see findings for other IPs/Apps

**API Test:**
```
GET /api/admin/cmdb/datasets
❌ Should return 403 Forbidden

GET /api/reports/internal_va/data
✅ Should return 200 OK but only scoped findings
```

### Test 5c: Cross-User Isolation

**Setup:**
1. Create user: bob@transunion.com
2. Assign scope: IP = 10.2.0.2, Application = "API Gateway"

**Test Scenario:**
1. Login as alice@transunion.com
2. View findings on Data tab
3. Note which findings are visible
4. Logout
5. Login as bob@transunion.com
6. View findings on Data tab

**Expected Results:**
- ✅ Alice sees ONLY: IP 10.1.0.1 OR App "Portal"
- ✅ Bob sees ONLY: IP 10.2.0.2 OR App "API Gateway"
- ✅ Alice CANNOT see Bob's findings
- ✅ Bob CANNOT see Alice's findings
- ✅ Both have different finding counts

**Comment Test:**
1. Alice adds comment on a finding (10.1.0.1)
2. Logout, login as Bob
3. Try to access that finding

**Expected Results:**
- ✅ Bob cannot see Alice's finding at all
- ✅ Bob cannot see Alice's comment
- ✅ API returns empty list for Bob

---

## 🔥 Smoke Test (All Fixes in 10 Minutes)

Run this quick test sequence to verify everything works:

```
Time  Test
----  -------------------------------------------------------
0:00  Login as admin
0:30  Open Internal VA dashboard
1:00  Click "Out of SLA" compliance segment → Filter active ✅
1:30  Click again → Filter cleared ✅
2:00  Check all cards are scrollable, no overlaps ✅
2:30  Upload a test report (complete snapshot)
5:00  Wait for reconciliation...
5:30  Data tab auto-refreshes ✅
6:00  Comments tab auto-refreshes ✅
6:30  Open DevTools → Check X-Correlation-ID header ✅
7:00  Logout, login as normal user (alice)
7:30  CMDB section hidden ✅
8:00  Upload button hidden ✅
8:30  Data tab shows only alice's findings ✅
9:00  Try GET /api/admin/cmdb/datasets → 403 ✅
9:30  All tests passed! ✅
```

---

## 🐛 Common Issues & Solutions

### Issue: Compliance filter doesn't work
**Solution:**
- Check browser console for JS errors
- Verify backend accepts `?compliance=` parameter
- Check Network tab for API call

### Issue: Dashboard cards have wrong height
**Solution:**
- Hard refresh browser (Ctrl+Shift+R)
- Clear browser cache
- Verify CSS file deployed correctly

### Issue: Tabs don't auto-refresh after upload
**Solution:**
- Check completionRevision is incrementing
- Verify import progress polling is active
- Check browser console for errors

### Issue: No correlation ID in response
**Solution:**
- Verify CorrelationIdFilter is running
- Check application logs for filter errors
- Restart application

### Issue: Normal user sees all findings
**Solution:**
- Verify user has scope assigned in database
- Check SQL scope query is running
- Verify FindingReadRepository query includes scope filter

---

## 📊 Test Results Template

Copy this and fill it out:

```
# Test Results - [Your Name] - [Date]

## Environment
- Application URL: _______________
- Build Version: _______________
- Browser: _______________

## Fix 1: Compliance Filter
- [ ] Chart is clickable
- [ ] Dashboard filters correctly
- [ ] Toggle clears filter
- [ ] Center text updates
- Notes: _______________

## Fix 2: CSS
- [ ] Cards have consistent height
- [ ] No text overlaps
- [ ] Carried-forward comments styled
- Notes: _______________

## Fix 3: Report Refresh
- [ ] Data tab auto-refreshes
- [ ] Comments tab auto-refreshes
- [ ] No manual reload needed
- Notes: _______________

## Fix 4: Correlation IDs
- [ ] X-Correlation-ID in response headers
- [ ] Error responses include ID
- [ ] IDs match in logs
- Notes: _______________

## Fix 5: User Scope
- [ ] Admin sees all sections
- [ ] Normal user sees limited sections
- [ ] Upload button hidden for users
- [ ] User sees only scoped findings
- [ ] API returns 403 for admin endpoints
- Notes: _______________

## Overall Status
- [ ] All tests passed
- [ ] Ready for production

Issues found: _______________
```

---

## ⚡ Fast Verification Commands

```bash
# Check if frontend built correctly
ls vapt-management-web-app/dist/

# Check backend logs for errors
tail -n 100 logs/vapt-application.log | grep -i error

# Check correlation IDs in logs
grep "correlationId" logs/vapt-application.log | tail -n 10

# Test admin endpoint (should work)
curl -H "Cookie: SESSION=..." http://localhost:8080/api/admin/cmdb/datasets

# Test as normal user (should fail with 403)
curl -H "Cookie: SESSION=..." http://localhost:8080/api/admin/cmdb/datasets
```

---

## 🎯 Success Criteria

**All these should be TRUE:**

- [x] Compliance chart segments are clickable
- [x] Dashboard filters when segment clicked
- [x] Dashboard cards have consistent heights
- [x] Long labels truncate with ellipsis
- [x] Carried-forward comments have amber styling
- [x] Data tab auto-refreshes after report upload
- [x] Comments tab auto-refreshes after report upload
- [x] X-Correlation-ID in all API responses
- [x] Error responses include correlation IDs
- [x] Admin users see all sections
- [x] Normal users see limited sections
- [x] Normal users see only scoped findings
- [x] API returns 403 for unauthorized endpoints

**If all checked → READY FOR PRODUCTION** ✅

---

**Next Steps:**
1. Complete testing checklist above
2. Document any issues found
3. If all pass → Deploy to production
4. Monitor for 24 hours
5. Gather user feedback

Good luck! 🚀
