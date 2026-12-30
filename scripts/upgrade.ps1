# Rehearse the upgrade of the installation in production (the master release) to this revision, inside verify.ps1's
# disposable project. The installation migrates in place; when this revision resets the baselines (ADR 0036), its database
# is refused, so the rehearsal is the cutover: new database with the baselines, data copy, triggers, check.
param([Parameter(Mandatory)][string]$Project, [string]$From)
. "$PSScriptRoot/common.ps1"
if ($Project -notmatch '^erp-check-[0-9a-f]{32}$') { throw 'Use verify.ps1' }

# Production runs the latest master merge. Rebase first when master gained migrations this branch lacks.
if (-not $From) { $From = git rev-parse --verify --quiet origin/master; if (-not $From) { $From = git rev-parse master } }
$workspace = (New-Item -ItemType Directory -Force "build/upgrade/$Project").FullName
$resources = Expand-Migrations $From $workspace
$names = 'DB_URL','ERP_DEMO','ERP_MIGRATIONS_ROOT','ERP_RECENT_UPGRADE','ERP_RECENT_COUNTS','ERP_CUTOVER','ERP_SERVER_DEFAULT_COLLATION'
$saved = @{}; foreach ($name in $names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name) }

function New-Database([string]$Name, [string]$Collation = 'utf8mb4_nopad_bin') {
    "CREATE DATABASE $Name CHARACTER SET utf8mb4 COLLATE $Collation; GRANT ALL ON $Name.* TO 'erp'@'%';" |
        docker compose -p $Project exec -T db sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -u root'
    if ($LASTEXITCODE -ne 0) { throw "CREATE DATABASE $Name" }
    $env:DB_URL = $saved.DB_URL -replace '/erp$', "/$Name"
}
function Invoke-Python([string[]]$Arguments) {
    $env:ERP_COMPARE_PASSWORD = $env:ERP_SOURCE_PASSWORD = $env:ERP_TARGET_PASSWORD = $env:DB_PASSWORD
    try { $input | & $python @Arguments; if ($LASTEXITCODE -ne 0) { throw "python $($Arguments[0]) falhou" } }
    finally { $env:ERP_COMPARE_PASSWORD = $env:ERP_SOURCE_PASSWORD = $env:ERP_TARGET_PASSWORD = $null }
}
function Save-Schema([string]$Database) {
    Invoke-Python @('scripts/database_compare.py','snapshot','schema','--port',$env:DB_PORT,'--user','erp','--database',$Database) |
        Set-Content -Encoding utf8NoBOM "$workspace/$Database.json"
    return "$workspace/$Database.json"
}
function Compare-Schema([string]$Left, [string]$Right) {
    "[$(Get-Content -Raw $Left),$(Get-Content -Raw $Right)]" | Invoke-Python @('scripts/database_compare.py','diff')
}

# As baselines são imutáveis (M4): só um reset muda a V1 de um módulo.
function Test-Reset {
    foreach ($module in 'platform/access/src/main/resources/db/platform', 'erp/app/src/main/resources/db/erp') {
        $current = Get-Item "$module/V1__*.sql"
        $previous = "$resources/db/$(Split-Path -Leaf $module)/$($current.Name)"
        if ((Get-Content -Raw $current).ReplaceLineEndings() -ne (Get-Content -Raw $previous).ReplaceLineEndings()) { return $true }
    }
    return $false
}

$venv = Join-Path (Get-Location).Path 'build/migration-python'
$python = Join-Path $venv $(if ($IsWindows) { 'Scripts/python.exe' } else { 'bin/python' })
if (-not (Test-Path -LiteralPath $python)) { python -m venv $venv }
& $python -m pip install --disable-pip-version-check -q -r scripts/migration-requirements.txt
try {
    # Banco novo com a collation padrão do servidor de produção, que o compose não usa: a instalação do zero.
    New-Database erp_server_default 'utf8mb4_uca1400_ai_ci'
    $env:ERP_SERVER_DEFAULT_COLLATION = 'check'
    & $Gradle :erp:app:test --rerun --tests erp.ServerCollationTest
    Copy-Item erp/app/build/test-results/test/TEST-erp.ServerCollationTest.xml reports/upgrade-collation.xml
    $env:ERP_SERVER_DEFAULT_COLLATION = $null
    $fresh = Save-Schema erp_server_default

    New-Database erp_upgrade_recent
    $env:ERP_RECENT_COUNTS = "$workspace/recent-counts.txt"
    $env:ERP_MIGRATIONS_ROOT = "filesystem:$resources/"
    $env:ERP_RECENT_UPGRADE = 'install'
    & $Gradle :erp:app:test --rerun --tests erp.RecentUpgradeTest
    $env:ERP_MIGRATIONS_ROOT = $null
    if (Test-Reset) {
        $recent = Save-Schema erp_upgrade_recent
        New-Database erp_upgrade_cut
        $env:ERP_CUTOVER = 'schema'
        & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        Invoke-Python @('scripts/cutover.py','--source-port',$env:DB_PORT,'--source-user','erp','--source-database','erp_upgrade_recent',
            '--target-port',$env:DB_PORT,'--target-user','erp','--target-database','erp_upgrade_cut')
        $env:ERP_CUTOVER = 'triggers'
        & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        $upgraded = Save-Schema erp_upgrade_cut
        Compare-Schema $recent $upgraded
        # A demonstração veio copiada da instalação recente; em produção o módulo também fica desligado.
        $env:ERP_DEMO = 'false'
    }
    $env:ERP_RECENT_UPGRADE = 'check'
    & $Gradle :erp:app:test --rerun --tests erp.RecentUpgradeTest
    Copy-Item erp/app/build/test-results/test/TEST-erp.RecentUpgradeTest.xml reports/upgrade-recent.xml
    if (-not $upgraded) { $upgraded = Save-Schema erp_upgrade_recent }
    # ADR 0011 (M9): o banco que sobe de versão e o instalado do zero têm o mesmo esquema.
    Compare-Schema $fresh $upgraded
} finally {
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
}
