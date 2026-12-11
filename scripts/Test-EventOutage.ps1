# Integration check on the local demo stack. Both services keep their persistent data.
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$runDir = Join-Path $projectRoot '.local-run'
$dataDir = Join-Path $projectRoot '.local-data'
if (-not $env:TICKETFLOW_TEST_TOKEN) { throw 'TICKETFLOW_TEST_TOKEN est obligatoire.' }
$env:TICKETFLOW_DATA_DIR = $dataDir.Replace('\','/')
$env:TICKETFLOW_INVENTORY_TOKEN = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir
$env:TICKETFLOW_REPORT_TOKEN = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Report

function Find-DemoProcess([string]$Name) {
    $processId = [int](Get-Content -LiteralPath "$runDir\$Name.pid")
    $process = Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
    if (-not $process -or -not $process.CommandLine.Contains($projectRoot) -or
        -not $process.CommandLine.Contains("$Name-0.0.1-SNAPSHOT.jar")) {
        throw "Le processus $Name ne correspond pas à cette pile locale."
    }
    $process
}

function Restart-DemoProcess([string]$Name, [string]$Java, [string[]]$ExtraArgs) {
    $jar = Join-Path $projectRoot "services\$Name\target\$Name-0.0.1-SNAPSHOT.jar"
    $arguments = @('-Xms64m','-Xmx256m','-jar',('"' + $jar + '"')) + $ExtraArgs
    if ($Name -eq 'booking-service') {
        $env:TICKETFLOW_PAYMENT_TOKEN = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Payment
        $env:TICKETFLOW_TICKET_TOKEN = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Ticket
    }
    try {
        $process = Start-Process -FilePath $Java -ArgumentList $arguments -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runDir\$Name.log" -RedirectStandardError "$runDir\$Name.err.log"
    } finally {
        $env:TICKETFLOW_PAYMENT_TOKEN = $null
        $env:TICKETFLOW_TICKET_TOKEN = $null
    }
    $process.Id | Set-Content -LiteralPath "$runDir\$Name.pid"
}

function Wait-Health([int]$Port) {
    for ($iteration=0; $iteration -lt 45; $iteration++) {
        try {
            $health = Invoke-RestMethod "http://localhost:$Port/actuator/health" -TimeoutSec 3
            if ($health.status -eq 'UP') { return }
        } catch {}
        Start-Sleep -Seconds 2
    }
    throw "Le service sur le port $Port ne redémarre pas."
}

$headers = @{ Authorization = $env:TICKETFLOW_TEST_TOKEN; 'Idempotency-Key' = [guid]::NewGuid().ToString() }
$catalogueBefore = Invoke-RestMethod 'http://localhost:8080/api/v1/events' -TimeoutSec 10
$event = $catalogueBefore | Where-Object { $_.availability -eq 'AVAILABLE' } | Select-Object -First 1
if (-not $event) { throw 'Aucun événement de démonstration réservable.' }
$tier = $event.tiers | Where-Object { $_.available -gt 0 } | Select-Object -First 1
$payload = @{ eventId = $event.id; tierId = $tier.id; quantity = 1 } | ConvertTo-Json -Compress
$eventProcess = Find-DemoProcess 'event-service'
$bookingProcess = Find-DemoProcess 'booking-service'
$bookingArgs = @()
if ($bookingProcess.CommandLine -match '(--ticketflow\.booking\.hold-duration=P[A-Z0-9.]+)') {
    $bookingArgs += $Matches[1]
}
$eventStopped = $false
$bookingStopped = $false
try {
    Stop-Process -Id $eventProcess.ProcessId
    $eventStopped = $true
    $response = Invoke-WebRequest 'http://localhost:8083/api/v1/bookings' -Method Post -Headers $headers -ContentType 'application/json' -Body $payload -TimeoutSec 20 -UseBasicParsing
    $pending = $response.Content | ConvertFrom-Json
    if ($response.StatusCode -ne 202 -or $pending.status -ne 'PENDING') {
        throw 'Une panne doit laisser une demande à vérifier.'
    }
    Stop-Process -Id $bookingProcess.ProcessId
    $bookingStopped = $true
    Restart-DemoProcess 'booking-service' $bookingProcess.ExecutablePath $bookingArgs
    $bookingStopped = $false
    Wait-Health 8083
    $bookingUrl = "http://localhost:8083/api/v1/bookings/$($pending.id)"
    $persisted = Invoke-RestMethod $bookingUrl -Headers $headers -TimeoutSec 10
    if ($persisted.status -ne 'PENDING') { throw 'Demande perdue au redémarrage de Booking Service.' }
} finally {
    if ($bookingStopped) { Restart-DemoProcess 'booking-service' $bookingProcess.ExecutablePath $bookingArgs }
    if ($eventStopped) { Restart-DemoProcess 'event-service' $eventProcess.ExecutablePath @('--ticketflow.demo.seed=true') }
}
Wait-Health 8082

$recovered = $null
for ($iteration=0; $iteration -lt 40; $iteration++) {
    $recovered = Invoke-RestMethod $bookingUrl -Headers $headers -TimeoutSec 10
    if ($recovered.status -ne 'PENDING') { break }
    Start-Sleep -Seconds 2
}
if ($recovered.status -ne 'TEMPORARY' -or $recovered.id -ne $pending.id) {
    throw 'Demande introuvable après la reprise automatique.'
}
$replay = Invoke-WebRequest 'http://localhost:8083/api/v1/bookings' -Method Post -Headers $headers -ContentType 'application/json' -Body $payload -TimeoutSec 10 -UseBasicParsing
if ($replay.StatusCode -ne 200 -or ($replay.Content | ConvertFrom-Json).id -ne $pending.id) {
    throw 'Le rejeu a changé la référence de la demande.'
}
$catalogueAfter = Invoke-RestMethod 'http://localhost:8080/api/v1/events' -TimeoutSec 10
if (@($catalogueAfter).Count -ne @($catalogueBefore).Count) { throw 'Le redémarrage a modifié ou dupliqué le catalogue.' }
Write-Output 'Panne réelle : HTTP 202, demande conservée après deux redémarrages, reprise automatique et rejeu sans doublon.'
