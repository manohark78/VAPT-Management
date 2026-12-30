[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [string] $BaseRef
)

$ErrorActionPreference = 'Stop'
$root = (& git rev-parse --show-toplevel 2>$null)
if ($LASTEXITCODE -ne 0 -or -not $root) { throw 'Run this check from inside the Git repository.' }
$root = [System.IO.Path]::GetFullPath($root.Trim())
Push-Location $root
try {
    $status = @(& git status --porcelain=v1 --untracked-files=all)
    if ($status.Count -gt 0) {
        throw "Working tree is not clean ($($status.Count) changed paths). Review and intentionally commit or preserve each change before release."
    }

    $tracked = @(& git ls-files)
    $sensitivePathPattern = '(^|/)(\.env($|\.)|data/|uploads/|pgdata/|postgres-data/|node_modules/|target/|dist/)|\.(mv\.db|trace\.db|lock\.db|dump|backup|pem|key|p12|jks)$'
    $sensitivePaths = @($tracked | Where-Object { $_ -match $sensitivePathPattern })
    if ($sensitivePaths.Count -gt 0) {
        throw "Sensitive or generated paths are tracked: $($sensitivePaths -join ', ')"
    }

    $requiredIgnores = @('vapt-management-web-service/data/vaptdb.mv.db', 'vapt-management-web-service/data/storage/uploads/example.csv',
        'vapt-management-web-service/target/classes/example.class', 'vapt-management-web-app/node_modules/example/index.js', '.env', '.env.local')
    foreach ($path in $requiredIgnores) {
        & git check-ignore --no-index -q -- $path
        if ($LASTEXITCODE -ne 0) { throw "Expected path is not ignored by Git: $path" }
    }

    & git rev-parse --verify --quiet $BaseRef | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Base ref does not exist: $BaseRef" }
    $diff = @(& git diff "$BaseRef...HEAD" --no-ext-diff --unified=0)
    if ($LASTEXITCODE -ne 0) { throw "Could not compare the release branch with base ref $BaseRef" }
    $privateKey = '-----BEGIN (RSA|OPENSSH|EC|DSA|PGP) PRIVATE KEY-----'
    $credential = '(?i)(password|secret|api[_-]?key|access[_-]?token)\s*[:=]\s*["''][^"''<>\s]{12,}["'']'
    $lineNumber = 0
    $findings = [System.Collections.Generic.List[string]]::new()
    foreach ($line in $diff) {
        $lineNumber++
        if ($line.StartsWith('+') -and -not $line.StartsWith('+++') -and ($line -match $privateKey -or $line -match $credential)) {
            $findings.Add("diff-line-$lineNumber")
        }
    }
    if ($findings.Count -gt 0) { throw "Potential credential/private-key content found at $($findings -join ', '); inspect locally without sharing values." }
    Write-Output 'Release safety checks passed: clean Git tree, no tracked sensitive paths, ignore rules active, no obvious credentials in committed diff.'
} finally {
    Pop-Location
}
