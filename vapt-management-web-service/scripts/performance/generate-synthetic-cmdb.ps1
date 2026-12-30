[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [string] $OutputDirectory,
    [ValidateRange(1, 100)] [int] $HostCount = 100,
    [ValidateSet('GCP', 'NETWORK', 'INTERNAL')] [string] $Layout = 'GCP'
)

$ErrorActionPreference = 'Stop'
$output = [System.IO.Path]::GetFullPath($OutputDirectory)
if (Test-Path -LiteralPath $output) { throw "Output directory already exists; refusing to overwrite: $output" }
New-Item -ItemType Directory -Path $output | Out-Null
$utf8 = [System.Text.UTF8Encoding]::new($false)
$writers = @{}
try {
    foreach ($dataset in 'JAS', 'NETWORK', 'GCP') {
        $writer = [System.IO.StreamWriter]::new((Join-Path $output ($dataset.ToLowerInvariant() + '.csv')), $false, $utf8)
        $writer.WriteLine('Host,IP Address,Name,Tu_AppName,Environment,OwnedBy,Application ID,Public Facing Application')
        $writers[$dataset] = $writer
    }
    for ($index = 1; $index -le $HostCount; $index++) {
        $targetHost = 'asset-{0:D3}.synthetic.invalid' -f $index
        $appId = 'SYNTH-APP-{0:D3}' -f $index
        $row = '"{0}","198.51.100.{1}","{0}","Synthetic App {1}","Test","Synthetic Owner","{2}","No"' -f `
            $targetHost, $index, $appId
        switch ($Layout) {
            'GCP' { $writers['GCP'].WriteLine($row); $writers['JAS'].WriteLine(('"jas-extra-{0:D3}.synthetic.invalid",,"",,,,,"No"' -f $index)); $writers['NETWORK'].WriteLine(('"network-extra-{0:D3}.synthetic.invalid",,"",,,,,"No"' -f $index)) }
            'NETWORK' { $writers['NETWORK'].WriteLine($row); $writers['JAS'].WriteLine(('"jas-extra-{0:D3}.synthetic.invalid",,"",,,,,"No"' -f $index)); $writers['GCP'].WriteLine(('"gcp-extra-{0:D3}.synthetic.invalid",,"",,,,,"No"' -f $index)) }
            'INTERNAL' {
                $dataset = @('JAS', 'NETWORK', 'GCP')[($index - 1) % 3]
                $writers[$dataset].WriteLine($row)
                foreach ($other in 'JAS', 'NETWORK', 'GCP') {
                    if ($other -ne $dataset) { $writers[$other].WriteLine(('"{0}-extra-{1:D3}.synthetic.invalid",,"",,,,,"No"' -f $other.ToLowerInvariant(), $index)) }
                }
            }
        }
    }
    $headcount = [System.IO.StreamWriter]::new((Join-Path $output 'headcount.csv'), $false, $utf8)
    try {
        $headcount.WriteLine("Preferred Name,Associate's Email,CM4,CM5,CM6")
        $headcount.WriteLine('Synthetic Owner,owner@synthetic.invalid,Synthetic Org,Synthetic Cost Centre,Synthetic Location')
    } finally { $headcount.Dispose() }
    $inventory = [System.IO.StreamWriter]::new((Join-Path $output 'app-inventory.csv'), $false, $utf8)
    try {
        $inventory.WriteLine('ApplicationId,Plan Application Owner 1,Plan Application Owner 2')
        for ($index = 1; $index -le $HostCount; $index++) {
            $inventory.WriteLine(('SYNTH-APP-{0:D3},Synthetic Owner,Synthetic Backup Owner' -f $index))
        }
    } finally { $inventory.Dispose() }
} finally {
    foreach ($writer in $writers.Values) { $writer.Dispose() }
}
Write-Output "Generated synthetic CMDB files for $HostCount hosts ($Layout layout) at $output"
