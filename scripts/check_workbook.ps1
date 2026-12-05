param(
    [Parameter(Mandatory)][string]$Workbook,
    [string]$Fixture = (Join-Path $PSScriptRoot '../erp/app/src/test/resources/workbook-oracle.json'),
    [string]$Report = (Join-Path $PSScriptRoot '../reports/workbook-oracle.json')
)
# Compare industrial cells with desktop Excel, including formulas that cannot be evaluated from saved caches.
$ErrorActionPreference = 'Stop'
$source = (Resolve-Path -LiteralPath $Workbook).Path
$reference = Get-Content -LiteralPath $Fixture -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable
$hash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
if ($hash -ne $reference.sourceSha256) { throw "O SHA-256 difere da edição de referência: $hash" }
$reportFile = [IO.Path]::GetFullPath($Report)
if ($reportFile -in @($source, (Resolve-Path -LiteralPath $Fixture).Path)) { throw 'Use um arquivo separado para o relatório.' }

function Get-Cell($Book, [string]$Key) {
    if ($Key -notmatch '^(\d+)!([A-Z]{1,3}[1-9]\d*)$') { throw "Endereço inválido: $Key" }
    $index = [int]$Matches[1]
    $address = $Matches[2]
    $sheet = $Book.Worksheets.Item($index+1)
    if (-not $sheet.Name.StartsWith("$index.")) { throw "Aba incompatível: $($sheet.Name)" }
    return $sheet.Range($address)
}
function Get-CellValue($Cell) {
    $value = $Cell.Value2
    if ($null -eq $value -or $value -is [string] -or $value -is [bool]) { return $value }
    # Excel stores at most 15 significant decimal digits. Normalize binary tails before comparing.
    if ($value -is [double]) {
        return [decimal]::Parse($value.ToString('G15',[cultureinfo]::InvariantCulture),
            [Globalization.NumberStyles]::Float,[cultureinfo]::InvariantCulture)
    }
    if ($Cell.Text.StartsWith('#')) {
        # COM returns a VT_ERROR as an integer. The low word is independent of the display language.
        $code = ([int]$value) -band 65535
        $errors = @{2000='#NULL!';2007='#DIV/0!';2015='#VALUE!';2023='#REF!';2029='#NAME?';2036='#NUM!';2042='#N/A'}
        return ($errors[$code] ?? "EXCEL_ERROR_$code")
    }
    return $value
}
function Set-Input($Book, [string]$Key, $Value) {
    $target = Get-Cell $Book $Key
    if ($Value -is [System.Collections.IDictionary]) {
        if ($Value.Contains('from')) {
            $copied = (Get-Cell $Book $Value.from).Value2
            if ($copied -is [string]) { $target.Value2 = $copied }
            else { $target.Formula = [Convert]::ToString($copied,[cultureinfo]::InvariantCulture) }
        }
        elseif ($Value.Contains('formulaFrom')) { $target.FormulaR1C1 = (Get-Cell $Book $Value.formulaFrom).FormulaR1C1 }
        elseif ($Value.Contains('unmergeAndSet')) {
            $target.MergeArea.UnMerge()
            $target.Formula = [Convert]::ToString($Value.unmergeAndSet,[cultureinfo]::InvariantCulture)
        }
        elseif ($Value.Contains('date')) {
            $date = [datetime]::ParseExact($Value.date,'yyyy-MM-dd',[cultureinfo]::InvariantCulture)
            $target.Formula = $date.ToOADate().ToString([cultureinfo]::InvariantCulture)
        }
        else { throw "Entrada inválida em $Key" }
    } elseif ($Value -is [string]) { $target.Value2 = $Value }
    else { $target.Formula = [Convert]::ToString($Value,[cultureinfo]::InvariantCulture) }
}
$results = [ordered]@{sourceSha256=$hash; excelVersion=''; excelBuild=''; sheets=@(); scenarios=[ordered]@{}; differences=@()}
$excel=$null
$book=$null
try {
    $excel=New-Object -ComObject Excel.Application
    $excel.Visible=$false
    $excel.DisplayAlerts=$false
    $excel.AskToUpdateLinks=$false
    $excel.AutomationSecurity=3
    $excel.EnableEvents=$false
    $results.excelVersion=$excel.Version
    $results.excelBuild=$excel.Build
    foreach ($entry in $reference.scenarios.GetEnumerator()) {
        $book=$excel.Workbooks.Open($source,0,$true)
        if (-not $book.ReadOnly) { throw 'Falha ao abrir para leitura.' }
        foreach ($inputCell in $entry.Value.inputs.GetEnumerator()) { Set-Input $book $inputCell.Key $inputCell.Value }
        $excel.CalculateFullRebuild()
        if ($entry.Key -eq 'original') {
            foreach ($sheet in $book.Worksheets) {
                $formulaCount=0
                $errorCells=0
                # SpecialCells returns HRESULT 0x800A03EC for an empty selection.
                try { $formulaCount=$sheet.UsedRange.SpecialCells(-4123).CountLarge }
                catch [System.Runtime.InteropServices.COMException] { if ($_.Exception.HResult -ne -2146827284) { throw } }
                try { $errorCells=$sheet.UsedRange.SpecialCells(-4123,16).CountLarge }
                catch [System.Runtime.InteropServices.COMException] { if ($_.Exception.HResult -ne -2146827284) { throw } }
                $results.sheets+=@{name=$sheet.Name; formulas=$formulaCount; errors=$errorCells}
            }
        }
        $actual=[ordered]@{}
        foreach ($expected in $entry.Value.cells.GetEnumerator()) {
            $value=Get-CellValue (Get-Cell $book $expected.Key)
            $actual[$expected.Key]=$value
            $match = if ($null -eq $expected.Value) { $null -eq $value }
                elseif ($expected.Value -is [string]) { $value -is [string] -and $value -ceq $expected.Value }
                else { $null -ne $value -and $value -isnot [string] -and [decimal]$value -eq [decimal]$expected.Value }
            if (-not $match) {
                $results.differences+=@{scenario=$entry.Key;cell=$expected.Key;expected=$expected.Value;actual=$value}
            }
        }
        $results.scenarios[$entry.Key]=$actual
        $book.Close($false)
        $book=$null
    }
} finally {
    if ($book) { $book.Close($false) }
    if ($excel) { $excel.Quit(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($excel) }
}
if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $hash) { throw 'A origem mudou durante a conferência.' }
[void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($reportFile))
$results | ConvertTo-Json -Depth 9 | Set-Content -LiteralPath $reportFile -Encoding utf8
$cells=($results.scenarios.Values | ForEach-Object { $_.Count } | Measure-Object -Sum).Sum
Write-Output "$cells comparações, $($results.scenarios.Count) cenários, $($results.differences.Count) divergências. $reportFile"
if ($results.differences.Count) { throw 'Células divergentes. Consulte o relatório.' }
