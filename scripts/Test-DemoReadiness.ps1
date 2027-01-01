[CmdletBinding()]
param([switch]$Assistant, [switch]$Notifications, [string]$KafkaProject = 'ticketflow-kafka')
$projectRoot = Split-Path $PSScriptRoot -Parent
$checks = [ordered]@{
    'Keycloak' = 'http://localhost:8180/realms/ticketflow/.well-known/openid-configuration'
    'Configuration' = 'http://localhost:8888/actuator/health'
    'Discovery' = 'http://localhost:8761/actuator/health'
    'Clients' = 'http://localhost:8081/actuator/health'
    'Événements' = 'http://localhost:8082/actuator/health'
    'Réservations' = 'http://localhost:8083/actuator/health'
    'Paiement' = 'http://localhost:8084/actuator/health'
    'Billets' = 'http://localhost:8085/actuator/health'
    'Gateway' = 'http://localhost:8080/actuator/health'
    'Catalogue via Gateway' = 'http://localhost:8080/api/v1/events?size=1'
    'Angular' = 'http://localhost:4200/'
}
if ($Notifications) { $checks['Notifications'] = 'http://localhost:8086/actuator/health' }
if ($Assistant) {
    $checks['MCP'] = 'http://127.0.0.1:8087/actuator/health'
    $checks['Assistant'] = 'http://127.0.0.1:8088/actuator/health'
    $checks['Catalogue via MCP'] = 'http://localhost:8080/api/v1/assistant/events'
}
$results = foreach ($name in $checks.Keys) {
    try {
        $response = Invoke-WebRequest -Uri $checks[$name] -TimeoutSec 5 -UseBasicParsing -ErrorAction Stop
        $ready = $response.StatusCode -eq 200
    } catch { $ready = $false }
    [pscustomobject]@{ Composant = $name; Prêt = $ready }
}
if ($Notifications) {
    $compose = Join-Path $projectRoot 'infra\compose.kafka.yml'
    $topics = & docker compose -p $KafkaProject -f $compose exec -T kafka /opt/kafka/bin/kafka-topics.sh `
        --bootstrap-server kafka:9092 --list 2>$null
    $ready = $LASTEXITCODE -eq 0 -and $topics -contains 'ticketflow.booking.confirmed.v1' -and `
        $topics -contains 'ticketflow.booking.confirmed.v1.DLT'
    $results += [pscustomobject]@{ Composant = 'Kafka et topics'; Prêt = $ready }
}
$results | Format-Table -AutoSize
if ($results | Where-Object { -not $_.Prêt }) { throw 'Des composants sont indisponibles. Consultez les journaux dans .local-run.' }
