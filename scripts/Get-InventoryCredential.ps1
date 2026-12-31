param(
    [Parameter(Mandatory)][string]$DataDirectory,
    [ValidateSet('Inventory','Payment','Ticket','Report','Notification','Mcp','McpPersonal','TelegramBooking','TelegramWebhook')][string]$Channel = 'Inventory'
)
$ErrorActionPreference = 'Stop'
$name = 'TICKETFLOW_' + $Channel.ToUpperInvariant() + '_TOKEN'
$provided = [Environment]::GetEnvironmentVariable($name)
if ($provided) {
    if ($provided.Length -lt 32) { throw 'Token interne trop court.' }
    return $provided
}

$credentialFile = Join-Path $DataDirectory ($Channel.ToLowerInvariant() + '-token')
if (-not (Test-Path -LiteralPath $credentialFile)) {
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $randomBytes = New-Object byte[] 32
    try { $generator.GetBytes($randomBytes) }
    finally { $generator.Dispose() }
    $value = [Convert]::ToBase64String($randomBytes)
    if ($Channel -eq 'TelegramWebhook') { $value = $value.TrimEnd('=').Replace('+','-').Replace('/','_') }
    [System.IO.File]::WriteAllText($credentialFile, $value)
}
$credential = (Get-Content -LiteralPath $credentialFile -Raw).Trim()
if ($credential.Length -lt 32) { throw 'Token interne incomplet dans .local-data.' }
$credential
