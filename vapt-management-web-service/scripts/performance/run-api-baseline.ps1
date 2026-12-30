[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string[]] $Uri,

    [ValidateRange(1, 10000)]
    [int] $Iterations = 100,

    [ValidateRange(0, 1000)]
    [int] $WarmupIterations = 10,

    [ValidateRange(0, 60000)]
    [int] $DelayMilliseconds = 0,

    [int] $JvmProcessId = 0,

    [string] $OutputDirectory = (Join-Path $PSScriptRoot "results")
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

foreach ($target in $Uri) {
    $parsed = [Uri]::new($target)
    if ($parsed.Scheme -notin @("http", "https")) {
        throw "Only HTTP and HTTPS API targets are supported."
    }
}

$token = [Environment]::GetEnvironmentVariable("VAPT_PERF_BEARER_TOKEN")
$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.UseCookies = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromMinutes(2)
if (-not [string]::IsNullOrWhiteSpace($token)) {
    $client.DefaultRequestHeaders.Authorization =
        [System.Net.Http.Headers.AuthenticationHeaderValue]::new("Bearer", $token)
}

function Get-ProcessSnapshot([int] $ProcessId) {
    if ($ProcessId -le 0) { return $null }
    $process = Get-Process -Id $ProcessId -ErrorAction Stop
    return [ordered]@{
        processId = $process.Id
        workingSetBytes = $process.WorkingSet64
        privateMemoryBytes = $process.PrivateMemorySize64
        cpuSeconds = [Math]::Round($process.TotalProcessorTime.TotalSeconds, 3)
    }
}

function Get-Percentile([double[]] $Values, [double] $Percentile) {
    if ($Values.Length -eq 0) { return 0 }
    $sorted = @($Values | Sort-Object)
    $rank = [Math]::Max(1, [Math]::Ceiling($Percentile * $sorted.Length))
    return [double]$sorted[$rank - 1]
}

$samples = [System.Collections.Generic.List[object]]::new()
$start = [DateTimeOffset]::UtcNow
$processBefore = Get-ProcessSnapshot $JvmProcessId
$failures = 0

try {
    foreach ($target in $Uri) {
        for ($index = 0; $index -lt $WarmupIterations; $index++) {
            $response = $client.GetAsync($target).GetAwaiter().GetResult()
            $response.Dispose()
        }

        for ($index = 1; $index -le $Iterations; $index++) {
            $timer = [System.Diagnostics.Stopwatch]::StartNew()
            $response = $client.GetAsync($target).GetAwaiter().GetResult()
            $body = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
            $timer.Stop()
            $status = [int]$response.StatusCode
            if ($status -lt 200 -or $status -ge 300) { $failures++ }
            $safeUri = [Uri]::new($target).GetLeftPart([System.UriPartial]::Path)
            $samples.Add([pscustomobject]@{
                timestampUtc = [DateTimeOffset]::UtcNow.ToString("o")
                target = $safeUri
                iteration = $index
                statusCode = $status
                latencyMilliseconds = [Math]::Round($timer.Elapsed.TotalMilliseconds, 3)
                responseBodyBytes = $body.Length
            })
            $response.Dispose()
            if ($DelayMilliseconds -gt 0) { Start-Sleep -Milliseconds $DelayMilliseconds }
        }
    }
}
finally {
    $client.Dispose()
    $handler.Dispose()
}

$processAfter = Get-ProcessSnapshot $JvmProcessId
$latencies = [double[]]@($samples | ForEach-Object { $_.latencyMilliseconds })
$sorted = @($latencies | Sort-Object)
$average = if ($latencies.Length -gt 0) { ($latencies | Measure-Object -Average).Average } else { 0 }
$summaryByTarget = foreach ($targetSamples in ($samples | Group-Object target)) {
    $targetLatencies = [double[]]@($targetSamples.Group | ForEach-Object { $_.latencyMilliseconds })
    [ordered]@{
        target = $targetSamples.Name
        samples = $targetLatencies.Length
        failures = @($targetSamples.Group | Where-Object { $_.statusCode -lt 200 -or $_.statusCode -ge 300 }).Count
        meanLatencyMilliseconds = [Math]::Round(($targetLatencies | Measure-Object -Average).Average, 3)
        p50LatencyMilliseconds = [Math]::Round((Get-Percentile $targetLatencies 0.50), 3)
        p95LatencyMilliseconds = [Math]::Round((Get-Percentile $targetLatencies 0.95), 3)
        p99LatencyMilliseconds = [Math]::Round((Get-Percentile $targetLatencies 0.99), 3)
        meanResponseBodyBytes = [Math]::Round((($targetSamples.Group | Measure-Object responseBodyBytes -Average).Average), 1)
    }
}

New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$stamp = [DateTimeOffset]::UtcNow.ToString("yyyyMMddTHHmmssZ")
$jsonPath = Join-Path $OutputDirectory "api-baseline-$stamp.json"
$csvPath = Join-Path $OutputDirectory "api-baseline-$stamp.csv"
$report = [ordered]@{
    startedAtUtc = $start.ToString("o")
    completedAtUtc = [DateTimeOffset]::UtcNow.ToString("o")
    elapsedSeconds = [Math]::Round(([DateTimeOffset]::UtcNow - $start).TotalSeconds, 3)
    machine = [Environment]::MachineName
    operatingSystem = [Environment]::OSVersion.VersionString
    processorCount = [Environment]::ProcessorCount
    javaVersion = (& java -version 2>&1 | Select-Object -First 1 | Out-String).Trim()
    iterationsPerTarget = $Iterations
    warmupIterationsPerTarget = $WarmupIterations
    totalSamples = $samples.Count
    failedRequests = $failures
    meanLatencyMilliseconds = if ($latencies.Length -gt 0) { [Math]::Round($average, 3) } else { 0 }
    p50LatencyMilliseconds = Get-Percentile $latencies 0.50
    p95LatencyMilliseconds = Get-Percentile $latencies 0.95
    p99LatencyMilliseconds = Get-Percentile $latencies 0.99
    targets = @($summaryByTarget)
    jvmProcessBefore = $processBefore
    jvmProcessAfter = $processAfter
    notes = "Client-side GET latency and response body bytes read by this harness; byte counts reflect the HTTP client's negotiated content encoding. This is not a browser render, database-size, or end-to-end ingestion benchmark."
}

$report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $jsonPath -Encoding utf8
$samples | Export-Csv -LiteralPath $csvPath -NoTypeInformation -Encoding utf8
Write-Output "Wrote $jsonPath"
Write-Output "Wrote $csvPath"
if ($failures -gt 0) { exit 2 }
