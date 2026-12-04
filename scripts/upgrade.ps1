# Rehearse the upgrade of the installation in production (the master release) to this revision,
# inside verify.ps1's disposable project.
param([Parameter(Mandatory)][string]$Project, [string]$From)
. "$PSScriptRoot/common.ps1"
if ($Project -notmatch '^erp-check-[0-9a-f]{32}$') { throw 'Use verify.ps1' }

# Production runs the latest master merge. Rebase first when master gained migrations this branch lacks.
if (-not $From) { $From = git rev-parse --verify --quiet origin/master; if (-not $From) { $From = git rev-parse master } }
$workspace = (New-Item -ItemType Directory -Force "build/upgrade/$Project").FullName
$recent = "$workspace/recent"
git archive --format=zip --output="$recent.zip" $From
Expand-Archive "$recent.zip" $recent
$saved = @{ Url = $env:DB_URL; Locations = $env:SPRING_FLYWAY_LOCATIONS; Mode = $env:ERP_RECENT_UPGRADE; Counts = $env:ERP_RECENT_COUNTS }
try {
    $grant = "CREATE DATABASE erp_upgrade_recent; GRANT ALL ON erp_upgrade_recent.* TO 'erp'@'%';"
    $grant | docker compose -p $Project exec -T db sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -u root'
    $env:DB_URL = $saved.Url -replace '/erp$', '/erp_upgrade_recent'
    $env:ERP_RECENT_COUNTS = "$workspace/recent-counts.txt"
    $migrations = "$recent/src/main/resources/db".Replace('\', '/')
    $env:SPRING_FLYWAY_LOCATIONS = "filesystem:$migrations/migration,filesystem:$migrations/demo"
    $env:ERP_RECENT_UPGRADE = 'install'
    & $Gradle test --rerun --tests erp.RecentUpgradeTest
    $env:SPRING_FLYWAY_LOCATIONS = 'classpath:db/migration,classpath:db/demo'
    $env:ERP_RECENT_UPGRADE = 'check'
    & $Gradle test --rerun --tests erp.RecentUpgradeTest
    Copy-Item build/test-results/test/TEST-erp.RecentUpgradeTest.xml reports/upgrade-recent.xml
    # Banco novo com a collation padrão do servidor de produção, que o compose não usa.
    $grant = "CREATE DATABASE erp_server_default CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci; GRANT ALL ON erp_server_default.* TO 'erp'@'%';"
    $grant | docker compose -p $Project exec -T db sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -u root'
    $env:DB_URL = $saved.Url -replace '/erp$', '/erp_server_default'
    $env:ERP_SERVER_DEFAULT_COLLATION = 'check'
    & $Gradle test --rerun --tests erp.ServerCollationTest
    Copy-Item build/test-results/test/TEST-erp.ServerCollationTest.xml reports/server-collation.xml
} finally {
    $env:DB_URL = $saved.Url
    $env:ERP_SERVER_DEFAULT_COLLATION = $null
    $env:SPRING_FLYWAY_LOCATIONS = $saved.Locations
    $env:ERP_RECENT_UPGRADE = $saved.Mode
    $env:ERP_RECENT_COUNTS = $saved.Counts
}
