package erp

import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

private val workbookScenarios by lazy {
    val fixture = checkNotNull(object {}.javaClass.getResourceAsStream("/workbook-oracle.json"))
    fixture.use { JsonMapper.builder().build().readTree(it).get("scenarios") }
}

/** Expected numeric result recalculated in Excel for an address of the form "sheetNumber!A1". */
fun workbookNumber(cell: String, scenario: String = "original"): BigDecimal {
    val value = workbookScenarios.path(scenario).path("cells").path(cell)
    require(value.isNumber) { "Missing numeric workbook reference: $scenario/$cell" }
    return value.asString().toBigDecimal()
}
