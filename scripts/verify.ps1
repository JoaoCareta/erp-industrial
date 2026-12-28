param([string]$Base, [ValidateSet('All','Fast','Integration','E2E','Operations','Portraits')][string]$Stage = 'All',
    [ValidateRange(1,65535)][int]$DatabasePort = 55433, [ValidateRange(1,65535)][int]$WebPort = 18081, [switch]$Update)
. "$PSScriptRoot/common.ps1"
if ($Update -and $Stage -ne 'Portraits') { throw '-Update só vale com -Stage Portraits' }
# Estágio rápido, sem Docker: estilo, arquitetura, regras de domínio, scripts e front. Roda antes de cada push.
if ($Stage -eq 'Fast') {
    Get-ChildItem scripts/test_*.py | ForEach-Object { python $_.FullName }
    # ADR 0030: os tópicos da documentação oficial que a mudança usa, no formato que a descrição do PR pede.
    python scripts/documentation.py --base $(if ($Base) { $Base } else { 'origin/master' })
    # Ruff fixado por hash num venv próprio: o que o Sonar acusaria nos scripts cai aqui, antes do merge.
    $lintVenv = Join-Path (Get-Location).Path 'build/lint-python'
    $lintPython = Join-Path $lintVenv $(if ($IsWindows) { 'Scripts/python.exe' } else { 'bin/python' })
    if (-not (Test-Path -LiteralPath $lintPython)) { python -m venv $lintVenv }
    & $lintPython -m pip install --disable-pip-version-check -q --require-hashes --only-binary=:all: -r scripts/lint-requirements.txt
    & $lintPython -m ruff check
    & $Gradle ktlintCheck detekt test '-PtestSuite=architecture'
    & $Gradle test '-PtestSuite=unit'
    Frontend @('run','lint')
    Frontend @('run','typecheck')
    Frontend @('test')
    Frontend @('run','api:types')
    git diff --exit-code -- frontend/packages/shared/src/api/schema.d.ts
    return
}
$project = 'erp-check-' + [guid]::NewGuid().ToString('N')
$env:COMPOSE_FILE = 'compose.yaml' + [IO.Path]::PathSeparator + 'infra/compose.verify.yaml'
$env:ERP_VERIFY_PROJECT = $project
$env:DB_PORT = "$DatabasePort"
$env:WEB_PORT = "$WebPort"
$env:WEB_ORIGIN = "http://localhost:$WebPort"
$env:DB_URL = "jdbc:mariadb://localhost:$($env:DB_PORT)/erp"
$env:DB_USER = 'erp'
$env:DB_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:ERP_VERIFY_ROOT_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:ERP_APP_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:OIDC_ISSUER = "$env:WEB_ORIGIN/auth/realms/industrial"
$env:OIDC_JWKS = "$env:OIDC_ISSUER/protocol/openid-connect/certs"
# O Compose e a API sobem sem demonstração por padrão; a verificação usa os dados sintéticos (seed/demo).
$env:ERP_DEMO = 'true'
$env:ERP_DIRECTORY_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:ERP_DEMO_ADMIN_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:ERP_DIRECTORY_ENABLED = 'true'
# The Gradle tests run as the data-only account; migrations and the ledger test helper use the schema owner.
# The stack started afterwards keeps the schema owner, as before.
function Use-DataAccount([scriptblock]$Run) {
    $owner = $env:DB_USER, $env:DB_PASSWORD
    $env:DB_MIGRATE_USER, $env:DB_MIGRATE_PASSWORD = $owner
    $env:DB_USER, $env:DB_PASSWORD = 'erp_app', $env:ERP_APP_PASSWORD
    try { & $Run }
    finally {
        $env:DB_USER, $env:DB_PASSWORD = $owner
        $env:DB_MIGRATE_USER = $null
        $env:DB_MIGRATE_PASSWORD = $null
    }
}
# Os retratos (contract/system-portrait.txt e http-portrait.txt) leem o banco recém-semeado, antes de qualquer teste que
# grave; o resultado fica em reports/portrait, porque a rodada seguinte do Gradle apaga erp/app/build/test-results. Se um retrato
# diverge, o atual (erp/app/build/portrait) vai junto, para comparar com o comitado.
function Invoke-Portrait {
    Remove-Item erp/app/build/portrait, reports/portrait -Recurse -ErrorAction Ignore
    try { & $Gradle test --rerun '-PtestSuite=portrait' }
    finally {
        New-Item -ItemType Directory -Force reports/portrait | Out-Null
        Copy-Item erp/app/build/test-results/test/TEST-erp.portrait.*.xml, erp/app/build/portrait/*.txt reports/portrait/ -ErrorAction Ignore
    }
}
$originalExtraCa = $env:NODE_EXTRA_CA_CERTS
$recoveryTls = $null
try {
    New-Item -ItemType Directory -Force reports | Out-Null
    if ($Stage -eq 'All') {
        python scripts/test_deploy_release.py
        python scripts/test_configure_directory.py
    }
    docker compose -p $project up -d --wait db
    if ($Stage -in 'All','Integration') { & "$PSScriptRoot/upgrade.ps1" -Project $project }
    if ($Stage -eq 'Integration') {
        Use-DataAccount { Invoke-Portrait; & $Gradle test --rerun jacocoTestReport '-PtestSuite=integration' }
        return
    }
    # Custo fixo por feature: os três retratos e, com -Update, também o inventário, o mapa e o grafo. Quem implementa só
    # revisa a diferença. O inventário vem antes, dos resultados que os estágios anteriores deixaram: o Gradle dos retratos
    # os apaga. Sem -Update, o estágio só compara os retratos.
    if ($Stage -eq 'Portraits') {
        if ($Update) { python scripts/inventory.py --update }
        $env:ERP_PORTRAIT_UPDATE = "$($Update.IsPresent)".ToLowerInvariant()
        try {
            Use-DataAccount { Invoke-Portrait }
            Build-Erp
            Start-Erp $project $WebPort
            Frontend @('exec','--','playwright','install','chromium')
            $env:PLAYWRIGHT_JUNIT_OUTPUT_NAME = '../reports/portrait.xml'
            Frontend @('run','e2e','--','portrait.spec.ts')
        }
        finally { $env:ERP_PORTRAIT_UPDATE = $null }
        if ($Update) {
            python scripts/behavior_map.py --write
            python -m graphify update .
        }
        return
    }
    if ($Stage -eq 'All') {
        Use-DataAccount { Invoke-Portrait; & $Gradle ktlintCheck test --rerun jacocoTestReport installDist }
        Frontend @('run','lint')
        Frontend @('run','typecheck')
        Frontend @('run','build')
        Frontend @('test')
        Frontend @('audit','--audit-level=high')
        python scripts/advisories.py
    }
    # The containers mount erp/app/build/install and frontend/dist: rebuild them so a stage never tests a stale build.
    if ($Stage -in 'E2E','Operations') { Build-Erp }
    Start-Erp $project $WebPort
    Frontend @('exec','--','playwright','install','chromium')
    if ($Stage -ne 'Operations') {
        $pdfVenv = Join-Path (Get-Location).Path 'build/pdf-tests'
        $env:ERP_PDF_PYTHON = Join-Path $pdfVenv $(if ($IsWindows) { 'Scripts/python.exe' } else { 'bin/python' })
        if (-not (Test-Path -LiteralPath $env:ERP_PDF_PYTHON)) { python -m venv $pdfVenv }
        & $env:ERP_PDF_PYTHON -m pip install --disable-pip-version-check --require-hashes --only-binary=:all: -r scripts/pdf-requirements.txt
        # The screen portrait reads the untouched demonstration, before any journey writes to it.
        $env:PLAYWRIGHT_JUNIT_OUTPUT_NAME = '../reports/portrait.xml'
        Frontend @('run','e2e','--','portrait.spec.ts')
        $env:PLAYWRIGHT_JUNIT_OUTPUT_NAME = '../reports/journeys.xml'
        # The history journey reads data left by Engineering after the API restarts.
        # The tag excludes both standalone specs: a regex alternation ('|') would be a pipe to npm.cmd on Windows.
        Frontend @('run','e2e','--','--grep-invert','@sozinho')
        docker compose -p $project restart api
        Wait-Endpoint "$env:WEB_ORIGIN/api/ready"
        $env:PLAYWRIGHT_JUNIT_OUTPUT_NAME = '../reports/history.xml'
        Frontend @('run','e2e','--','history.spec.ts')
    }
    if ($Stage -eq 'E2E') { return }
    # The restored API receives a bearer token from a separate client on the host.
    $recoveryTls = [IO.Directory]::CreateTempSubdirectory('erp-recovery-tls-').FullName
    $env:ERP_RECOVERY_TLS_DIR = $recoveryTls
    $env:ERP_RECOVERY_TLS_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $keyTool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/keytool' } else { 'keytool' }
    $keyStore = Join-Path $recoveryTls 'loopback.p12'
    $certificate = Join-Path $recoveryTls 'loopback.pem'
    & $keyTool -genkeypair -alias recovery -keyalg RSA -keysize 3072 -validity 1 -dname 'CN=127.0.0.1' -ext 'SAN=IP:127.0.0.1' -ext 'EKU=serverAuth' -storetype PKCS12 -keystore $keyStore -storepass:env ERP_RECOVERY_TLS_PASSWORD
    & $keyTool -exportcert -rfc -alias recovery -keystore $keyStore -storepass:env ERP_RECOVERY_TLS_PASSWORD -file $certificate
    $env:NODE_EXTRA_CA_CERTS = $certificate
    $env:PLAYWRIGHT_JUNIT_OUTPUT_NAME = Join-Path (Get-Location).Path 'reports/operations.xml'
    Frontend @('run','e2e','--','--config','operations/playwright.config.ts')
    if ($Stage -eq 'Operations') { return }
    python scripts/acceptance.py
    python scripts/behavior_map.py
    python scripts/inventory.py --check
    python scripts/catalog.py
    python scripts/test_coverage.py
    if ($Base) { python scripts/coverage.py --base $Base } else { python scripts/coverage.py }
} finally {
    try { docker compose -p $project --profile recovery down -v --remove-orphans }
    finally {
        if ($recoveryTls) {
            $env:NODE_EXTRA_CA_CERTS = $originalExtraCa
            $env:ERP_RECOVERY_TLS_DIR = $null
            $env:ERP_RECOVERY_TLS_PASSWORD = $null
            foreach ($file in 'loopback.p12','loopback.pem') { [IO.File]::Delete((Join-Path $recoveryTls $file)) }
            [IO.Directory]::Delete($recoveryTls)
        }
    }
}
