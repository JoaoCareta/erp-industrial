package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.RoundingMode
import java.util.UUID

/** Replays the numeric controls of ERP_Fabrica_Master_Menus_Completos.xlsx. Catalog labels and identities are synthetic. */
@SpringBootTest
@AutoConfigureMockMvc
class WorkbookOperationsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val db: JdbcTemplate,
    private val json: ObjectMapper,
    private val catalog: CatalogService,
    private val sheets: SheetService,
) {
    private val actor = UUID.randomUUID()
    private val group = "workbook-$actor"
    private val plant = "unit-$actor"
    private val root = "/api/units/$plant"
    private val admin = jwt().jwt { it.subject(actor.toString()).issuer(System.getenv("OIDC_ISSUER")) }

    @BeforeEach fun isolateFactory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            actor,
            group,
            System.getenv("OIDC_ISSUER"),
            actor.toString(),
            "Conferência do ensaio",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, actor)
    }
    private fun item(kind: Kind, label: String, category: UUID? = null, unit: UUID? = null) = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), label, "contagem", categoryId = category, unitId = unit),
        null,
    ).id
    private val plates by lazy { item(Kind.UNIT, "Placa") }
    private val boxes by lazy { item(Kind.UNIT, "Caixa") }
    private val category by lazy { item(Kind.CATEGORY, "Materiais de ensaio") }
    private fun material(label: String, unit: UUID = plates) = item(Kind.MATERIAL, label, category, unit)
    private fun publish(product: UUID, pieces: List<PieceLine>, materials: List<MaterialLine> = emptyList()) {
        val draft = sheets.create(GroupId(group), product, Sheet(pieces, materials))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia de ensaio"))
    }
    private fun get(path: String): JsonNode {
        val response = mvc.get("$root/$path") { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }
    private fun put(path: String, body: Any? = null, status: Int = 200): JsonNode {
        val response = mvc.put("$root/$path") {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun opening(material: UUID, unit: UUID, quantity: String) =
        put("stock/materials/$material/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to quantity))

    // The ERP material ledger stores six decimal places. Excel may save 150 × 0.0164 as 2.4600000000000004.
    private fun quantity(cell: String) = workbookNumber(cell).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    private fun count(cell: String) = workbookNumber(cell).intValueExact()
    private fun sourcePieces() = (7..18).map { row ->
        // Estrutura Roteiros!D55:K66 and Kanban!D7:G18 reference the dismantled variant.
        val steps = if (row == 18) {
            listOf(RouteStep("Checklist"), RouteStep("Embalagem Final"), RouteStep("Etiquetagem"))
        } else {
            listOf(RouteStep("Corte Laser"), RouteStep("Limpeza"), RouteStep("Emb. Parcial"))
        }
        PieceLine(item(Kind.PART, "Componente ${row - 6}"), count("5!E$row"), steps)
    }

    @Test fun sourceOrderReconcilesRequirementsAndAllTwelveRouteCards() {
        // BOM!B9:G9,S9:T9 and Lancamento OS!D5:X5. Green stock!A15 is DF; the sheet requires UF.
        val white = material("Placa A")
        val red = material("Placa B")
        val greenUf = material("Placa C tipo UF")
        val greenDf = material("Placa C tipo DF")
        val box = material("Caixa A", boxes)
        val product = item(Kind.PRODUCT, "Kit de ensaio desmontado")
        val pieces = sourcePieces()
        val perKit = mapOf(white to quantity("3!C9"), red to quantity("3!E9"), greenUf to quantity("3!G9"), box to quantity("3!T9"))
        publish(product, pieces, perKit.map { (id, q) -> MaterialLine(id, if (id == box) boxes else plates, q.toBigDecimal()) })
        opening(white, plates, quantity("9!B14"))
        opening(red, plates, quantity("9!B13"))
        opening(greenDf, plates, quantity("9!B15"))
        opening(box, boxes, quantity("9!B10"))
        val order = "production-orders/${UUID.randomUUID()}"
        val created = put(order, mapOf("productId" to product, "version" to 1, "quantity" to count("4!D5")))
        val required = created["materials"].associate { it["materialId"].stringValue() to it["required"].stringValue() }
        assertEquals(
            mapOf(
                white.toString() to quantity("4!G5"),
                red.toString() to quantity("4!I5"),
                greenUf.toString() to quantity("4!K5"),
                box.toString() to quantity("4!X5"),
            ),
            required,
        )
        put("$order/release", status = 409)
        assertTrue(get("production-orders/kanban").isEmpty)
        assertEquals("0", get("stock/materials/$white")["reserved"].stringValue())
        assertEquals(quantity("9!B15"), get("stock/materials/$greenDf")["available"].stringValue())

        // Sensitivity case: supply exactly the missing UF quantity on its own UUID; the source has no corresponding receipt.
        opening(greenUf, plates, quantity("4!K5"))
        put("$order/release")
        val weekly = get("planning/weekly")["rows"].associateBy { it["materialId"].stringValue() }
        val funded = mapOf(white to "9!B14", red to "9!B13", greenDf to "9!B15", greenUf to "4!K5", box to "9!B10")
        for ((id, free) in mapOf(white to "470", red to "480.0005", greenDf to "500", greenUf to "0", box to "850")) {
            val row = weekly.getValue(id.toString())
            assertEquals(quantity(funded.getValue(id)), row["physical"].stringValue())
            assertEquals(required[id.toString()] ?: "0", row["reserved"].stringValue())
            assertEquals(free, row["available"].stringValue())
            assertEquals("0", row["consumed"].stringValue())
        }
        val stages = get("dashboard/current/stages")["rows"].toList()
        val cut = stages.single { it["stage"].isString && it["stage"].stringValue() == "Corte Laser" }
        val checklist = stages.single { it["stage"].isString && it["stage"].stringValue() == "Checklist" }
        assertEquals(11, cut["cardCount"].intValue())
        assertEquals(1, checklist["cardCount"].intValue())
        val sourceCards = (7..18).map { count("5!F$it") }
        assertEquals(sourceCards.dropLast(1).sum().toString(), cut["quantity"].stringValue())
        assertEquals(sourceCards.last().toString(), checklist["quantity"].stringValue())
        val cards = (cut["cards"].toList() + checklist["cards"].toList()).sortedBy { it["pieceIndex"].intValue() }
        assertEquals(sourceCards.map(Int::toString), cards.map { it["quantity"].stringValue() })
        assertEquals("0", stages.single { it["stage"].isNull }["quantity"].stringValue())
    }

    @Test fun suppliedPurchaseMatchesStockAndZeroBinsDistinguishTheApprovedAlertRule() {
        // Compras MP!B4:D4; Estoque MP!B4:H5; Dashboard!E5:G6. Supplier identity is omitted.
        val raw = material("MDF de ensaio")
        val paint = material("Tinta de ensaio")
        put(
            "purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to raw,
                "unitId" to plates,
                "quantity" to quantity("7!C4"),
                "amount" to quantity("7!D4"),
                "date" to "2026-11-01",
                "supplier" to "Fornecedor do ensaio",
            ),
        )
        val week = get("planning/weekly")["rows"].associateBy { it["materialId"].stringValue() }
        val stock = week.getValue(raw.toString())
        assertEquals(
            listOf(quantity("9!E4"), "0", quantity("9!E4"), quantity("9!F4")),
            listOf("physical", "reserved", "available", "consumed").map { stock[it].stringValue() },
        )
        assertEquals(0, workbookNumber("9!H4").compareTo(get("purchases/summary?materialId=$raw")["average"].stringValue().toBigDecimal()))
        assertFalse(stock["reorder"].booleanValue())
        val empty = week.getValue(paint.toString())
        assertEquals(quantity("9!E5"), empty["available"].stringValue())
        assertEquals(quantity("9!F5"), empty["consumed"].stringValue())
        assertFalse(empty["reorder"].booleanValue())
        assertTrue(get("dashboard/current/materials")["rows"].isEmpty)
        // Terceiro dia, T2-02: without a threshold the date simulation follows the weekly summary (0 against 0 is enough
        // stock); the sheet's <= comparison (9!G5 "REPOR") is reproduced when the period consumption is typed as the threshold.
        val simulation = "planning/replenishment?material=$paint&from=2026-11-01&until=2026-11-07&basis=physical"
        assertFalse(get(simulation)["reorder"].booleanValue())
        assertTrue(get("$simulation&threshold=${quantity("9!F5")}")["reorder"].booleanValue())
    }

    @Test fun materializedCapacityMatchesTheFiveZeroBinsInTheSource() {
        // Analise Capacidade!C5:E9,H6 and Dashboard!B22. Kanban!E4:F6 has no usable counts.
        val product = item(Kind.PRODUCT, "Kit de cinco componentes")
        val required = (5..9).map { count("13!C$it") }
        publish(product, required.mapIndexed { i, n -> PieceLine(item(Kind.PART, "Peça ${i + 1}"), n, listOf(RouteStep("Montagem"))) })
        val detail = get("planning/products/$product/versions/1/capacity")
        assertEquals(required, detail["parts"].toList().map { it["perKit"].intValue() })
        assertEquals((5..9).map { count("13!D$it") }, detail["parts"].toList().map { it["ready"].intValue() })
        assertEquals((5..9).map { count("13!E$it") }, detail["parts"].toList().map { it["kits"].intValue() })
        assertEquals(count("13!H6"), detail["kits"].intValue())
        val summary = get("dashboard/current/assembly")["rows"].single()
        assertEquals(count("1!B22"), summary["kits"].intValue())
        assertEquals(5, summary["limitingParts"].size())
    }

    @Test fun completingFiveSourceCardsMatchesTheRecalculatedBottleneckUntilASeparation() {
        // In the recalculated workbook copy only statuses G7,G9,G11,G13,G17 change to "Concluido".
        // The generic product in capacity rows 5–9 uses these five common parts. The source OS requires twelve.
        val productionKit = item(Kind.PRODUCT, "Variante de doze componentes")
        val capacityKit = item(Kind.PRODUCT, "Kit de componentes compartilhados")
        val source = sourcePieces()
        val selectedRows = listOf(7, 9, 11, 13, 17)
        val parts = selectedRows.mapIndexed { index, row ->
            PieceLine(source[row - 7].partId, count("13!C${index + 5}"), listOf(RouteStep("Montagem")))
        }
        publish(productionKit, source)
        publish(capacityKit, parts)
        val producing = "production-orders/${UUID.randomUUID()}"
        put(producing, mapOf("productId" to productionKit, "version" to 1, "quantity" to count("4!D5")))
        put("$producing/release")
        for (row in selectedRows) {
            val piece = row - 7
            for (step in source[piece].steps.indices) {
                put(
                    "$producing/reports/${UUID.randomUUID()}",
                    mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to count("5!F$row"), TOOK),
                )
            }
        }
        val path = "planning/products/$capacityKit/versions/1/capacity"
        val capacity = get(path)
        val ready = capacity["parts"].toList()
        assertEquals((5..9).map { workbookNumber("13!D$it", "completedParts").intValueExact() }, ready.map { it["ready"].intValue() })
        assertEquals((5..9).map { workbookNumber("13!E$it", "completedParts").intValueExact() }, ready.map { it["kits"].intValue() })
        val sourceMaximum = workbookNumber("13!H6", "completedParts").intValueExact()
        assertEquals(sourceMaximum, capacity["kits"].intValue())
        val panel = get("dashboard/current/assembly")["rows"]
        assertEquals(
            workbookNumber("1!B22", "completedParts").intValueExact(),
            panel.single {
                it["productId"].stringValue() ==
                    capacityKit.toString()
            }["kits"].intValue(),
        )
        assertEquals(0, panel.single { it["productId"].stringValue() == productionKit.toString() }["kits"].intValue())

        // Approved free-stock basis: committing a kit changes remaining capacity before physical assembly.
        val assemblyOrder = UUID.randomUUID()
        put("production-orders/$assemblyOrder", mapOf("productId" to capacityKit, "version" to 1, "quantity" to 1))
        put("production-orders/$assemblyOrder/release")
        put("planning/orders/$assemblyOrder/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        assertEquals(sourceMaximum - 1, get(path)["kits"].intValue())
    }
}
