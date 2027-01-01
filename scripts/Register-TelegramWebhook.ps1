[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$token = $env:TICKETFLOW_TELEGRAM_BOT_TOKEN
$secret = $env:TF_TELEGRAMWEBHOOK
$endpoint = $null
if ($token -notmatch '^[0-9]+:[A-Za-z0-9_-]+$' -or $secret -notmatch '^[A-Za-z0-9_-]{32,256}$' `
    -or ![Uri]::TryCreate($env:TICKETFLOW_TELEGRAM_PUBLIC_URL, [UriKind]::Absolute, [ref]$endpoint) `
    -or $endpoint.Scheme -ne 'https' -or $endpoint.IsLoopback -or $endpoint.UserInfo `
    -or $endpoint.AbsolutePath -ne '/webhooks/telegram' -or $endpoint.Query -or $endpoint.Fragment) {
    throw 'Configurez TICKETFLOW_TELEGRAM_BOT_TOKEN, TF_TELEGRAMWEBHOOK et TICKETFLOW_TELEGRAM_PUBLIC_URL (HTTPS public).'
}
$arguments = @{
    url = $endpoint.AbsoluteUri
    secret_token = $secret
    allowed_updates = @('message')
} | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Uri ("https://api.telegram.org/bot$token/setWebhook") -Method Post `
        -ContentType 'application/json' -Body $arguments -TimeoutSec 20
    if (!$result.ok) { throw 'Refus Telegram' }
    $state = Invoke-RestMethod -Uri ("https://api.telegram.org/bot$token/getWebhookInfo") -TimeoutSec 15
    if (!$state.ok -or $state.result.url -ne $endpoint.AbsoluteUri) { throw 'Webhook absent' }
} catch { throw 'Telegram ne confirme pas la configuration du webhook. Vérifiez le jeton et le certificat HTTPS.' }
Write-Output "Webhook enregistré sur $($endpoint.Host). Envoyez un message de recette au bot pour contrôler la livraison."
