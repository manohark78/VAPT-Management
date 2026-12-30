# 🔧 Complete Rebuild & Test Guide

**Date:** 2026-12-10  
**Status:** Ready to rebuild  
**Time Required:** 10-15 minutes

---

## 📋 What Changed

### Two Critical Updates:

1. **Performance Fix:** 150k enrichment now uses optimized chunk sizes (1000 instead of 250)
2. **Code Cleanup:** Removed duplicate dashboard endpoint, improved Executive Dashboard

### Must Rebuild:
- ✅ Frontend (Executive Dashboard changed)
- ✅ Backend (Enrichment service + controller changed)

---

## 🚀 Quick Rebuild (3 Steps)

```powershell
# 1. Rebuild Frontend
cd c:\Users\Manohar\Development\VAPT-Management\frontend
npm run build

# 2. Rebuild Backend  
cd ..\backend
mvn clean package -DskipTests

# 3. Restart Application
java -Xmx4g -Xms2g -jar target\vapt-backend-*.jar --spring.profiles.active=dev
```

**Expected time:** 5-7 minutes total

---

## 📊 Detailed Steps

### Step 1: Rebuild Frontend (2 minutes)

```powershell
cd c:\Users\Manohar\Development\VAPT-Management\frontend

# Install dependencies (if first time or package.json changed)
npm install

# Build production bundle
npm run build
```

**Expected output:**
```
✓ 2000 modules transformed.
✓ built in 15s
Syncing static assets to backend...
✓ Copied to ../vapt-management-web-service/src/main/resources/static/
```

**Verify:**
```powershell
# Check bundle was created
Get-Item ../vapt-management-web-service/src/main/resources/static/assets/*.js

# Should show files with today's date
```

---

### Step 2: Rebuild Backend (3-5 minutes)

```powershell
cd c:\Users\Manohar\Development\VAPT-Management\backend

# Clean and rebuild
mvn clean package -DskipTests
```

**Expected output:**
```
[INFO] --- maven-compiler-plugin:3.11.0:compile (default-compile) @ vapt-backend ---
[INFO] Compiling 158 source files
[INFO] 
[INFO] --- maven-jar-plugin:3.3.0:jar (default-jar) @ vapt-backend ---
[INFO] Building jar: target/vapt-backend-0.0.1-SNAPSHOT.jar
[INFO] 
[INFO] --- spring-boot-maven-plugin:3.2.1:repackage (repackage) @ vapt-backend ---
[INFO] 
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
```

**Verify:**
```powershell
# Check JAR was created
Get-Item target\*.jar | Select-Object Name, LastWriteTime

# Should show:
# Name                              LastWriteTime
# ----                              -------------
# vapt-backend-0.0.1-SNAPSHOT.jar   12/10/2026 XX:XX:XX
```

---

### Step 3: Stop Old Application

```powershell
# Find Java process
Get-Process | Where-Object { $_.ProcessName -eq "java" -and $_.Path -like "*vapt*" }

# Stop it
Get-Process | Where-Object { $_.ProcessName -eq "java" } | Stop-Process

# Or if running in IDE/terminal, just Ctrl+C
```

**Alternative:** If you know the PID:
```powershell
Stop-Process -Id <PID>
```

---

### Step 4: Start New Application (30 seconds)

```powershell
cd c:\Users\Manohar\Development\VAPT-Management\backend

# Start with increased heap memory
java -Xmx4g -Xms2g -jar target\vapt-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=dev
```

**VM Options Explanation:**
- `-Xmx4g` = Max 4GB heap (for large imports)
- `-Xms2g` = Start with 2GB heap
- `--spring.profiles.active=dev` = Use H2 database

**Watch for startup log:**
```
INFO ... DatabaseCapabilities - Detected H2 - applying H2 bounded-I/O optimizations (enrichmentThreads=2, chunkSize=1000, jdbcBatchSize=500)
INFO ... Started VaptApplication in X.XXX seconds
```

✅ **If you see "chunkSize=1000", the fix is active!**

---

## ✅ Verification Checklist

### 1. Check Startup Logs

```powershell
# Look for optimization message
Get-Content logs\vapt-application.log -Tail 50 | Select-String -Pattern "Detected H2"
```

**Expected:**
```
Detected H2 - applying H2 bounded-I/O optimizations (enrichmentThreads=2, chunkSize=1000, jdbcBatchSize=500)
```

✅ **Pass:** Shows chunkSize=1000  
❌ **Fail:** Shows chunkSize=250 (old version still running)

---

### 2. Test Executive Dashboard

1. Open browser: `http://localhost:8080`
2. Navigate to **Executive Dashboard**
3. Check browser console (F12):
   - ✅ No 404 errors
   - ✅ All sections load
   - ✅ Open/closed counts display

**Expected API calls:**
```
GET /api/reports/internal-va/dashboard/full
GET /api/reports/gcp-va/dashboard/full
GET /api/reports/wiz-va/dashboard/full
GET /api/reports/verizon-network-pt/dashboard/full
GET /api/reports/verizon-gcp-pt/dashboard/full
```

❌ **Should NOT see:**
```
GET /api/reports/*/dashboard (without /full)
```

---

### 3. Test Individual Report Dashboard

1. Click on any report section (e.g., "Internal VA Findings")
2. Navigate to **Dashboard** tab
3. Check browser console:
   - ✅ Single API call to `/dashboard/full`
   - ✅ Charts render correctly
   - ✅ Four-snapshot comparison works

---

### 4. Test 150k Import (Optional - 15 minutes)

```powershell
# 1. Prepare 150k CSV file
# 2. Upload via UI
# 3. Watch logs

Get-Content logs\vapt-application.log -Tail 100 -Wait | Select-String -Pattern "operation=report.enrichment"
```

**Expected logs:**
```
operation=report.enrichment event=started ... database=H2 chunkSize=1000 threads=2
operation=report.enrichment event=completed status=SUCCESS ... durationMs=450000
```

**Expected time:**
- Parsing: ~1 minute
- Staging: ~1 minute
- **Enrichment: 5-10 minutes** (was failing at 6 minutes before fix)
- Reconciliation: ~2 minutes
- **Total: 10-15 minutes**

✅ **Pass:** Import completes successfully  
❌ **Fail:** Times out or shows chunkSize=250

---

## 🚨 Troubleshooting

### Issue 1: Still shows chunkSize=250

**Problem:** Old code still running

**Solution:**
```powershell
# 1. Verify new JAR timestamp
Get-Item vapt-management-web-service\target\*.jar | Select-Object LastWriteTime
# Should be TODAY

# 2. Kill ALL Java processes
Get-Process | Where-Object { $_.ProcessName -eq "java" } | Stop-Process -Force

# 3. Verify no Java running
Get-Process | Where-Object { $_.ProcessName -eq "java" }
# Should be empty

# 4. Start fresh
cd vapt-management-web-service
java -Xmx4g -Xms2g -jar target\vapt-backend-0.0.1-SNAPSHOT.jar
```

---

### Issue 2: Executive Dashboard shows 404 errors

**Problem:** Frontend not rebuilt or not synced

**Solution:**
```powershell
# 1. Rebuild frontend
cd vapt-management-web-app
npm run build

# 2. Verify files copied
Get-ChildItem ..\vapt-management-web-service\src\main\resources\static\assets\

# Should show fresh files

# 3. Restart backend
cd ..\backend
# Stop Java process
# Start: java -Xmx4g ...
```

---

### Issue 3: Maven build fails

**Problem:** Compilation error

**Solution:**
```powershell
# 1. Check error message
mvn clean compile

# 2. If missing dependencies
mvn dependency:resolve

# 3. Force update
mvn clean compile -U

# 4. If still fails, check Java version
java -version
# Should be Java 21
```

---

### Issue 4: Out of memory during import

**Problem:** Heap too small

**Solution:**
```powershell
# Increase heap size
java -Xmx8g -Xms4g -jar target\vapt-backend-*.jar
```

---

## 📁 Quick Reference

### File Locations:

```
c:\Users\Manohar\Development\VAPT-Management\
├── vapt-management-web-app\
│   ├── package.json
│   └── src\features\reports\ExecutiveDashboardPage.tsx ✅ CHANGED
├── vapt-management-web-service\
│   ├── pom.xml
│   ├── src\main\java\com\company\vapt\
│   │   ├── finding\controller\FindingWorkspaceController.java ✅ CHANGED
│   │   └── enrichment\service\ReportToCmdbEnrichmentService.java ✅ CHANGED
│   ├── src\main\resources\
│   │   ├── application-dev.yml ✅ CHANGED
│   │   └── static\ (frontend build output)
│   └── target\vapt-backend-*.jar (rebuild creates this)
└── logs\vapt-application.log (check this for verification)
```

### Key Commands:

```powershell
# Frontend build
cd vapt-management-web-app && npm run build

# Backend build
cd vapt-management-web-service && mvn clean package -DskipTests

# Start application
java -Xmx4g -Xms2g -jar vapt-management-web-service\target\vapt-backend-*.jar

# Check logs
Get-Content logs\vapt-application.log -Tail 50 -Wait

# Kill Java
Get-Process | Where-Object { $_.ProcessName -eq "java" } | Stop-Process
```

---

## 🎯 Success Criteria

### ✅ Build Success:
```
[ ] Frontend builds without errors
[ ] npm run build completes
[ ] Static files copied to vapt-management-web-service/src/main/resources/static
[ ] Backend compiles (158 source files)
[ ] mvn package succeeds
[ ] New JAR created in target/
```

### ✅ Startup Success:
```
[ ] Application starts without errors
[ ] Logs show: "Detected H2 ... chunkSize=1000"
[ ] No startup exceptions
[ ] Server responds on http://localhost:8080
```

### ✅ Runtime Success:
```
[ ] Executive Dashboard loads
[ ] All sections display
[ ] No 404 errors in console
[ ] Individual dashboards work
[ ] 150k import completes (optional)
```

---

## 🎉 You're Done!

After completing all steps and passing verification:

✅ **Performance optimization is active** (chunkSize=1000)  
✅ **Code cleanup is deployed** (unified dashboard endpoint)  
✅ **Application is ready for testing**

### Next Steps:

1. **Test 150k import** to verify performance improvement
2. **Monitor dashboard performance** to ensure caching works
3. **Run full test suite** (optional): `mvn test`
4. **Document actual performance** after real-world testing

---

**Last Updated:** 2026-12-10  
**Status:** Ready to rebuild  
**Expected Total Time:** 10-15 minutes  
**Expected Result:** Working application with optimizations active
