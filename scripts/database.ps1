# Run from a PowerShell 7 terminal. Settings apply to this terminal only.
param([ValidateSet("start","stop")][string]$Action="start",
      [string]$Bin="C:\Program Files\PostgreSQL\17\bin")
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../private'
$data = Join-Path $root 'pgdata'
$secret = Join-Path $root 'postgres.password'
$ctl = Join-Path $Bin 'pg_ctl.exe'
if ($Action -eq 'stop') {
    & $ctl -D $data -m fast -w stop
    if ($LASTEXITCODE) { throw 'PostgreSQL stop failed' }
    return
}
if (!(Test-Path "$data/PG_VERSION")) {
    New-Item $root -ItemType Directory -Force | Out-Null
    if (!(Test-Path $secret)) {
        [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)) |
            Set-Content $secret -Encoding ascii
    }
    & "$Bin/initdb.exe" -D $data -U contract_local -A scram-sha-256 "--pwfile=$secret" -E UTF8 --locale=C
    if ($LASTEXITCODE) { throw 'PostgreSQL initialisation failed' }
}
& $ctl -D $data status | Out-Null
if ($LASTEXITCODE) {
    & $ctl -D $data -o '-h 127.0.0.1 -p 55432' -l "$root/postgres.log" -w start
    if ($LASTEXITCODE) { throw 'PostgreSQL startup failed. See private/postgres.log.' }
}
$env:CONTRACT_DB_URL = 'jdbc:postgresql://127.0.0.1:55432/postgres'
$env:CONTRACT_DB_USER = 'contract_local'
$env:CONTRACT_DB_PASSWORD = (Get-Content $secret -Raw).Trim()
Write-Host 'Local contracts database ready on 127.0.0.1:55432'
