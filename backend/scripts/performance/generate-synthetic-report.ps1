[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateRange(1, 500000)]
    [int] $RowCount,

    [Parameter(Mandatory = $true)]
    [string] $OutputPath,

    [ValidateRange(1, 100)]
    [int] $DuplicateValueBuckets = 100
)

$ErrorActionPreference = 'Stop'
$resolved = [System.IO.Path]::GetFullPath($OutputPath)
$parent = [System.IO.Path]::GetDirectoryName($resolved)
if (-not [System.IO.Directory]::Exists($parent)) {
    [System.IO.Directory]::CreateDirectory($parent) | Out-Null
}
if (Test-Path -LiteralPath $resolved) {
    throw "Output file already exists; refusing to overwrite: $resolved"
}

$utf8 = [System.Text.UTF8Encoding]::new($false)
$stream = [System.IO.File]::Open($resolved, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
$writer = [System.IO.StreamWriter]::new($stream, $utf8, 1048576)
try {
    $writer.WriteLine('UID,Targets,Risk Rating,Risk Score,Severity,AppTag,Results')
    for ($row = 1; $row -le $RowCount; $row++) {
        $bucket = (($row - 1) % $DuplicateValueBuckets) + 1
        $uid = 'SYNTH-{0:D7}' -f $row
        $targetHost = 'asset-{0:D3}.synthetic.invalid' -f $bucket
        $rating = @('Critical', 'High', 'Medium', 'Low')[(($row - 1) % 4)]
        $score = (($row * 37) % 101)
        $severity = @('Critical', 'High', 'Medium', 'Low')[(($row - 1) % 4)]
        $appTag = 'SyntheticApp-{0:D3}' -f $bucket
        $result = 'Synthetic acceptance data row {0}; generated locally.' -f $row
        $writer.WriteLine('"' + $uid + '","' + $targetHost + '","' + $rating + '",' + $score + ',"' + $severity + '","' + $appTag + '","' + $result + '"')
    }
}
finally {
    $writer.Dispose()
}

Write-Output ("Generated {0:N0} synthetic rows at {1}" -f $RowCount, $resolved)
