[CmdletBinding()]
param([string]$ManagerUsername)

$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$compose = Join-Path $project 'infra/compose.keycloak.yml'
$keycloak = 'http://localhost:8180'
$user = docker compose -f $compose exec -T keycloak printenv KC_BOOTSTRAP_ADMIN_USERNAME
if ($LASTEXITCODE -ne 0 -or -not $user) { throw 'Démarrez le conteneur Keycloak local.' }
$password = docker compose -f $compose exec -T keycloak printenv KC_BOOTSTRAP_ADMIN_PASSWORD
if ($LASTEXITCODE -ne 0 -or -not $password) { throw 'Identifiant administrateur local indisponible.' }
$authRequest = @{
    Uri = "$keycloak/realms/master/protocol/openid-connect/token"
    Method = 'Post'
    ContentType = 'application/x-www-form-urlencoded'
    TimeoutSec = 15
    Body = @{grant_type='password'; client_id='admin-cli'; username=$user; password=$password}
}
$auth = Invoke-RestMethod @authRequest
$headers = @{Authorization = "Bearer $($auth.access_token)"}
$realm = "$keycloak/admin/realms/ticketflow"
$defaults = "$realm/roles/default-roles-ticketflow/composites"
$account = (Invoke-RestMethod "$realm/clients?clientId=account" -Headers $headers)[0]
$seen = [System.Collections.Generic.HashSet[string]]::new()

function Assert-DefaultRole($role) {
    if (-not $seen.Add($role.id)) { return }
    if ($role.clientRole) {
        $safe = $role.containerId -eq $account.id -and $role.name -cin @('manage-account','manage-account-links','view-profile')
    } else {
        $safe = $role.name -cin @('CUSTOMER','offline_access','uma_authorization')
    }
    if (-not $safe) { throw "Rôle par défaut inattendu $($role.name). Vérifiez le realm avant son ouverture publique." }
    if ($role.composite) {
        foreach ($child in (Invoke-RestMethod "$realm/roles-by-id/$($role.id)/composites" -Headers $headers)) {
            Assert-DefaultRole $child
        }
    }
}

$roles = Invoke-RestMethod $defaults -Headers $headers
foreach ($role in $roles) { Assert-DefaultRole $role }
$customer = Invoke-RestMethod "$realm/roles/CUSTOMER" -Headers $headers
Assert-DefaultRole $customer
if ($customer.id -notin $roles.id) {
    $body = ConvertTo-Json -InputObject @($customer) -Depth 8 -Compress
    Invoke-RestMethod $defaults -Method Post -Headers $headers -ContentType 'application/json' -Body $body | Out-Null
}
$settings = @{registrationAllowed=$true; duplicateEmailsAllowed=$false; verifyEmail=$false; passwordPolicy='length(12)'}
$body = ConvertTo-Json -InputObject $settings -Compress
Invoke-RestMethod $realm -Method Put -Headers $headers -ContentType 'application/json' -Body $body | Out-Null
$managerRole = 'EVENT_MANAGER'
$role = (Invoke-RestMethod "$realm/roles?search=$managerRole" -Headers $headers) |
    Where-Object name -CEQ $managerRole | Select-Object -First 1
if (-not $role) {
    $body = ConvertTo-Json @{name=$managerRole; description='Consulter les synthèses des événements affectés'} -Compress
    Invoke-RestMethod "$realm/roles" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) | Out-Null
}
if ($ManagerUsername) {
    $usernameQuery = [uri]::EscapeDataString($ManagerUsername)
    $matching = @((Invoke-RestMethod "$realm/users?username=$usernameQuery&exact=true" -Headers $headers) |
        Where-Object username -EQ $ManagerUsername)
    if ($matching.Count -ne 1) { throw 'Le compte gestionnaire doit exister dans le realm TicketFlow.' }
    $manager = $matching[0]
    $role = Invoke-RestMethod "$realm/roles/$managerRole" -Headers $headers
    $mapping = @{id=$role.id; name=$role.name}
    $body = ConvertTo-Json -InputObject @($mapping) -Compress
    Invoke-RestMethod "$realm/users/$($manager.id)/role-mappings/realm" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) | Out-Null
    [pscustomobject]@{ ManagerUsername=$manager.username; ManagerSubject=$manager.id; Role=$managerRole }
}
Invoke-RestMethod $realm -Headers $headers |
    Select-Object realm,registrationAllowed,duplicateEmailsAllowed,verifyEmail,passwordPolicy
