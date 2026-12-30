[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('dev', 'postgresql', 'prod')]
    [string] $ProfileName,
    [switch] $FirstRun,
    [switch] $ShowConfig
)

$ErrorActionPreference = 'Stop'
$localFile = Join-Path $PSScriptRoot 'vapt.local.json'
$settings = @{}
if (Test-Path -LiteralPath $localFile) {
    $settings = Get-Content -LiteralPath $localFile -Raw | ConvertFrom-Json
}
if (!$ProfileName -and $env:SPRING_PROFILES_ACTIVE) { $ProfileName = $env:SPRING_PROFILES_ACTIVE }
if (!$ProfileName -and $settings.profile) { $ProfileName = $settings.profile }
if (!$ProfileName) { $ProfileName = 'dev' }
$ProfileName = $ProfileName.ToLowerInvariant()

function Read-VaptSecret([string] $Prompt) {
    $secret = Read-Host $Prompt -AsSecureString
    try {
        if (!$secret.Length) { throw 'A password is required.' }
        return [System.Net.NetworkCredential]::new('', $secret).Password
    } finally { $secret.Dispose() }
}

# Keep paths relative to the service directory, even when launched from another directory.
$saved = @{}
foreach ($name in 'VAPT_DB_URL','VAPT_DB_USERNAME','VAPT_DB_PASSWORD','VAPT_ADMIN_INITIAL_PASSWORD','SERVER_ADDRESS') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name)
}
$serviceDir = Join-Path $PSScriptRoot 'vapt-management-web-service'
Push-Location -LiteralPath $serviceDir
try {
    $maven = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
    if (!$maven) {
        $maven = Get-ChildItem -Path "$HOME/.m2/wrapper/dists/apache-maven-*/*/apache-maven-*/bin/mvn.cmd","$HOME/.m2/wrapper/dists/apache-maven-*/*/bin/mvn.cmd" -File -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    }
    if (!$maven) { throw 'Install Maven and add its bin directory to PATH. Java 21 is required.' }
    $mavenArgs = @("spring-boot:run", "-Dspring-boot.run.profiles=$ProfileName")
    Write-Host "Spring profile = $ProfileName"
    Write-Host "Service directory = $serviceDir"
    if ($ProfileName -eq 'prod') {
        Write-Host 'Open the HTTPS URL configured on your reverse proxy.'
    } else {
        $env:SERVER_ADDRESS = '127.0.0.1'
        $webPort = if ($env:SERVER_PORT) { $env:SERVER_PORT } else { '8080' }
        Write-Host "Application = http://localhost:$webPort"
    }
    if ($ProfileName -eq 'dev') {
        $mavenArgs = @('-Pdev') + $mavenArgs
        $port = if ($env:VAPT_EMBEDDED_POSTGRES_PORT) { $env:VAPT_EMBEDDED_POSTGRES_PORT } else { '5434' }
        $data = if ($env:VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY) { $env:VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY } else { './data/embedded-postgres-data' }
        Write-Host "Embedded PostgreSQL = jdbc:postgresql://localhost:$port/postgres"
        Write-Host "Data directory = $($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($data))"
        if (!(Test-Path -LiteralPath (Join-Path $data 'PG_VERSION'))) {
            # Pulling a Git rename leaves ignored database and upload files in the old directory.
            if (!$env:VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY -and
                (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'backend/data/embedded-postgres-data/PG_VERSION'))) {
                Write-Warning 'The previous database is still under backend/data. This launch would create a fresh database. See the README upgrade instructions to retain existing data.'
            }
            $FirstRun = $true
        }
    } else {
        if ($ProfileName -eq 'postgresql') {
            if (!$env:VAPT_DB_URL) { $env:VAPT_DB_URL = $settings.databaseUrl }
            if (!$env:VAPT_DB_USERNAME) { $env:VAPT_DB_USERNAME = $settings.databaseUsername }
        }
        if (!$ShowConfig) {
            if (!$env:VAPT_DB_URL) { $env:VAPT_DB_URL = Read-Host 'PostgreSQL JDBC URL (jdbc:postgresql://host:5434/database)' }
            if (!$env:VAPT_DB_USERNAME) { $env:VAPT_DB_USERNAME = Read-Host 'PostgreSQL username' }
            if (!$env:VAPT_DB_USERNAME -or $env:VAPT_DB_URL -notmatch '^jdbc:postgresql://[^/@? ]+/[^/? ]+') {
                throw 'Provide a database username and a JDBC URL including the database name.'
            }
            if (!$env:VAPT_DB_PASSWORD) { $env:VAPT_DB_PASSWORD = Read-VaptSecret 'PostgreSQL password' }
        }
        if ($env:VAPT_DB_URL -match '^jdbc:postgresql://[^/@? ]+/[^/? ]+') {
            Write-Host "External PostgreSQL = $(($env:VAPT_DB_URL -split '\?')[0] -replace '//[^/]*@','//')"
        } else { Write-Host 'External PostgreSQL URL is missing or invalid. Use jdbc:postgresql://host:5434/database.' }
    }
    if ($ShowConfig) {
        Write-Host "Maven = $maven $mavenArgs"
        return
    }
    if ($FirstRun -and !$env:VAPT_ADMIN_INITIAL_PASSWORD) {
        $env:VAPT_ADMIN_INITIAL_PASSWORD = Read-VaptSecret 'Choose the initial application admin password'
    }
    & $maven @mavenArgs
    if ($LASTEXITCODE -ne 0) { throw "Maven exited with code $LASTEXITCODE. For a new administrator, start with -FirstRun." }
} finally {
    foreach ($name in $saved.Keys) {
        if ($null -eq $saved[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name, $saved[$name])
        }
    }
    Pop-Location
}
