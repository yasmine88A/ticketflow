[CmdletBinding()]
param(
    [Parameter(Mandatory)][long]$ChatId,
    [string]$Text,
    [string]$DataDirectory = '.local-data'
)
$ErrorActionPreference = 'Stop'
if ($ChatId -lt 1) { throw 'Utilisez un identifiant de conversation de test positif.' }
if (-not $Text) { $Text = Read-Host 'Commande Telegram de démonstration' }
$secretFile = Join-Path $DataDirectory 'telegramwebhook-token'
if (!(Test-Path -LiteralPath $secretFile)) { throw 'Démarrez la démo avec -TelegramDemo et le même dossier de données.' }
$now = [DateTimeOffset]::UtcNow
$body = @{
    update_id = $now.ToUnixTimeMilliseconds() * 100 + (Get-Random -Minimum 0 -Maximum 100)
    message = @{
        date = $now.ToUnixTimeSeconds()
        from = @{ id = $ChatId; is_bot = $false }
        chat = @{ id = $ChatId; type = 'private' }
        text = $Text
    }
} | ConvertTo-Json -Depth 5 -Compress
$headers = @{ 'X-Telegram-Bot-Api-Secret-Token' = (Get-Content -LiteralPath $secretFile -Raw).Trim() }
$result = Invoke-RestMethod -Uri 'http://localhost:8080/webhooks/telegram' -Method Post -Headers $headers `
    -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
if ($result.method) { throw 'Le webhook doit fonctionner en mode démo.' }
$result.reply
