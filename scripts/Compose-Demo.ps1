[CmdletBinding()]
param(
    [ValidateSet('Start','Stop','Status','Migrations','SeedAccounts','Backup')][string]$Action = 'Start',
    [switch]$SkipBuild,
    [switch]$MailTest,
    [switch]$VerifyEmail,
    [switch]$TelegramTls,
    [ValidateRange(1024,65535)][int]$WebPort = 14200,
    [ValidateRange(1024,65535)][int]$IdentityPort = 18180
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location -LiteralPath $root
$lab = Join-Path $root '.local-run\compose-rendu'
$credentials = Join-Path $lab 'runtime.env'
$build = Join-Path $lab 'build'
$env:TF_WEB_PORT = [string]$WebPort
$env:TF_IDENTITY_PORT = [string]$IdentityPort
$compose = @('compose','--env-file',$credentials,'-f','infra/compose.rendu.yml')
if ($MailTest) { $compose += @('-f','infra/compose.mail-test.yml') }
if ($TelegramTls) { $compose += @('-f','infra/compose.telegram-tls.yml') }
if ($VerifyEmail -and !$MailTest) { throw 'La verification des adresses de recette requiert -MailTest.' }

function Invoke-Compose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) { throw 'La commande Docker Compose a échoué.' }
}

function Initialize-DemoAccounts {
    $password = ((Get-Content -LiteralPath $credentials | Where-Object { $_ -like 'TF_KC_ADMIN=*' }) -split '=',2)[1]
    $issuer = "http://localhost:$IdentityPort"
    $realmUrl = "$issuer/admin/realms/ticketflow"
    $login = Invoke-RestMethod "$issuer/realms/master/protocol/openid-connect/token" -Method Post `
        -ContentType 'application/x-www-form-urlencoded' -Body @{
            grant_type='password'; client_id='admin-cli'; username='admin-demo'; password=$password
        } -TimeoutSec 15
    $headers = @{ Authorization = "Bearer $($login.access_token)" }
    $fixture = Get-Content 'infra/keycloak/ticketflow-realm.json' -Raw | ConvertFrom-Json
    if ($Action -eq 'Start' -or $VerifyEmail) {
        $settings = Invoke-RestMethod $realmUrl -Headers $headers
        $changes = @{}
        foreach ($option in 'adminEventsEnabled','adminEventsDetailsEnabled','internationalizationEnabled','defaultLocale') {
            if ($settings.$option -cne $fixture.$option) { $changes[$option] = $fixture.$option }
        }
        if (@($settings.supportedLocales | Where-Object { $_ -in @('fr','en') }).Count -ne 2) {
            $changes.supportedLocales = @($settings.supportedLocales | Where-Object { $_ }) + @('fr','en') | Sort-Object -Unique
        }
        if ($VerifyEmail) {
            if ($settings.smtpServer.host -and $settings.smtpServer.host -ne 'mailpit') {
                throw 'Le realm de recette a deja une configuration SMTP distincte de Mailpit.'
            }
            if (!$settings.verifyEmail -or $settings.smtpServer.host -ne 'mailpit') {
                $changes.verifyEmail = $true
                $changes.smtpServer = @{host='mailpit'; port='1025'; from='identite@example.test'; fromDisplayName='TicketFlow'; auth='false'; starttls='false'}
            }
        } elseif ($settings.smtpServer.host -eq 'mailpit') {
            $changes.verifyEmail = $false
            $changes.smtpServer = @{}
        }
        if ($changes.Count) {
            Invoke-RestMethod $realmUrl -Method Put -Headers $headers -ContentType 'application/json' `
                -Body (ConvertTo-Json $changes -Depth 5 -Compress) | Out-Null
        }
    }
    foreach ($name in 'organisateur-demo','support-demo') {
        $account = $fixture.users | Where-Object username -EQ $name
        if (!$account) { continue }
        $roleName = $account.realmRoles[0]
        try {
            $role = Invoke-RestMethod "$realmUrl/roles/$roleName" -Headers $headers
        } catch {
            if ([int]$_.Exception.Response.StatusCode -ne 404) { throw }
            $roleBody = ConvertTo-Json @{name=$roleName} -Compress
            try {
                Invoke-RestMethod "$realmUrl/roles" -Method Post -Headers $headers -ContentType 'application/json' -Body $roleBody | Out-Null
            } catch {
                if ([int]$_.Exception.Response.StatusCode -ne 409) { throw }
            }
            $role = Invoke-RestMethod "$realmUrl/roles/$roleName" -Headers $headers
        }
        $lookup = "$realmUrl/users?username=$name&exact=true"
        $matches = Invoke-RestMethod $lookup -Headers $headers
        $users = @($matches | Where-Object username -CEQ $name)
        if (!$users.Count) {
            $body = [Text.Encoding]::UTF8.GetBytes(($account | ConvertTo-Json -Depth 8 -Compress))
            Invoke-RestMethod "$realmUrl/users" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $body | Out-Null
            $matches = Invoke-RestMethod $lookup -Headers $headers
            $users = @($matches | Where-Object username -CEQ $name)
        }
        if ($users.Count -ne 1 -or $users[0].email -cne $account.email) {
            throw 'Un compte de recette a une identité inattendue.'
        }
        $mappings = "$realmUrl/users/$($users[0].id)/role-mappings/realm"
        $body = ConvertTo-Json -InputObject @(@{id=$role.id; name=$roleName}) -Compress
        Invoke-RestMethod $mappings -Method Post -Headers $headers -ContentType 'application/json' -Body $body | Out-Null
        $currentRoles = Invoke-RestMethod $mappings -Headers $headers
        $defaults = $currentRoles | Where-Object name -CEQ 'default-roles-ticketflow'
        if ($defaults) {
            $body = ConvertTo-Json -InputObject @(@{id=$defaults.id; name=$defaults.name}) -Compress
            Invoke-RestMethod $mappings -Method Delete -Headers $headers -ContentType 'application/json' -Body $body | Out-Null
        }
    }
}

if ($Action -eq 'Stop') { Invoke-Compose stop; return }
if ($Action -eq 'Status') { Invoke-Compose ps; return }
if ($Action -eq 'SeedAccounts') { Initialize-DemoAccounts; return }
if ($Action -eq 'Backup') {
    $id = Get-Date -Format 'yyyyMMdd-HHmmss'
    $destination = Join-Path $lab ('backup-' + $id)
    New-Item -ItemType Directory -Path $destination | Out-Null
    foreach ($db in 'identity','customer','event','booking','payment','ticket','notification','assistant') {
        $file = "/tmp/ticketflow-$id-$db.dump"
        Invoke-Compose exec -T postgres pg_dump -U postgres -Fc -d $db -f $file
        Invoke-Compose exec -T postgres pg_restore --list $file | Out-Null
        Invoke-Compose cp ('postgres:' + $file) (Join-Path $destination ($db + '.dump'))
    }
    Write-Output "Sauvegardes locales · $destination"
    return
}
if ($Action -eq 'Migrations') {
    $migrationQuery = 'select version, description, success from flyway_schema_history order by installed_rank'
    foreach ($db in 'customer','event','booking','payment','ticket','notification','assistant') {
        Write-Output $db
        Invoke-Compose exec -T postgres psql -v ON_ERROR_STOP=1 -U postgres -d $db -c $migrationQuery
    }
    $rolesQuery = "select has_database_privilege('booking','ticket','CONNECT') as booking_can_connect_to_ticket"
    Invoke-Compose exec -T postgres psql -v ON_ERROR_STOP=1 -U postgres -d postgres -c $rolesQuery
    return
}
if ($WebPort -eq $IdentityPort) { throw 'Les ports web et Keycloak doivent être distincts.' }

New-Item -ItemType Directory -Path $lab,$build,(Join-Path $build 'jars'),(Join-Path $build 'browser') -Force | Out-Null
$names = 'PG_ROOT','PG_IDENTITY','PG_CUSTOMER','PG_EVENT','PG_BOOKING','PG_PAYMENT','PG_TICKET',
    'PG_NOTIFICATION','PG_ASSISTANT','KC_ADMIN','INVENTORY','PAYMENT','TICKET','REPORT','NOTIFICATION',
    'MCP','MCPPERSONAL','TELEGRAMBOOKING','TELEGRAMWEBHOOK'
$settings = @(if (Test-Path -LiteralPath $credentials) { [IO.File]::ReadAllLines($credentials) })
$configured = @($settings | ForEach-Object { ($_ -split '=',2)[0] })
$missing = @($names | Where-Object { "TF_$_" -notin $configured })
if ($missing.Count) {
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $settings += foreach ($name in $missing) {
            $bytes = New-Object byte[] 32
            $generator.GetBytes($bytes)
            ('TF_' + $name + '=' + [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant())
        }
        [IO.File]::WriteAllLines($credentials, [string[]]$settings, [Text.UTF8Encoding]::new($false))
    } finally { $generator.Dispose() }
}

$realm = (Get-Content -LiteralPath 'infra/keycloak/ticketflow-realm.json' -Raw) -replace 'http://localhost:4200\b', "http://localhost:$WebPort"
[IO.File]::WriteAllText((Join-Path $lab 'realm.json'), $realm, [Text.UTF8Encoding]::new($false))

if ($TelegramTls) {
    $certificates = Join-Path $lab 'tls'
    New-Item -ItemType Directory -Path $certificates -Force | Out-Null
    $cert = Join-Path $certificates 'certificate.pem'
    $key = Join-Path $certificates 'key.pem'
    if (!(Test-Path $cert) -or !(Test-Path $key)) {
        $openssl = Get-Command openssl.exe -ErrorAction SilentlyContinue
        $opensslPath = if ($openssl) { $openssl.Source } else { Join-Path $env:ProgramFiles 'Git\usr\bin\openssl.exe' }
        if (!(Test-Path $opensslPath)) { throw 'Installez OpenSSL ou Git pour Windows pour la recette TLS.' }
        & $opensslPath req -x509 -nodes -newkey rsa:2048 -keyout $key -out $cert -days 30 `
            -subj '/CN=localhost' -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1'
        if ($LASTEXITCODE -ne 0) { throw 'La création du certificat TLS local a échoué.' }
    }
}

if (!$SkipBuild) {
    if (!$env:JAVA_HOME -and (Test-Path 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe')) {
        $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
    }
    if ($env:JAVA_HOME) { $env:PATH = "$env:JAVA_HOME\bin;$env:PATH" }
    mvn.cmd -B -ntp '-Dmaven.jar.forceCreation=true' package
    if ($LASTEXITCODE -ne 0) { throw 'La construction Maven a échoué.' }
    Push-Location frontend
    try {
        if (!(Test-Path 'node_modules')) {
            npm.cmd ci --no-fund --no-audit
            if ($LASTEXITCODE -ne 0) { throw 'Installation Angular en échec.' }
        }
        npm.cmd run build
        if ($LASTEXITCODE -ne 0) { throw 'Le build Angular a échoué.' }
    } finally { Pop-Location }
}

$modules = 'config-server','discovery-server','customer-service','event-service','booking-service','payment-service',
    'ticket-service','notification-service','mcp-tool-server','assistant-service','gateway'
foreach ($module in $modules) {
    $artifact = if ($module -eq 'gateway') { 'api-gateway' } else { $module }
    Copy-Item -LiteralPath "services/$module/target/$artifact-0.0.1-SNAPSHOT.jar" -Destination (Join-Path $build "jars/$module.jar")
}
Copy-Item -Path 'frontend/dist/ticketflow-web/browser/*' -Destination (Join-Path $build 'browser') -Recurse -Force
foreach ($file in 'Java.Dockerfile','Web.Dockerfile','default.conf.template') {
    Copy-Item -LiteralPath "infra/compose/$file" -Destination $build
}
$digests = (Get-ChildItem (Join-Path $build 'jars') -File | Sort-Object Name | Get-FileHash).Hash -join ':'
$hash = [Security.Cryptography.SHA256]::Create()
try { $env:TF_ARTIFACT_REVISION = [BitConverter]::ToString($hash.ComputeHash([Text.Encoding]::UTF8.GetBytes($digests))).Replace('-','') }
finally { $hash.Dispose() }
Invoke-Compose build config-server web
Invoke-Compose up -d --wait --wait-timeout 900
Initialize-DemoAccounts
Write-Output "TicketFlow · http://localhost:$WebPort"
