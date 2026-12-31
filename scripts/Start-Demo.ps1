[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$SeedDemo,
    [switch]$Notifications,
    [switch]$Assistant,
    [switch]$TelegramDemo,
    [string]$DataDirectory,
    [string]$HoldDuration = 'PT10M',
    [string]$JavaHome = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
if ($TelegramDemo) { $Assistant = $true }
$projectRoot = Split-Path $PSScriptRoot -Parent
Set-Location -LiteralPath $projectRoot
if (-not $JavaHome) {
    $candidate = 'C:\Program Files\Java\jdk-21.0.10'
    if (Test-Path -LiteralPath "$candidate\bin\java.exe") { $JavaHome = $candidate }
}
if (-not $JavaHome -or -not (Test-Path -LiteralPath "$JavaHome\bin\java.exe")) {
    throw 'Définissez JAVA_HOME vers un JDK 21, ou passez -JavaHome.'
}
$env:JAVA_HOME = $JavaHome
$env:PATH = "$JavaHome\bin;$env:PATH"
$java = Join-Path $JavaHome 'bin\java.exe'
if (-not (Test-Path -LiteralPath 'frontend\node_modules')) {
    Push-Location frontend
    try { npm.cmd ci --no-fund --no-audit; if ($LASTEXITCODE -ne 0) { throw 'npm ci a échoué.' } }
    finally { Pop-Location }
}
if (-not $SkipBuild) {
    mvn.cmd -B -ntp '-Dmaven.jar.forceCreation=true' verify
    if ($LASTEXITCODE -ne 0) { throw 'La vérification Maven a échoué.' }
    Push-Location frontend
    try { npm.cmd run build; if ($LASTEXITCODE -ne 0) { throw 'Le build Angular a échoué.' } }
    finally { Pop-Location }
}
$ports = @(4200,8080,8081,8082,8083,8084,8085,8761,8888)
if ($Notifications) { $ports += 8086 }
if ($Assistant) { $ports += @(8087,8088) }
foreach ($port in $ports) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        throw "Le port $port est occupé. Arrêtez le service concerné avant de lancer cette pile."
    }
}
$runDir = Join-Path $projectRoot '.local-run'
$dataDir = if ($DataDirectory) { $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($DataDirectory) } else { Join-Path $projectRoot '.local-data' }
New-Item -ItemType Directory -Path $runDir,$dataDir -Force | Out-Null
$env:TICKETFLOW_DATA_DIR = $dataDir.Replace('\','/')
$env:TICKETFLOW_CONFIG_DIR = 'file:' + (Join-Path $projectRoot 'infra\config-local').Replace('\','/')
$inventoryToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir
$paymentToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Payment
$ticketToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Ticket
$reportToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Report
$bookingArgs = @("--ticketflow.booking.hold-duration=$HoldDuration")
$notificationToken = $null
$telegramBookingToken = $null
$telegramWebhookToken = $null
if ($TelegramDemo) {
    $telegramBookingToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel TelegramBooking
    $telegramWebhookToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel TelegramWebhook
}
if ($Notifications) {
    $notificationToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Notification
    $bookingArgs += '--ticketflow.kafka.enabled=true'
    if (-not $env:TICKETFLOW_KAFKA_BOOTSTRAP_SERVERS) {
        $bookingArgs += '--spring.kafka.bootstrap-servers=localhost:29092'
    }
}
docker compose -f infra/compose.keycloak.yml up -d --wait
if ($LASTEXITCODE -ne 0) { throw 'Keycloak ne démarre pas. Vérifiez Docker Desktop.' }

function Wait-Http([string]$Url, [int]$Seconds = 180) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    do {
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($response.StatusCode -eq 200) { return }
        } catch {}
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "Service indisponible : $Url. Consultez .local-run/*.log."
}
function Start-ServiceJar([string]$Name, [string]$Jar, [string[]]$ExtraArgs = @(), [hashtable]$Credentials = @{}) {
    $jarPath = Join-Path $projectRoot $Jar
    if (-not (Test-Path -LiteralPath $jarPath)) { throw "Jar absent : $jarPath. Relancez sans -SkipBuild." }
    $arguments = @('-Xms64m','-Xmx256m','-jar',('"' + $jarPath + '"')) + $ExtraArgs
    $previous = @{}
    $tokenNames = @('TICKETFLOW_INVENTORY_TOKEN','TICKETFLOW_PAYMENT_TOKEN','TICKETFLOW_TICKET_TOKEN','TICKETFLOW_REPORT_TOKEN','TICKETFLOW_NOTIFICATION_TOKEN','TICKETFLOW_MCP_TOKEN','TICKETFLOW_MCPPERSONAL_TOKEN','TICKETFLOW_LLM_API_KEY','TICKETFLOW_TELEGRAMBOOKING_TOKEN','TICKETFLOW_TELEGRAMWEBHOOK_TOKEN')
    try {
        foreach ($key in $tokenNames) {
            $previous[$key] = [Environment]::GetEnvironmentVariable($key)
            [Environment]::SetEnvironmentVariable($key, $Credentials[$key])
        }
        $process = Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runDir\$Name.log" -RedirectStandardError "$runDir\$Name.err.log"
    } finally {
        foreach ($key in $tokenNames) { [Environment]::SetEnvironmentVariable($key, $previous[$key]) }
    }
    $process.Id | Set-Content -LiteralPath "$runDir\$Name.pid"
    Write-Host "$Name démarré (PID $($process.Id))."
}
Wait-Http 'http://localhost:8180/realms/ticketflow/.well-known/openid-configuration'
Start-ServiceJar 'config-server' 'services\config-server\target\config-server-0.0.1-SNAPSHOT.jar' @('--spring.profiles.active=native,demo')
Wait-Http 'http://localhost:8888/actuator/health'
Start-ServiceJar 'discovery-server' 'services\discovery-server\target\discovery-server-0.0.1-SNAPSHOT.jar'
Wait-Http 'http://localhost:8761/'
Start-ServiceJar 'customer-service' 'services\customer-service\target\customer-service-0.0.1-SNAPSHOT.jar'
Wait-Http 'http://localhost:8081/actuator/health'
$eventArgs = @()
if ($SeedDemo) { $eventArgs += '--ticketflow.demo.seed=true' }
Start-ServiceJar 'event-service' 'services\event-service\target\event-service-0.0.1-SNAPSHOT.jar' $eventArgs @{
    TICKETFLOW_INVENTORY_TOKEN=$inventoryToken
    TICKETFLOW_REPORT_TOKEN=$reportToken
    TICKETFLOW_NOTIFICATION_TOKEN=$notificationToken
}
Wait-Http 'http://localhost:8082/actuator/health'
Start-ServiceJar 'ticket-service' 'services\ticket-service\target\ticket-service-0.0.1-SNAPSHOT.jar' @() @{TICKETFLOW_TICKET_TOKEN=$ticketToken}
Wait-Http 'http://localhost:8085/actuator/health'
Start-ServiceJar 'booking-service' 'services\booking-service\target\booking-service-0.0.1-SNAPSHOT.jar' $bookingArgs @{
    TICKETFLOW_INVENTORY_TOKEN=$inventoryToken
    TICKETFLOW_PAYMENT_TOKEN=$paymentToken
    TICKETFLOW_TICKET_TOKEN=$ticketToken
    TICKETFLOW_REPORT_TOKEN=$reportToken
    TICKETFLOW_NOTIFICATION_TOKEN=$notificationToken
    TICKETFLOW_TELEGRAMBOOKING_TOKEN=$telegramBookingToken
}
Wait-Http 'http://localhost:8083/actuator/health'
Start-ServiceJar 'payment-service' 'services\payment-service\target\payment-service-0.0.1-SNAPSHOT.jar' @('--spring.profiles.active=demo') @{TICKETFLOW_PAYMENT_TOKEN=$paymentToken}
Wait-Http 'http://localhost:8084/actuator/health'
if ($Notifications) {
    $outageFile = $env:TICKETFLOW_DATA_DIR + '/notification-channel.offline'
    Start-ServiceJar 'notification-service' 'services\notification-service\target\notification-service-0.0.1-SNAPSHOT.jar' @(
        '--spring.profiles.active=demo',
        ('"--ticketflow.notification.demo-outage-file=' + $outageFile + '"')
    ) @{TICKETFLOW_NOTIFICATION_TOKEN=$notificationToken}
    Wait-Http 'http://localhost:8086/actuator/health'
}
if ($Assistant) {
    $mcpToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel Mcp
    $mcpArgs = @()
    $mcpPersonalToken = $null
    if ($TelegramDemo) {
        $mcpPersonalToken = & "$PSScriptRoot\Get-InventoryCredential.ps1" -DataDirectory $dataDir -Channel McpPersonal
        $mcpArgs += '--ticketflow.mcp.personal-enabled=true'
    }
    Start-ServiceJar 'mcp-tool-server' 'services\mcp-tool-server\target\mcp-tool-server-0.0.1-SNAPSHOT.jar' $mcpArgs @{
        TICKETFLOW_MCP_TOKEN=$mcpToken
        TICKETFLOW_MCPPERSONAL_TOKEN=$mcpPersonalToken
        TICKETFLOW_TELEGRAMBOOKING_TOKEN=$telegramBookingToken
    }
    Wait-Http 'http://127.0.0.1:8087/actuator/health'
    $assistantArgs = @()
    if ($TelegramDemo) { $assistantArgs += @('--ticketflow.telegram.enabled=true','--ticketflow.telegram.demo=true') }
    Start-ServiceJar 'assistant-service' 'services\assistant-service\target\assistant-service-0.0.1-SNAPSHOT.jar' $assistantArgs @{
        TICKETFLOW_MCP_TOKEN=$mcpToken
        TICKETFLOW_LLM_API_KEY=$env:TICKETFLOW_LLM_API_KEY
        TICKETFLOW_MCPPERSONAL_TOKEN=$mcpPersonalToken
        TICKETFLOW_TELEGRAMWEBHOOK_TOKEN=$telegramWebhookToken
    }
    Wait-Http 'http://127.0.0.1:8088/actuator/health'
}
Start-ServiceJar 'gateway' 'services\gateway\target\api-gateway-0.0.1-SNAPSHOT.jar'
Wait-Http 'http://localhost:8080/actuator/health'
Wait-Http 'http://localhost:8080/api/v1/events'
$node = (Get-Command node.exe).Source
$angularCli = Join-Path $projectRoot 'frontend\node_modules\@angular\cli\bin\ng.js'
$frontendProcess = Start-Process -FilePath $node -ArgumentList @(('"' + $angularCli + '"'),'serve','--host','localhost','--port','4200') -WorkingDirectory "$projectRoot\frontend" -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runDir\frontend.log" -RedirectStandardError "$runDir\frontend.err.log"
$frontendProcess.Id | Set-Content -LiteralPath "$runDir\frontend.pid"
Wait-Http 'http://localhost:4200'
Write-Host 'TicketFlow est prêt : http://localhost:4200'
Write-Host 'Les processus continuent en arrière-plan. Arrêt : .\scripts\Stop-Demo.ps1'
