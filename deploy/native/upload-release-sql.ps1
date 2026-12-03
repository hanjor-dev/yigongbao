param(
    [Parameter(Mandatory)][string]$Target,
    [Parameter(Mandatory)][ValidateSet('init','upgrade')][string]$Mode,
    [string[]]$Numbers = @()
)
$ErrorActionPreference = 'Stop'
$releaseFiles = [ordered]@{}
if ($Mode -eq 'init') {
    if ($Numbers.Count) { throw 'init uses the current schema and seed' }
    $releaseFiles['00_schema.sql'] = Get-Item -LiteralPath (Join-Path $PSScriptRoot '../../sql/ddl.sql')
    $releaseFiles['01_seed.sql'] = Get-Item -LiteralPath (Join-Path $PSScriptRoot '../../sql/init.sql')
} else {
    $source = Join-Path $PSScriptRoot '../../update_deploy_sql'
    $files = @(Get-ChildItem -LiteralPath $source -File | Where-Object { $_.Name -cmatch '^[0-9]{2}_.+\.sql$' } | Sort-Object Name)
    $ids = @($files | ForEach-Object { $_.Name.Substring(0,2) })
    if (!$files.Count -or ($ids | Group-Object | Where-Object Count -gt 1)) { throw 'Missing SQL files or duplicate numbers' }
    if (!$Numbers.Count -or ($Numbers | Where-Object { $_ -eq '00' -or $_ -cnotin $ids })) { throw 'Select approved existing increment numbers only' }
    foreach ($file in $files) {
        if ($file.Name.Substring(0,2) -cin $Numbers) { $releaseFiles[$file.Name] = $file }
    }
}
foreach ($name in $releaseFiles.Keys) {
    if ($name -cnotmatch '^[0-9]{2}_[A-Za-z0-9._-]+\.sql$' -or !$releaseFiles[$name].Length) { throw "Invalid SQL file: $name" }
}
$manifest = [IO.Path]::GetTempFileName()
try {
    $lines = @($releaseFiles.Keys | ForEach-Object { (Get-FileHash -LiteralPath $releaseFiles[$_].FullName).Hash.ToLowerInvariant() + ' *' + $_ })
    [IO.File]::WriteAllText($manifest, ($lines -join "`n") + "`n", [Text.Encoding]::ASCII)
    $lines
    $stage = 'yigongbao-sql-' + [guid]::NewGuid().ToString('N')
    ssh $Target "umask 077 && mkdir $stage"
    if ($LASTEXITCODE) { throw 'Staging failed' }
    foreach ($name in $releaseFiles.Keys) {
        scp $releaseFiles[$name].FullName "${Target}:$stage/$name"
        if ($LASTEXITCODE) { throw "Upload failed: $name" }
    }
    scp (Join-Path $PSScriptRoot 'run-release-sql.sh') "${Target}:$stage/"
    if ($LASTEXITCODE) { throw 'Runner upload failed' }
    scp $manifest "${Target}:$stage/SHA256SUMS"
    if ($LASTEXITCODE) { throw 'Manifest upload failed' }
    Write-Output "Server staging directory: ~/$stage"
} finally {
    Remove-Item -LiteralPath $manifest
}
