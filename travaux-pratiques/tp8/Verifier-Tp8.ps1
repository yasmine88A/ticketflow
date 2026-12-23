[CmdletBinding()]
param([string]$JavaHome = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$compose = Join-Path $PSScriptRoot 'compose.yml'
$runId = [Guid]::NewGuid().ToString('N')
$project = "ticketflow-tp8-$runId"
$issuer = 'http://localhost:28180/realms/ticketflow'
$discovery = "$issuer/.well-known/openid-configuration"
$serviceUrl = 'http://localhost:28082'
$catalogue = "$serviceUrl/api/events"
$jar = Join-Path $repo 'services/event-service/target/event-service-0.0.1-SNAPSHOT.jar'
$java = if ($JavaHome) { Join-Path $JavaHome 'bin/java.exe' } else { (Get-Command java.exe).Source }
$lab = Join-Path ([IO.Path]::GetTempPath()) $project
$realmFile = Join-Path $lab 'realm.json'
$serviceProperties = Join-Path $lab 'event-service.properties'
$bootLog = Join-Path $lab 'event.log'
$bootErrorLog = Join-Path $lab 'event.err.log'
$oldRealmFile = $env:TP8_REALM_FILE
$oldConsolePassword = $env:TP8_CONSOLE_PASSWORD
$composeAttempted = $false
$eventProcess = $null

function Wait-Tp8Http([string]$Url, [int]$TimeoutSeconds, [Diagnostics.Process]$Process) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    do {
        if ($Process -and $Process.HasExited) { throw "Le processus Event s’est arrêté ($($Process.ExitCode))." }
        try {
            return Invoke-RestMethod -Uri $Url -TimeoutSec 3 -ErrorAction Stop
        } catch {
            Start-Sleep -Seconds 2
        }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Service indisponible sur $Url."
}

function Read-Tp8Claims([string]$Token) {
    $payload = $Token.Split('.')[1].Replace('-', '+').Replace('_', '/')
    $payload = $payload.PadRight([int]([Math]::Ceiling($payload.Length / 4.0) * 4), '=')
    [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($payload)) | ConvertFrom-Json
}

function Assert-Tp8Status([string]$Label, [string]$Method, [int]$Expected, [string]$Token) {
    $request = @{ Uri = $catalogue; Method = $Method; TimeoutSec = 10; UseBasicParsing = $true; ErrorAction = 'Stop' }
    if ($Method -eq 'POST') {
        $request.ContentType = 'application/json'
        $request.Body = '{"name":"Concert test TP8"}'
    }
    if ($Token) { $request.Headers = @{ Authorization = "Bearer $Token" } }
    try {
        $status = [int](Invoke-WebRequest @request).StatusCode
    } catch {
        if (-not $_.Exception.Response) { throw "Connexion impossible pour $Label." }
        $status = [int]$_.Exception.Response.StatusCode
    }
    Write-Host "$Label -> HTTP $status"
    if ($status -ne $Expected) { throw "Code HTTP attendu pour $Label : $Expected." }
}

if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw 'Construisez event-service avant la recette.' }
if (Get-NetTCPConnection -State Listen -LocalPort 28180,28082 -ErrorAction SilentlyContinue) {
    throw 'Le laboratoire exige les ports locaux 28180 et 28082 libres.'
}

New-Item -ItemType Directory -Path $lab | Out-Null
try {
    $existing = Get-Content -LiteralPath (Join-Path $repo 'infra/keycloak/ticketflow-realm.json') -Raw | ConvertFrom-Json
    $web = $existing.clients | Where-Object clientId -eq 'ticketflow-web' | Select-Object -First 1
    if (-not $web) { throw 'Client Angular introuvable dans le realm existant.' }
    $web.clientId = 'web-frontend'
    $businessRoles = [ordered]@{ salma = 'CUSTOMER'; youssef = 'CUSTOMER'; karim = 'ORGANIZER'; amina = 'ADMIN' }
    $passwords = @{}
    $users = foreach ($username in $businessRoles.Keys) {
        $passwords[$username] = [Guid]::NewGuid().ToString('N')
        @{
            username = $username; enabled = $true; firstName = $username; lastName = 'TP8'
            email = "$username@example.test"; emailVerified = $true
            realmRoles = @($businessRoles[$username])
            credentials = @(@{ type = 'password'; value = $passwords[$username]; temporary = $false })
        }
    }
    $temporaryRealm = @{
        realm = $existing.realm; enabled = $true; registrationAllowed = $false
        accessTokenLifespan = $existing.accessTokenLifespan
        roles = @{ realm = @(@{ name = 'CUSTOMER' }, @{ name = 'ORGANIZER' }, @{ name = 'ADMIN' }) }
        clients = @($web, @{
            clientId = 'ticketflow-cli'; enabled = $true; protocol = 'openid-connect'
            publicClient = $true; standardFlowEnabled = $false; directAccessGrantsEnabled = $true
            defaultClientScopes = $web.defaultClientScopes; protocolMappers = $web.protocolMappers
        })
        users = @($users)
    }
    [IO.File]::WriteAllText($realmFile, (ConvertTo-Json -InputObject $temporaryRealm -Depth 20), [Text.UTF8Encoding]::new($false))
    $env:TP8_REALM_FILE = $realmFile.Replace('\','/')
    $env:TP8_CONSOLE_PASSWORD = [Guid]::NewGuid().ToString('N')
    $composeAttempted = $true
    docker compose -p $project -f $compose up -d
    if ($LASTEXITCODE -ne 0) { throw 'Le Keycloak du TP8 ne démarre pas.' }
    $metadata = Wait-Tp8Http $discovery 100
    if ($metadata.issuer -ne $issuer) { throw 'Émetteur Keycloak du laboratoire inattendu.' }
    Write-Host "Découverte OIDC $($metadata.issuer)"
    Write-Host "Clés publiques $($metadata.jwks_uri)"

    $applicationProperties = Join-Path $repo 'services/event-service/src/main/resources/application.properties'
    $properties = Get-Content -LiteralPath $applicationProperties | Where-Object { $_ -notmatch '^spring\.config\.import=' }
    [IO.File]::WriteAllLines($serviceProperties, [string[]]$properties)
    $serviceConfigUri = ([Uri]::new($serviceProperties)).AbsoluteUri
    $eventArgs = @(
        '-Xms64m', '-Xmx256m', '-jar', ('"' + $jar + '"'),
        "--spring.config.location=$serviceConfigUri",
        '--server.address=127.0.0.1', '--server.port=28082',
        '--spring.cloud.config.enabled=false', '--spring.cloud.discovery.enabled=false', '--eureka.client.enabled=false',
        '--spring.datasource.url=jdbc:h2:mem:tp8events', '--spring.datasource.username=sa',
        '--spring.jpa.hibernate.ddl-auto=validate', '--ticketflow.demo.seed=false',
        '--ticketflow.security.tp8-organizer-create=true',
        "--ticketflow.security.issuer=$issuer", "--ticketflow.security.jwk-set-uri=$($metadata.jwks_uri)"
    )
    $eventProcess = Start-Process -FilePath $java -ArgumentList $eventArgs -WindowStyle Hidden -PassThru `
        -WorkingDirectory $lab -RedirectStandardOutput $bootLog -RedirectStandardError $bootErrorLog
    Wait-Tp8Http "$serviceUrl/actuator/health" 100 $eventProcess | Out-Null

    $tokens = @{}
    $subjects = @()
    foreach ($username in $businessRoles.Keys) {
        try {
            $issued = Invoke-RestMethod -Uri $metadata.token_endpoint -Method Post -TimeoutSec 10 `
                -ContentType 'application/x-www-form-urlencoded' -Body @{
                    grant_type = 'password'; client_id = 'ticketflow-cli'; username = $username; password = $passwords[$username]
                }
        } catch {
            throw "Émission du jeton impossible pour $username."
        }
        $tokens[$username] = $issued.access_token
        $claims = Read-Tp8Claims $issued.access_token
        $business = @($claims.realm_access.roles | Where-Object { $_ -in $businessRoles.Values })
        $lifetime = $claims.exp - $claims.iat
        if ($claims.iss -ne $issuer -or $claims.preferred_username -ne $username -or
            -not $claims.sub -or 'ticketflow-api' -notin $claims.aud -or
            $business.Count -ne 1 -or $business[0] -ne $businessRoles[$username] -or $lifetime -ne 300) {
            throw "Claims inattendus pour $username."
        }
        $subjects += $claims.sub
        Write-Host "$username -> $($business[0]), exp - iat = $lifetime s"
    }
    if (@($subjects | Sort-Object -Unique).Count -ne $businessRoles.Count) { throw 'Sujets OIDC dupliqués.' }
    Assert-Tp8Status '1 GET anonyme' GET 200
    Assert-Tp8Status '2 POST anonyme' POST 401
    Assert-Tp8Status '3 POST Salma' POST 403 $tokens.salma
    Assert-Tp8Status '4 POST Karim' POST 201 $tokens.karim
    Assert-Tp8Status '5 POST Amina' POST 201 $tokens.amina
    Write-Host 'Cinq appels HTTP validés avec le serveur local.'
} catch {
    if (Test-Path -LiteralPath $bootLog) { Get-Content -LiteralPath $bootLog -Tail 15 | Write-Host }
    if (Test-Path -LiteralPath $bootErrorLog) { Get-Content -LiteralPath $bootErrorLog -Tail 8 | Write-Host }
    throw
} finally {
    if ($eventProcess -and -not $eventProcess.HasExited) {
        Stop-Process -InputObject $eventProcess
        Wait-Process -InputObject $eventProcess -Timeout 10 -ErrorAction SilentlyContinue
    }
    if ($composeAttempted) {
        docker compose -p $project -f $compose down --volumes
        if ($LASTEXITCODE -ne 0) { Write-Warning "Nettoyage incomplet du projet isolé $project." }
    }
    $env:TP8_REALM_FILE = $oldRealmFile
    $env:TP8_CONSOLE_PASSWORD = $oldConsolePassword
    foreach ($file in $realmFile, $serviceProperties, $bootLog, $bootErrorLog) {
        if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file }
    }
    Remove-Item -LiteralPath $lab -ErrorAction SilentlyContinue
}
