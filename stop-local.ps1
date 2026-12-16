$ErrorActionPreference = 'Continue'
Set-Location -LiteralPath $PSScriptRoot
$manifestPath = Join-Path $PSScriptRoot 'logs/runstate/local-processes.json'

if (Test-Path -LiteralPath $manifestPath) {
    $entries = @(Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json)
    foreach ($entry in $entries) {
        try {
            $process = Get-Process -Id ([int]$entry.processId) -ErrorAction Stop
            $ticks = $process.StartTime.ToUniversalTime().Ticks
            if ($ticks -eq [long]$entry.startTicks) {
                Stop-Process -Id $process.Id -Force -ErrorAction Stop
                Write-Host "Stopped $($entry.role) (PID $($entry.processId))"
            } else {
                Write-Host "Skipped PID $($entry.processId); it belongs to a different process now."
            }
        } catch {
            Write-Host "$($entry.role) is already stopped."
        }
    }
    Remove-Item -LiteralPath $manifestPath -Force -ErrorAction SilentlyContinue
} else {
    Write-Host 'No processes from start-local.ps1 are recorded.'
    Write-Host 'Any web process started manually must be stopped in its original PowerShell window with Ctrl+C.'
}

& docker compose -f (Join-Path $PSScriptRoot 'compose.yaml') stop rabbitmq
if ($LASTEXITCODE -eq 0) {
    Write-Host 'RabbitMQ stopped. Persistent broker data and SQLite files were kept.'
} else {
    Write-Host 'RabbitMQ was not running, or Docker Desktop is unavailable.'
}
