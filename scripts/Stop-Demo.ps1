[CmdletBinding()]
param([switch]$KeepKeycloak)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$runDir = Join-Path $projectRoot '.local-run'
if (Test-Path -LiteralPath $runDir) {
    Get-ChildItem -LiteralPath $runDir -Filter '*.pid' | ForEach-Object {
        $processId = [int](Get-Content -LiteralPath $_.FullName)
        $processInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$processId" -ErrorAction SilentlyContinue
        # Check the process command line as PIDs may have been reused.
        if ($processInfo -and $processInfo.CommandLine -and
            $processInfo.Name -in @('java.exe','node.exe') -and
            $processInfo.CommandLine.Contains($projectRoot)) {
            Stop-Process -Id $processId
            Write-Host "$($_.BaseName) arrêté."
        }
        Remove-Item -LiteralPath $_.FullName
    }
}
if (-not $KeepKeycloak) {
    Push-Location -LiteralPath $projectRoot
    try { docker compose -f infra/compose.keycloak.yml stop }
    finally { Pop-Location }
}
Write-Host 'Données conservées dans .local-data et dans le volume Docker Keycloak.'
