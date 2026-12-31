[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Stop','Start')][string]$Action,
    [string]$DataDirectory,
    [string]$JavaHome = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$runDir = Join-Path $projectRoot '.local-run'
$dataDir = if ($DataDirectory) {
    $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($DataDirectory)
} else { Join-Path $projectRoot '.local-data' }
$jar = Join-Path $projectRoot 'services\ticket-service\target\ticket-service-0.0.1-SNAPSHOT.jar'
$pidFile = Join-Path $runDir 'ticket-service.pid'
if ($Action -eq 'Stop') {
    $processId = [int](Get-Content -LiteralPath $pidFile)
    $process = Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
    if (-not $process -or -not $process.CommandLine -or $process.Name -ne 'java.exe' -or
        -not $process.CommandLine.Contains($jar)) {
        throw 'Le processus Ticket Service ne correspond pas à cette pile locale.'
    }
    Stop-Process -Id $processId
    for ($iteration=0; $iteration -lt 15; $iteration++) {
        if (-not (Get-NetTCPConnection -State Listen -LocalPort 8085 -OwningProcess $processId -ErrorAction SilentlyContinue)) {
            return
        }
        Start-Sleep -Seconds 1
    }
    throw "Le port Ticket Service n'a pas été libéré."
}

if (Get-NetTCPConnection -State Listen -LocalPort 8085 -ErrorAction SilentlyContinue) {
    throw 'Le port Ticket Service est déjà occupé.'
}
if (-not $JavaHome) { $JavaHome = 'C:\Program Files\Java\jdk-21.0.10' }
$java = Join-Path $JavaHome 'bin\java.exe'
if (-not (Test-Path -LiteralPath $java) -or -not (Test-Path -LiteralPath $jar)) {
    throw 'JDK 21 ou jar Ticket Service introuvable.'
}
$ticketToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Ticket
$launch = @{
    FilePath = $java
    ArgumentList = @('-Xms64m','-Xmx256m','-jar',('"' + $jar + '"'))
    WorkingDirectory = $projectRoot
    WindowStyle = 'Hidden'
    PassThru = $true
    RedirectStandardOutput = "$runDir\ticket-service-restart.log"
    RedirectStandardError = "$runDir\ticket-service-restart.err.log"
}
$environment = @{
    TICKETFLOW_DATA_DIR = $dataDir.Replace('\','/')
    TICKETFLOW_TICKET_TOKEN = $ticketToken
    TICKETFLOW_INVENTORY_TOKEN = $null
    TICKETFLOW_PAYMENT_TOKEN = $null
}
$previous = @{}
try {
    foreach ($key in $environment.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key)
        [Environment]::SetEnvironmentVariable($key, $environment[$key])
    }
    $process = Start-Process @launch
} finally {
    foreach ($key in $previous.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key]) }
}
$process.Id | Set-Content -LiteralPath $pidFile
for ($iteration=0; $iteration -lt 45; $iteration++) {
    try {
        $health = Invoke-RestMethod 'http://localhost:8085/actuator/health' -TimeoutSec 3
        if ($health.status -eq 'UP') { return }
    } catch {}
    Start-Sleep -Seconds 2
}
throw 'Ticket Service ne redémarre pas. Consultez .local-run/ticket-service-restart.log.'
