. "$PSScriptRoot/common.ps1"
$env:DB_PORT = '55432'
$env:WEB_PORT = '18080'
function LocalRealmSecret([string]$Name) {
    $file = Join-Path (Get-Location) ".erp-local/$Name"
    if (-not (Test-Path -LiteralPath $file)) {
        New-Item -ItemType Directory -Force .erp-local | Out-Null
        [IO.File]::WriteAllText($file, [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)))
    }
    return [IO.File]::ReadAllText($file)
}
if (-not $env:ERP_DIRECTORY_SECRET) { $env:ERP_DIRECTORY_SECRET = LocalRealmSecret 'directory-client' }
if (-not $env:ERP_DEMO_ADMIN_PASSWORD) { $env:ERP_DEMO_ADMIN_PASSWORD = LocalRealmSecret 'demo-first-login' }
$env:ERP_DIRECTORY_ENABLED = 'true'
# Ambiente local de desenvolvimento: o Compose só carrega a demonstração quando pedido.
if (-not $env:ERP_FLYWAY_LOCATIONS) { $env:ERP_FLYWAY_LOCATIONS = 'classpath:db/migration,classpath:db/demo' }
Build-Erp
Start-Erp 'erp-industrial-dev' 18080
Write-Host 'ERP Industrial disponível em http://localhost:18080'
