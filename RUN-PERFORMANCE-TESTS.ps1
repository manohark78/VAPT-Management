# VAPT Performance Optimization - Test Execution Script
# Run this script to validate all performance optimizations
# 
# Usage:
#   .\RUN-PERFORMANCE-TESTS.ps1              # Quick tests (1k rows)
#   .\RUN-PERFORMANCE-TESTS.ps1 -Scale       # Scale tests (150k rows)
#   .\RUN-PERFORMANCE-TESTS.ps1 -Full        # Full regression suite

param(
    [switch]$Scale,      # Run 150k scale tests
    [switch]$Full,       # Run full regression suite
    [switch]$PostgreSQL  # Test against PostgreSQL instead of H2
)

$ErrorActionPreference = "Continue"
$backendDir = "c:\Users\Manohar\Development\VAPT-Management\backend"

Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "  VAPT Performance Optimization Test Suite" -ForegroundColor Cyan
Write-Host "===============================================" -ForegroundColor Cyan
Write-Host ""

# Check Maven availability
$maven = $null
if (Test-Path "$backendDir\mvnw.cmd") {
    $maven = "$backendDir\mvnw.cmd"
    Write-Host "✓ Using Maven wrapper: mvnw.cmd" -ForegroundColor Green
} elseif (Get-Command mvn -ErrorAction SilentlyContinue) {
    $maven = "mvn"
    Write-Host "✓ Using system Maven" -ForegroundColor Green
} else {
    Write-Host "✗ Maven not found!" -ForegroundColor Red
    Write-Host "  Please install Maven 3.9+ or ensure mvnw.cmd exists" -ForegroundColor Yellow
    exit 1
}

Write-Host ""

# Navigate to backend
Set-Location $backendDir

# Step 1: Compile
Write-Host "Step 1: Compiling..." -ForegroundColor Yellow
Write-Host "Command: $maven clean compile -DskipTests" -ForegroundColor Gray
& $maven clean compile -DskipTests

if ($LASTEXITCODE -ne 0) {
    Write-Host "✗ Compilation failed!" -ForegroundColor Red
    exit 1
}
Write-Host "✓ Compilation successful" -ForegroundColor Green
Write-Host ""

# Step 2: Migration Safety Tests
Write-Host "Step 2: Testing V5 Migrations..." -ForegroundColor Yellow
Write-Host "Command: $maven test -Dtest=ObservationMigrationSafetyTest" -ForegroundColor Gray
& $maven test -Dtest=ObservationMigrationSafetyTest

if ($LASTEXITCODE -eq 0) {
    Write-Host "✓ Migration safety tests passed" -ForegroundColor Green
} else {
    Write-Host "⚠ Migration safety tests failed (check output)" -ForegroundColor Yellow
}
Write-Host ""

# Step 3: Enrichment Integration Tests
Write-Host "Step 3: Testing Enrichment Pipeline..." -ForegroundColor Yellow
Write-Host "Command: $maven test -Dtest=ReportToCmdbEnrichmentIntegrationTest" -ForegroundColor Gray
& $maven test -Dtest=ReportToCmdbEnrichmentIntegrationTest

if ($LASTEXITCODE -eq 0) {
    Write-Host "✓ Enrichment integration tests passed" -ForegroundColor Green
} else {
    Write-Host "⚠ Enrichment integration tests failed (check output)" -ForegroundColor Yellow
}
Write-Host ""

# Step 4: Performance Tests
if ($Scale) {
    Write-Host "Step 4: Running SCALE Performance Tests (150k rows per report)..." -ForegroundColor Yellow
    Write-Host "⏱  This will take 60-90 minutes..." -ForegroundColor Yellow
    Write-Host ""
    
    $testCmd = "$maven test -Dtest=UniversalPerformanceTest -Dvapt.run-scale-test=true"
    if ($PostgreSQL) {
        $testCmd += " -Dspring.profiles.active=postgresql"
        Write-Host "Database: PostgreSQL" -ForegroundColor Cyan
    } else {
        Write-Host "Database: H2" -ForegroundColor Cyan
    }
    
    Write-Host "Command: $testCmd" -ForegroundColor Gray
    Write-Host ""
    
    $startTime = Get-Date
    Invoke-Expression $testCmd
    $endTime = Get-Date
    $duration = $endTime - $startTime
    
    Write-Host ""
    Write-Host "⏱  Total test duration: $($duration.ToString('hh\:mm\:ss'))" -ForegroundColor Cyan
    
    if ($LASTEXITCODE -eq 0) {
        Write-Host "✓ Scale performance tests PASSED" -ForegroundColor Green
        Write-Host ""
        Write-Host "Review logs above for performance metrics:" -ForegroundColor Yellow
        Write-Host "  - Look for: PERF internal_va import+enrich (150000 rows): XXXXms" -ForegroundColor Gray
        Write-Host "  - Look for: PERF internal_va dashboard=XXXms cached=XXms dataPage=XXXms" -ForegroundColor Gray
    } else {
        Write-Host "✗ Scale performance tests FAILED" -ForegroundColor Red
    }
    
} elseif ($Full) {
    Write-Host "Step 4: Running FULL Regression Suite..." -ForegroundColor Yellow
    Write-Host "⏱  This will take 20-30 minutes..." -ForegroundColor Yellow
    Write-Host ""
    
    $testCmd = "$maven test -Dtest='!GoldenMasterCaptureTest'"
    if ($PostgreSQL) {
        $testCmd += " -Dspring.profiles.active=postgresql"
    }
    
    Write-Host "Command: $testCmd" -ForegroundColor Gray
    Write-Host ""
    
    $startTime = Get-Date
    Invoke-Expression $testCmd
    $endTime = Get-Date
    $duration = $endTime - $startTime
    
    Write-Host ""
    Write-Host "⏱  Total test duration: $($duration.ToString('hh\:mm\:ss'))" -ForegroundColor Cyan
    
    if ($LASTEXITCODE -eq 0) {
        Write-Host "✓ Full regression suite PASSED" -ForegroundColor Green
    } else {
        Write-Host "⚠ Some tests failed - review output above" -ForegroundColor Yellow
        Write-Host "  Known failures documented in HANDOFF.md" -ForegroundColor Gray
    }
    
} else {
    Write-Host "Step 4: Running QUICK Performance Tests (1k rows per report)..." -ForegroundColor Yellow
    Write-Host "⏱  This will take 10-15 minutes..." -ForegroundColor Yellow
    Write-Host ""
    
    $testCmd = "$maven test -Dtest=UniversalPerformanceTest"
    if ($PostgreSQL) {
        $testCmd += " -Dspring.profiles.active=postgresql"
        Write-Host "Database: PostgreSQL" -ForegroundColor Cyan
    } else {
        Write-Host "Database: H2" -ForegroundColor Cyan
    }
    
    Write-Host "Command: $testCmd" -ForegroundColor Gray
    Write-Host ""
    
    $startTime = Get-Date
    Invoke-Expression $testCmd
    $endTime = Get-Date
    $duration = $endTime - $startTime
    
    Write-Host ""
    Write-Host "⏱  Total test duration: $($duration.ToString('hh\:mm\:ss'))" -ForegroundColor Cyan
    
    if ($LASTEXITCODE -eq 0) {
        Write-Host "✓ Quick performance tests PASSED" -ForegroundColor Green
        Write-Host ""
        Write-Host "To run scale tests (150k rows):" -ForegroundColor Yellow
        Write-Host "  .\RUN-PERFORMANCE-TESTS.ps1 -Scale" -ForegroundColor Gray
    } else {
        Write-Host "✗ Quick performance tests FAILED" -ForegroundColor Red
    }
}

Write-Host ""
Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "  Test Execution Complete" -ForegroundColor Cyan
Write-Host "===============================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "Next Steps:" -ForegroundColor Yellow
Write-Host "  1. Review test output above" -ForegroundColor Gray
Write-Host "  2. Check PERFORMANCE-OPTIMIZATION-STATUS.md for detailed status" -ForegroundColor Gray
Write-Host "  3. Document actual performance metrics" -ForegroundColor Gray
if (-not $Scale) {
    Write-Host "  4. Run scale tests: .\RUN-PERFORMANCE-TESTS.ps1 -Scale" -ForegroundColor Gray
}
if (-not $Full) {
    Write-Host "  5. Run full regression: .\RUN-PERFORMANCE-TESTS.ps1 -Full" -ForegroundColor Gray
}
Write-Host ""
