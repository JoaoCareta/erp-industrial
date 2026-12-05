# Rehearse the upgrade of the installation in production (the master release) to this revision,
# inside verify.ps1's disposable project. While production still runs the legacy migrations (db/migration), the
# rehearsal is the ADR 0011 cutover: legacy install, new database with the baselines, data copy, triggers, check.
param([Parameter(Mandatory)][string]$Project, [string]$From)
. "$PSScriptRoot/common.ps1"
if ($Project -notmatch '^erp-check-[0-9a-f]{32}$') { throw 'Use verify.ps1' }

# Production runs the latest master merge. Rebase first when master gained migrations this branch lacks.
if (-not $From) { $From = git rev-parse --verify --quiet origin/master; if (-not $From) { $From = git rev-parse master } }
$workspace = (New-Item -ItemType Directory -Force "build/upgrade/$Project").FullName
$recent = "$workspace/recent"
git archive --format=zip --output="$recent.zip" $From
Expand-Archive "$recent.zip" $recent
# Migrations aceita uma raiz só: db/ e seed/ da revisão antiga, estejam na raiz ou em módulos, vão para uma pasta.
$resources = "$workspace/resources".Replace('\', '/')
foreach ($folder in @(Get-Item "$recent/src/main/resources", "$recent/*/*/src/main/resources" -ErrorAction Ignore)) {
    foreach ($file in Get-ChildItem -LiteralPath $folder.FullName -Recurse -File) {
        $name = [IO.Path]::GetRelativePath($folder.FullName, $file.FullName)
        if ($name -notmatch '^(db|seed)[\\/]') { continue }
        $target = Join-Path $resources $name
        if (Test-Path -LiteralPath $target) { throw "$name aparece em mais de um módulo de $From" }
        New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
        Copy-Item -LiteralPath $file.FullName $target
    }
}
if (-not (Test-Path "$resources/db")) { throw "Nenhum db/ em $From" }
$names = 'DB_URL','ERP_DEMO','ERP_MIGRATIONS_ROOT','ERP_RECENT_UPGRADE','ERP_RECENT_COUNTS','ERP_CUTOVER','ERP_LEGACY_LOCATIONS','ERP_SERVER_DEFAULT_COLLATION'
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

$venv = Join-Path (Get-Location).Path 'build/migration-python'
$python = Join-Path $venv $(if ($IsWindows) { 'Scripts/python.exe' } else { 'bin/python' })
if (-not (Test-Path -LiteralPath $python)) { python -m venv $venv }
& $python -m pip install --disable-pip-version-check -q -r scripts/migration-requirements.txt
try {
    # Banco novo com a collation padrão do servidor de produção, que o compose não usa: a instalação do zero.
    New-Database erp_server_default 'utf8mb4_uca1400_ai_ci'
    $env:ERP_SERVER_DEFAULT_COLLATION = 'check'
    & $Gradle :erp:app:test --rerun --tests erp.ServerCollationTest
    Copy-Item erp/app/build/test-results/test/TEST-erp.ServerCollationTest.xml reports/server-collation.xml
    $env:ERP_SERVER_DEFAULT_COLLATION = $null
    $fresh = Save-Schema erp_server_default

    New-Database erp_upgrade_recent
    $env:ERP_RECENT_COUNTS = "$workspace/recent-counts.txt"
    if (Test-Path "$resources/db/migration") {
        $env:ERP_CUTOVER = 'legacy'
        $env:ERP_LEGACY_LOCATIONS = "filesystem:$resources/db/migration,filesystem:$resources/db/demo"
        & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        $legacy = Save-Schema erp_upgrade_recent
        New-Database erp_upgrade_cut
        $env:ERP_CUTOVER = 'schema'
        & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        Invoke-Python @('scripts/cutover.py','--source-port',$env:DB_PORT,'--source-user','erp','--source-database','erp_upgrade_recent',
            '--target-port',$env:DB_PORT,'--target-user','erp','--target-database','erp_upgrade_cut')
        $env:ERP_CUTOVER = 'triggers'
        & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        $upgraded = Save-Schema erp_upgrade_cut
        Compare-Schema $legacy $upgraded
        # A demonstração veio copiada do legado; em produção o módulo também fica desligado.
        $env:ERP_DEMO = 'false'
    } else {
        $env:ERP_MIGRATIONS_ROOT = "filesystem:$resources/"
        $env:ERP_RECENT_UPGRADE = 'install'
        & $Gradle :erp:app:test --rerun --tests erp.RecentUpgradeTest
        $env:ERP_MIGRATIONS_ROOT = $null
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
