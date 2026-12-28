# Run in PowerShell 7. Keep this terminal open while using the dashboard.
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $url = 'http://127.0.0.1:5173'
    $ports = [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    if (5173 -in $ports) {
        $state = Invoke-RestMethod "$url/api/workspace" -Method Post -Headers @{'X-Dashboard'='1'} -TimeoutSec 10
        if ($null -eq $state.storage) { throw 'Another application is using port 5173.' }
        Write-Host "Dashboard already running at $url (PostgreSQL: $($state.storage))"
        return
    }
    if (50051 -in $ports) { throw 'Stop the standalone gRPC server on port 50051 first.' }
    if (!(Test-Path dashboard/dist/index.html)) {
        npm.cmd --prefix dashboard ci
        if ($LASTEXITCODE) { throw 'Dashboard dependency installation failed.' }
        npm.cmd --prefix dashboard run build
        if ($LASTEXITCODE) { throw 'Dashboard build failed.' }
    }
    ./scripts/database.ps1
    Write-Host "Wait for the dashboard startup message, then open $url. Press Ctrl+C to stop."
    mvn.cmd compile exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.DashboardServer"
    if ($LASTEXITCODE) { throw 'Dashboard startup failed. See the Maven output above.' }
} finally {
    Pop-Location
}
