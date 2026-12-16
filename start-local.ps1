$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

$runDir = Join-Path $PSScriptRoot 'logs/runstate'
$manifestPath = Join-Path $runDir 'local-processes.json'
New-Item -ItemType Directory -Force -Path $runDir, (Join-Path $PSScriptRoot 'logs') | Out-Null

function Test-TcpPort([int]$Port) {
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $task = $client.ConnectAsync('127.0.0.1', $Port)
        return $task.Wait(500) -and $client.Connected
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

function Wait-Ready([System.Diagnostics.Process]$Process, [string]$Log, [string]$Marker, [string]$Label) {
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($Process.HasExited) {
            throw "$Label stopped early. See $Log"
        }
        if ((Test-Path -LiteralPath $Log) -and (Select-String -LiteralPath $Log -SimpleMatch $Marker -Quiet)) {
            Write-Host "Ready: $Label"
            return
        }
        Start-Sleep -Milliseconds 300
    }
    throw "Timed out waiting for $Label. See $Log"
}

if (Test-Path -LiteralPath $manifestPath) {
    Write-Host 'An earlier local session is recorded. Stop it first with .\stop-local.ps1.'
    exit 1
}
$reuseWeb = $false
if (Test-TcpPort 8080) {
    try {
        $existingState = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/state' -TimeoutSec 3
        if ($null -ne $existingState.pricePerCredit) {
            $reuseWeb = $true
            Write-Host 'Existing registration web detected; reusing it.'
        } else {
            throw 'Unknown service on port 8080.'
        }
    } catch {
        throw 'Port 8080 is occupied by another service. Stop that service, then retry.'
    }
}

if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'build/App.class'))) {
    & (Join-Path $PSScriptRoot 'build.ps1')
    if ($LASTEXITCODE -and $LASTEXITCODE -ne 0) { throw 'Java build failed.' }
}

if (Test-TcpPort 5672) {
    Write-Host 'RabbitMQ is already available; reusing it.'
} else {
    Write-Host 'Starting RabbitMQ...'
    & docker compose -f (Join-Path $PSScriptRoot 'compose.yaml') up -d
    if ($LASTEXITCODE -ne 0) { throw 'Could not start RabbitMQ. Check Docker Desktop.' }
    $brokerDeadline = [DateTime]::UtcNow.AddSeconds(60)
    while ([DateTime]::UtcNow -lt $brokerDeadline -and -not (Test-TcpPort 5672)) { Start-Sleep -Seconds 1 }
    if (-not (Test-TcpPort 5672)) { throw 'RabbitMQ did not open port 5672 within 60 seconds.' }
}

$java = (Get-Command java -ErrorAction Stop).Source
$classPath = 'build;lib/*'
$roles = if ($reuseWeb) { @('email', 'tuition', 'timetable') } else { @('web', 'email', 'tuition', 'timetable') }
$started = [System.Collections.Generic.List[object]]::new()
try {
    foreach ($role in $roles) {
        $stdout = Join-Path $PSScriptRoot "logs/$role.log"
        $stderr = Join-Path $PSScriptRoot "logs/$role-error.log"
        Remove-Item -LiteralPath $stdout, $stderr -Force -ErrorAction SilentlyContinue
        $arguments = @('--enable-native-access=ALL-UNNAMED', '-cp', $classPath, 'App', $role)
        $proc = Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
        $started.Add([pscustomobject]@{ role = $role; processId = $proc.Id; startTicks = $proc.StartTime.ToUniversalTime().Ticks })
        $started | ConvertTo-Json | Set-Content -LiteralPath $manifestPath -Encoding utf8
    }

    foreach ($entry in $started) {
        $marker = if ($entry.role -eq 'web') { 'WEB http://127.0.0.1:8080' } else { "READY $($entry.role) queue=" }
        Wait-Ready (Get-Process -Id $entry.processId) (Join-Path $PSScriptRoot "logs/$($entry.role).log") $marker $entry.role
    }
    if (-not (Test-TcpPort 8080)) { throw 'Web process reported ready, but port 8080 is not accepting connections.' }
    Write-Host ''
    Write-Host 'Registration web: http://127.0.0.1:8080'
    Write-Host 'RabbitMQ manager: http://127.0.0.1:15672 (guest / guest)'
    Write-Host 'Logs: logs/*.log'
    Write-Host 'Stop all local services with: .\stop-local.ps1'
} catch {
    Write-Error $_
    & (Join-Path $PSScriptRoot 'stop-local.ps1')
    exit 1
}
