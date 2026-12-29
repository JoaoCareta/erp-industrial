# Corte das migrações (ADR 0011 e 0036) feito na máquina local, sobre uma réplica do banco de produção, e entregue ao
# servidor por restauração. Passos, na ordem da janela (docs/deploy.md):
#   Replica  sobe a réplica local (MariaDB igual ao da hospedagem), se ainda não existe;
#   Pull     dump do banco em uso no servidor -> banco `producao` da réplica; confere contagem e CHECKSUM tabela a tabela;
#   Level    leva `producao` à última versão antes do reset (-From, a revisão): o corte exige as mesmas colunas;
#   Cut      banco `corte`: baselines até as visões, cutover.py, gatilhos; compara esquema e dados com `producao`;
#   Reads    a API desta revisão sobe no `corte`, confere as contagens da produção e lê cada unidade;
#   Ship     dump do `corte` -> banco novo do servidor (-NewDatabase, vazio); confere contagem e CHECKSUM de novo.
# As senhas não passam pela tela: no servidor saem do api.env para um .cnf temporário; na réplica ficam em .erp-local.
# Os dados do cliente ficam só em .erp-local (fora do git); os relatórios têm contagens e hashes.
param([Parameter(Mandatory)][ValidateSet('Replica','Pull','Level','Cut','Reads','Ship')][string]$Step,
    [string]$NewDatabase, [string]$From, [string]$Server = 'erp-mundoeduk', [string]$Target = 'corte')
. "$PSScriptRoot/common.ps1"
$replica = 'erp-replica-db'
$state = (New-Item -ItemType Directory -Force '.erp-local/replica').FullName
$evidence = (New-Item -ItemType Directory -Force "$state/ensaio/$Target").FullName
$python = Join-Path (Get-Location).Path $(if ($IsWindows) { 'build/migration-python/Scripts/python.exe' } else { 'build/migration-python/bin/python' })

function Get-Secret([string]$Name) {
    $file = "$state/$Name"
    if (-not (Test-Path -LiteralPath $file)) { [IO.File]::WriteAllText($file, [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))) }
    return [IO.File]::ReadAllText($file).Trim()
}
# Corpo comum dos scripts de shell: `m` é o cliente mariadb já autenticado, `$db` o banco.
$serverPrefix = @'
set -eu; umask 077
env=~/erp-runtime/config/api.env; c=$(mktemp); trap 'rm -f "$c"' EXIT
u=$(grep '^DB_MIGRATE_USER=' "$env" | cut -d= -f2-); p=$(grep '^DB_MIGRATE_PASSWORD=' "$env" | cut -d= -f2-)
printf '[client]\nuser=%s\npassword=%s\nprotocol=TCP\nhost=127.0.0.1\nport=3306\n' "$u" "$p" > "$c"
m() { mariadb --defaults-extra-file="$c" "$@"; }
md() { mariadb-dump --defaults-extra-file="$c" "$@"; }
db=${1:-$(grep '^DB_URL=' "$env" | sed -E 's#^[^/]*//[^/]*/([^?]*).*#\1#')}
'@
$replicaPrefix = @'
set -eu
m() { mariadb -uroot "$@"; }
md() { mariadb-dump -uroot "$@"; }
db=$1
'@
# Contagem e CHECKSUM TABLE EXTENDED de cada tabela, sem o nome do banco: a mesma saída nos dois lados prova a cópia.
$fingerprint = @'
for t in $(m -N -e "select table_name from information_schema.tables where table_schema='$db' and table_type='BASE TABLE' order by 1"); do
  n=$(m -N "$db" -e "select count(*) from \`$t\`")
  k=$(m -N "$db" -e "checksum table \`$t\` extended" | cut -f2)
  printf '%s\t%s\t%s\n' "$t" "$n" "$k"
done
'@
# O PowerShell termina com CRLF o texto que passa a um programa: a última linha é um comentário que absorve o CR.
function Invoke-Server([string]$Body, [string[]]$Arguments = @()) {
    ($serverPrefix + "`n" + $Body + "`n#") -replace "`r", '' | ssh -o ConnectTimeout=15 $Server sh -s -- @Arguments
}
function Invoke-Replica([string]$Body, [string[]]$Arguments) {
    ($replicaPrefix + "`n" + $Body + "`n#") -replace "`r", '' |
        docker exec -i -e "MYSQL_PWD=$(Get-Secret 'root-password')" $replica sh -s -- @Arguments
}
function Assert-Same([string[]]$Expected, [string[]]$Actual, [string]$What) {
    $found = Compare-Object $Expected $Actual
    if ($found -or -not $Expected) { $found | Format-Table | Out-String | Write-Output; throw "$What não confere" }
    Write-Output "$What confere: $($Expected.Count) tabelas"
}
function Set-Replica-Env([string]$Database = $Target) {
    $env:DB_URL = "jdbc:mariadb://127.0.0.1:55434/$Database"
    $env:DB_USER = 'replica_admin'; $env:DB_PASSWORD = Get-Secret 'admin-password'
    $env:DB_MIGRATE_USER = $null; $env:DB_MIGRATE_PASSWORD = $null
    $env:OIDC_ISSUER = 'http://issuer.invalid/auth/realms/industrial'; $env:OIDC_JWKS = 'http://jwks.invalid/certs'
    $env:ERP_SOURCE_PASSWORD = $env:ERP_TARGET_PASSWORD = $env:ERP_COMPARE_PASSWORD = $env:DB_PASSWORD
}

$names = 'DB_URL','DB_USER','DB_PASSWORD','DB_MIGRATE_USER','DB_MIGRATE_PASSWORD','OIDC_ISSUER','OIDC_JWKS','ERP_CUTOVER','ERP_DEMO','ERP_MIGRATIONS_ROOT',
    'ERP_RECENT_UPGRADE','ERP_RECENT_COUNTS','ERP_SOURCE_PASSWORD','ERP_TARGET_PASSWORD','ERP_COMPARE_PASSWORD'
$saved = @{}; foreach ($name in $names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name) }
try {
    switch ($Step) {
        'Replica' {
            if (-not (docker ps -aq --filter "name=^$replica$")) {
                docker run -d --name $replica -p 127.0.0.1:55434:3306 -v erp-replica-data:/var/lib/mysql -e TZ=America/Sao_Paulo `
                    -e "MARIADB_ROOT_PASSWORD=$(Get-Secret 'root-password')" -e MARIADB_ROOT_HOST=localhost `
                    'mariadb:11.8.10@sha256:f9c8e1499321d4fef75cd16828bfa6e64a108710ab50c27a27e27812f22afc24' `
                    --character-set-server=utf8mb4 --collation-server=utf8mb4_uca1400_ai_ci `
                    --sql-mode=STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION | Out-Null
                while (-not (docker exec $replica healthcheck.sh --connect 2>$null)) { Start-Sleep -Seconds 2 }
            }
            # A conta de migração da hospedagem é o DEFINER dos gatilhos e visões do dump; aqui ela só existe, travada.
            $sql = "create user if not exists replica_admin@'%' identified by '$(Get-Secret 'admin-password')'; grant all on *.* to replica_admin@'%';" +
                "create user if not exists mundoluf_u01@localhost account lock; grant all on *.* to mundoluf_u01@localhost;"
            $sql | docker exec -i -e "MYSQL_PWD=$(Get-Secret 'root-password')" $replica mariadb -uroot
            if (-not (Test-Path -LiteralPath $python)) { python -m venv (Split-Path (Split-Path $python)) }
            & $python -m pip install --disable-pip-version-check -q -r scripts/migration-requirements.txt
        }
        'Pull' {
            $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
            $remote = "erp-corte-$stamp.sql.gz"
            # Um único dump consistente; a API deve estar parada (passo 1 da janela) para nada mudar depois dele.
            Invoke-Server ('md --single-transaction --quick --hex-blob --routines --triggers --no-tablespaces "$db" | gzip > ~/' + $remote + "`n" + $fingerprint) |
                Set-Content "$evidence/servidor-antigo.tsv"
            scp -q "${Server}:$remote" "$state/producao-$stamp.sql.gz"
            Invoke-Server "rm -f ~/$remote"
            docker cp "$state/producao-$stamp.sql.gz" "${replica}:/tmp/producao.sql.gz"
            Invoke-Replica @'
m -e "drop database if exists $db; create database $db character set utf8mb4 collate utf8mb4_uca1400_ai_ci"
gunzip -c /tmp/producao.sql.gz | sed -E "s/ALTER DATABASE \`[^\`]+\`/ALTER DATABASE \`$db\`/" | m "$db"
rm -f /tmp/producao.sql.gz
'@ @('producao')
            Invoke-Replica $fingerprint @('producao') | Set-Content "$evidence/producao.tsv"
            Assert-Same (Get-Content "$evidence/servidor-antigo.tsv") (Get-Content "$evidence/producao.tsv") 'Produção -> réplica'
        }
        'Level' {
            if (-not $From) { throw 'Informe -From com a revisão anterior ao reset (a que está na master antes do merge)' }
            Set-Replica-Env 'producao'
            $workspace = (New-Item -ItemType Directory "build/upgrade/level-$(New-Guid)").FullName
            $env:ERP_MIGRATIONS_ROOT = "filesystem:$(Expand-Migrations $From $workspace)/"
            $env:ERP_CUTOVER = 'recent'
            & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
        }
        'Cut' {
            Set-Replica-Env
            Invoke-Replica 'm -e "drop database if exists $db; create database $db character set utf8mb4 collate utf8mb4_uca1400_ai_ci"' @($Target)
            $env:ERP_CUTOVER = 'schema'
            & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
            & $python scripts/cutover.py --source-port 55434 --source-user replica_admin --source-database producao `
                --target-port 55434 --target-user replica_admin --target-database $Target > "$evidence/copia.tsv"
            $env:ERP_CUTOVER = 'triggers'
            & $Gradle :erp:app:test --rerun --tests erp.CutoverTest
            foreach ($db in 'producao', $Target) {
                foreach ($kind in 'schema', 'data') {
                    & $python scripts/database_compare.py snapshot $kind --port 55434 --user replica_admin --database $db |
                        Set-Content -Encoding utf8NoBOM "$evidence/$db-$kind.json"
                }
            }
            foreach ($kind in 'schema', 'data') {
                "[$(Get-Content -Raw "$evidence/producao-$kind.json"),$(Get-Content -Raw "$evidence/$Target-$kind.json")]" |
                    & $python scripts/database_compare.py diff
            }
        }
        'Reads' {
            Set-Replica-Env
            & $python -c "import json,sys; d=json.load(open(sys.argv[1],encoding='utf8'))['data']; open(sys.argv[2],'w').write('\n'.join(f'{t}={v[""rows""]}' for t,v in sorted(d.items())))" `
                "$evidence/producao-data.json" "$evidence/producao-counts.txt"
            $env:ERP_DEMO = 'false'; $env:ERP_RECENT_UPGRADE = 'check'; $env:ERP_RECENT_COUNTS = "$evidence/producao-counts.txt"
            & $Gradle :erp:app:test --rerun --tests erp.RecentUpgradeTest
            Copy-Item erp/app/build/test-results/test/TEST-erp.RecentUpgradeTest.xml "$evidence/leituras.xml"
        }
        'Ship' {
            if ($NewDatabase -notmatch '^\w+$') { throw 'Informe -NewDatabase com o nome do banco novo criado no CWP' }
            # Sem DEFINER: gatilhos e visões passam a pertencer à conta de migração que restaura.
            Invoke-Replica @'
md --single-transaction --hex-blob --routines --triggers "$db" | sed -E 's/ DEFINER=`[^`]+`@`[^`]+`//g' | gzip > /tmp/corte.sql.gz
'@ @($Target)
            docker cp "${replica}:/tmp/corte.sql.gz" "$state/corte-envio.sql.gz"
            Invoke-Replica 'rm -f /tmp/corte.sql.gz' @($Target)
            Invoke-Replica $fingerprint @($Target) | Set-Content "$evidence/corte.tsv"
            scp -q "$state/corte-envio.sql.gz" "${Server}:erp-corte-envio.sql.gz"
            Invoke-Server @'
f=~/erp-corte-envio.sql.gz; trap 'rm -f "$c" "$f"' EXIT
if [ "$(m -N -e "select count(*) from information_schema.tables where table_schema='$db'")" != 0 ]; then echo "O banco $db não está vazio" >&2; exit 1; fi
gunzip -c "$f" | sed -E "s/ALTER DATABASE \`[^\`]+\`/ALTER DATABASE \`$db\`/" | m "$db"
'@ @($NewDatabase)
            Invoke-Server $fingerprint @($NewDatabase) | Set-Content "$evidence/servidor-novo.tsv"
            Assert-Same (Get-Content "$evidence/corte.tsv") (Get-Content "$evidence/servidor-novo.tsv") 'Réplica -> banco novo do servidor'
        }
    }
} finally {
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
}
