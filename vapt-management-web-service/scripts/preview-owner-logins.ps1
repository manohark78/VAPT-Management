param([string]$Emails)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
$previousMode = $env:VAPT_LOCAL_OWNER_PREVIEW
$previousUsers = $env:VAPT_PREVIEW_USERS
try {
    if ($env:SPRING_PROFILES_ACTIVE -or $env:VAPT_DB_URL) {
        throw 'Use a fresh local shell without profile or database overrides.'
    }
    if (Test-Path -LiteralPath 'data/embedded-postgres-data/postmaster.pid') {
        throw 'Stop the local embedded database before previewing.'
    }
    if (Test-Path -LiteralPath 'target/stop-owner-preview') {
        throw 'A previous stop marker exists. Remove vapt-management-web-service/target/stop-owner-preview before starting.'
    }
    $maven = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
    if (!$maven) {
        $maven = (Get-ChildItem "$HOME/.m2/wrapper/dists" -Recurse -Filter mvn.cmd |
            Select-Object -First 1).FullName
    }
    if (!$maven) { throw 'A local Maven installation is required.' }
    $options = @('-o','-Pdev','-Dtest=LocalOwnerPreviewTest')
    if (Test-Path -LiteralPath 'target/offline-28/repository') {
        $options += "-Dmaven.repo.local=$((Resolve-Path 'target/offline-28/repository').Path)"
    }
    if (!$Emails) { $Emails = Read-Host 'Enter samples for example.com test users, or comma-separated mapped USER emails' }
    if ([string]::IsNullOrWhiteSpace($Emails)) { throw 'Enter at least one mapped email.' }
    $env:VAPT_LOCAL_OWNER_PREVIEW = 'yes'
    $env:VAPT_PREVIEW_USERS = $Emails
    Write-Host 'Keep the original app stopped. Wait for OWNER_PREVIEW_READY before opening http://127.0.0.1:5182/'
    & $maven @options test
    if ($LASTEXITCODE -ne 0) { throw 'Preview failed. Check the Maven test output.' }
} finally {
    $env:VAPT_LOCAL_OWNER_PREVIEW = $previousMode
    $env:VAPT_PREVIEW_USERS = $previousUsers
    Pop-Location
}
