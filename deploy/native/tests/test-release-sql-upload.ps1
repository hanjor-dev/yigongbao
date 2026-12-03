$ErrorActionPreference = 'Stop'
$uploader = Join-Path $PSScriptRoot '../upload-release-sql.ps1'
$uploadTestCapture = @{ Files = @{}; Manifest = @() }
function ssh { $global:LASTEXITCODE = 0 }
function scp {
    $source, $destination = $args
    $name = ($destination -split '/')[-1]
    if (!$name) { $name = Split-Path -Leaf $source }
    $uploadTestCapture.Files[$name] = (Get-FileHash -LiteralPath $source).Hash.ToLowerInvariant()
    if ($name -eq 'SHA256SUMS') { $uploadTestCapture.Manifest = [IO.File]::ReadAllLines($source) }
    $global:LASTEXITCODE = 0
}
function Assert-SqlFiles([string[]]$expected) {
    $names = @($uploadTestCapture.Files.Keys | Where-Object { $_ -like '*.sql' } | Sort-Object)
    if (($names -join ',') -cne ($expected -join ',')) { throw "Unexpected SQL files: $names" }
    $lines = $expected | ForEach-Object { $uploadTestCapture.Files[$_] + ' *' + $_ }
    if (($lines -join '|') -cne ($uploadTestCapture.Manifest -join '|')) { throw 'Manifest differs from uploaded files' }
}
& $uploader -Target offline -Mode init | Out-Null
Assert-SqlFiles @('00_schema.sql', '01_seed.sql')
foreach ($pair in @{ '00_schema.sql' = 'ddl.sql'; '01_seed.sql' = 'init.sql' }.GetEnumerator()) {
    $source = Join-Path $PSScriptRoot "../../../sql/$($pair.Value)"
    if ($uploadTestCapture.Files[$pair.Key] -ne (Get-FileHash -LiteralPath $source).Hash) {
        throw "Wrong initialization source: $($pair.Key)"
    }
}
$uploadTestCapture.Files.Clear()
& $uploader -Target offline -Mode upgrade -Numbers @('11') | Out-Null
Assert-SqlFiles @('11_2026-12-02-merge-order-display-columns.sql')
Write-Output 'PASS: empty rehearsal and selected upgrade SQL manifests match the uploaded bytes'
