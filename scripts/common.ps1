$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
Set-Location (Split-Path $PSScriptRoot)
$Gradle = if ($IsWindows) { '.\gradlew.bat' } else { './gradlew' }
$Npm = if ($IsWindows) { 'npm.cmd' } else { 'npm' }
function Frontend([string[]]$Arguments) {
    Push-Location frontend
    try { & $Npm @Arguments } finally { Pop-Location }
}
function Wait-Endpoint([string]$Url) {
    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        try { Invoke-RestMethod -Uri $Url -TimeoutSec 4 | Out-Null; return }
        catch { Start-Sleep -Seconds 2 }
    }
    throw "Serviço indisponível em $Url"
}
# As migrações de uma revisão: db/ e seed/, estejam na raiz ou em módulos, juntos na raiz única que Migrations aceita.
function Expand-Migrations([string]$Revision, [string]$Workspace) {
    $source = "$Workspace/recent"
    git archive --format=zip --output="$source.zip" $Revision
    Expand-Archive -Force "$source.zip" $source
    $resources = "$Workspace/resources".Replace('\', '/')
    if (Test-Path -LiteralPath $resources) { throw "$resources já existe" }
    foreach ($folder in @(Get-Item "$source/src/main/resources", "$source/*/*/src/main/resources" -ErrorAction Ignore)) {
        foreach ($file in Get-ChildItem -LiteralPath $folder.FullName -Recurse -File) {
            $name = [IO.Path]::GetRelativePath($folder.FullName, $file.FullName)
            if ($name -notmatch '^(db|seed)[\\/]') { continue }
            $target = Join-Path $resources $name
            if (Test-Path -LiteralPath $target) { throw "$name aparece em mais de um módulo de $Revision" }
            New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
            Copy-Item -LiteralPath $file.FullName $target
        }
    }
    if (-not (Test-Path "$resources/db")) { throw "Nenhum db/ em $Revision" }
    return $resources
}
function Build-Erp {
    & $Gradle installDist
    Frontend @('run','build')
}
function Start-Erp([string]$Project, [int]$Port) {
    docker compose -p $Project up -d api identity web
    docker compose -p $Project restart api
    Wait-Endpoint "http://localhost:$Port/api/ready"
    Wait-Endpoint "http://localhost:$Port/auth/realms/industrial/.well-known/openid-configuration"
}
