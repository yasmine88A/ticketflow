[CmdletBinding()]
param([switch]$Nettoyer)

$ErrorActionPreference = 'Stop'
$compose = Join-Path $PSScriptRoot 'compose.yml'
$broker = 'kafka:9092'
$image = 'apache/kafka:4.0.0'
$topics = @('ticketflow.payment.succeeded','ticketflow.payment.failed','ticketflow.booking.cancelled','ticketflow.booking.status')

function Invoke-LabKafka([string]$Tool, [string[]]$Options) {
    $output = docker compose -f $compose exec -T kafka "/opt/kafka/bin/kafka-$Tool.sh" --bootstrap-server $broker @Options
    if ($LASTEXITCODE -ne 0) { throw "Commande Kafka en echec : $Tool" }
    $output
}

'=== 6. Reseau et listeners ==='
docker run --rm --network ticketflow-tp6_default --entrypoint /opt/kafka/bin/kafka-topics.sh $image --bootstrap-server $broker --list
if ($LASTEXITCODE -ne 0) { throw 'Listener Docker indisponible.' }
if (-not (Test-NetConnection -ComputerName 127.0.0.1 -Port 19092 -InformationLevel Quiet)) {
    throw 'Port Windows 19092 indisponible.'
}
'Connexion TCP Windows a 127.0.0.1:19092 verifiee.'

# Bootstrap TCP atteint sur kafka:19092, mais le leader annonce localhost:19092.
# Le producteur doit ensuite joindre le leader pour ecrire.
$previousPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $networkError = 'tp6-wrong-listener' | docker run --rm -i --network ticketflow-tp6_default --entrypoint /opt/kafka/bin/kafka-console-producer.sh $image --bootstrap-server kafka:19092 --topic ticketflow.payment.failed --sync --producer-property max.block.ms=6000 --producer-property request.timeout.ms=3000 --producer-property delivery.timeout.ms=8000 2>&1
} finally {
    $ErrorActionPreference = $previousPreference
}
$diagnostics = @($networkError | ForEach-Object { $_.ToString() } | Select-String -Pattern 'localhost.*19092|TimeoutException|timed out')
if (-not ($diagnostics -match 'localhost.*19092') -or -not ($diagnostics -match 'TimeoutException|timed out')) {
    throw 'La connexion incorrecte ne montre pas le delai attendu sur le listener annonce.'
}
$diagnostics | Where-Object Line -Match 'localhost.*19092' | Select-Object -First 1 -ExpandProperty Line
$diagnostics | Where-Object Line -Match 'TimeoutException|timed out' | Select-Object -First 1 -ExpandProperty Line
$failedOffsets = Invoke-LabKafka 'get-offsets' @('--topic','ticketflow.payment.failed')
if (@($failedOffsets -match ':0$').Count -ne 3) { throw 'Le producteur negatif a modifie le topic.' }

'=== Persistance au stop/start ==='
$before = @(Invoke-LabKafka 'get-offsets' @('--topic','ticketflow.payment.succeeded') | Sort-Object)
docker compose -f $compose stop
if ($LASTEXITCODE -ne 0) { throw 'Arret du broker en echec.' }
docker compose -f $compose start
if ($LASTEXITCODE -ne 0) { throw 'Redemarrage du broker en echec.' }
$container = docker compose -f $compose ps -q kafka
$deadline = (Get-Date).AddSeconds(120)
do {
    $status = docker inspect --format '{{.State.Health.Status}}' $container
    if ($status -eq 'healthy') { break }
    Start-Sleep -Seconds 2
} while ((Get-Date) -lt $deadline)
if ($status -ne 'healthy') { throw 'Broker indisponible apres redemarrage.' }
$after = @(Invoke-LabKafka 'get-offsets' @('--topic','ticketflow.payment.succeeded') | Sort-Object)
if ($before.Count -ne 3 -or (Compare-Object $before $after)) {
    throw 'Les offsets ont change apres redemarrage.'
}
$after

if ($Nettoyer) {
    foreach ($topic in $topics) {
        Invoke-LabKafka 'topics' @('--delete','--topic',$topic)
    }
    for ($attempt=0; $attempt -lt 12; $attempt++) {
        $remaining = @(Invoke-LabKafka 'topics' @('--list') | Where-Object { $_ -in $topics })
        if ($remaining.Count -eq 0) { break }
        Start-Sleep -Seconds 2
    }
    if ($remaining.Count) { throw 'Des topics du TP restent visibles.' }
    'Les quatre topics du TP ont ete supprimes.'
}

docker compose -f $compose stop
if ($LASTEXITCODE -ne 0) { throw 'Arret final du broker en echec.' }
