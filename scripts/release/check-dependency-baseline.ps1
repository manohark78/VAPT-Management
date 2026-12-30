[CmdletBinding()]
param([string] $Reports = "$PSScriptRoot/../../vapt-management-web-service/target/surefire-reports")

# Offline regression check for the three reviewed dependency lines only.
# Use freshly generated Maven test results from the build being assessed.
$ErrorActionPreference = 'Stop'
$reportsFound = @(Get-ChildItem -LiteralPath $Reports -Filter 'TEST-*.xml' -File)
if (!$reportsFound.Count) { throw 'Run the backend tests first.' }
$versions = @{}
foreach ($report in $reportsFound) {
    $classpath = Select-String -LiteralPath $report.FullName -SimpleMatch 'name="java.class.path"' | Select-Object -First 1
    if (!$classpath) { throw "Missing Java classpath in $($report.Name)" }
    foreach ($name in @('spring-web','tomcat-embed-core')) {
        $matchesFound = [regex]::Matches($classpath.Line, "[/\\]$name-([0-9.]+)\.jar")
        if (!$matchesFound.Count) { throw "Cannot verify $name in $($report.Name)" }
        foreach ($entry in $matchesFound) {
            $version = $entry.Groups[1].Value
            if ($versions[$name] -and $versions[$name] -ne $version) { throw "Mixed $name versions. Check build outputs." }
            $versions[$name] = $version
        }
    }
}
$versions['echarts'] = & node -p "require(process.argv[1]).packages['node_modules/echarts'].version" "$PSScriptRoot/../../vapt-management-web-app/package-lock.json"
if ($LASTEXITCODE -ne 0) { throw 'Cannot read ECharts version.' }
$minimum = @{'spring-web'='7.0.11'; 'tomcat-embed-core'='11.0.30'; 'echarts'='6.1.0'}
$pending = @()
foreach ($name in $minimum.Keys) {
    $current = [version]$versions[$name]
    $floor = [version]$minimum[$name]
    if (!$current -or $current.Major -ne $floor.Major -or $current.Minor -ne $floor.Minor -or $current -lt $floor) {
        $pending += "$name $current (reviewed baseline $floor)"
    }
}
if ($pending.Count) { throw "Dependency review required. $($pending -join ', ')" }
Write-Output 'Reviewed baselines satisfied. A current advisory scan is still required.'
