# PowerShell 7. Uses separate storage from the native dashboard.
param([ValidateSet("start","stop","status")][string]$Action="start")
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
$previous = $env:CONTRACTIQ_DB_PASSWORD
try {
    $secret = 'private/compose.password'
    if (!(Test-Path $secret)) {
        New-Item private -ItemType Directory -Force | Out-Null
        [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)) |
            Set-Content $secret -Encoding ascii
    }
    $env:CONTRACTIQ_DB_PASSWORD = (Get-Content $secret -Raw).Trim()
    switch ($Action) {
        'stop' { docker compose down }
        'status' { docker compose ps }
        'start' {
            docker compose up --build --detach --wait
            if ($LASTEXITCODE) { throw 'Compose failed to start.' }
            $url = 'http://127.0.0.1:5180'
            for ($i=0; $i -lt 30; $i++) {
                try {
                    $state = Invoke-RestMethod "$url/api/workspace" -Method Post -Headers @{'X-Dashboard'='1'} -TimeoutSec 3
                    if ($state.storage) {
                        Write-Host "ContractIQ is ready at $url/?demo"
                        return
                    }
                } catch {
                    # Java may still be initialising the schema.
                }
                Start-Sleep -Seconds 2
            }
            throw 'The dashboard did not become ready. Check Docker Desktop logs.'
        }
    }
    if ($LASTEXITCODE) { throw 'Compose command failed.' }
} finally {
    $env:CONTRACTIQ_DB_PASSWORD = $previous
    Pop-Location
}
