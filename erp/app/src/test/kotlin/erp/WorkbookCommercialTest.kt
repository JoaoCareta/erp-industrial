package erp

import erp.access.api.PlantDirectory
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import java.time.LocalDate
import java.util.UUID

/** Numeric controls come from the workbook. Only the explicitly configured Excel scenarios supply missing inputs. */
@SpringBootTest
@AutoConfigureMockMvc
class WorkbookCommercialTest @Autowired constructor(
    private val mvc: MockMvc,
    private val db: JdbcTemplate,
    private val json: ObjectMapper,
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val calendar: PlantDirectory,
) {
    private val actor = UUID.randomUUID()
    private val group = "book-$actor"
    private val plant = "factory-$actor"
    private val admin = jwt().jwt { it.subject(actor.toString()).issuer(System.getenv("OIDC_ISSUER")) }
    private val plate by lazy { item(Kind.UNIT, "Placa") }
    private val category by lazy { item(Kind.CATEGORY, "Matéria-prima de teste") }
    private val product by lazy { item(Kind.PRODUCT, "Produto de teste") }
    private val purchaseDate = excelDate("7!A4")

    @BeforeEach fun isolateFactory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            actor,
            group,
            System.getenv("OIDC_ISSUER"),
            actor.toString(),
            "Gestão de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, actor)
    }

    private fun excelDate(cell: String): LocalDate = LocalDate.of(1899, 12, 30).plusDays(workbookNumber(cell).longValueExact())
    private fun item(kind: Kind, name: String, unitId: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", unitId = unitId, categoryId = unitId?.let { category }),
        null,
    ).id

    private fun publish(pieces: List<PieceLine>, materials: List<MaterialLine> = emptyList()) {
        val draft = sheets.create(GroupId(group), product, Sheet(pieces, materials))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia de teste"))
    }

    private fun call(method: HttpMethod, path: String, body: Any? = null): JsonNode {
        val command = request(method, "/api/units/$plant/$path").with(admin)
        if (body != null) command.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))
        val response = mvc.perform(command).andReturn().response
        assertEquals(200, response.status, "$method $path: ${response.contentAsString}")
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun get(path: String) = call(HttpMethod.GET, path)
    private fun put(path: String, body: Any? = null) = call(HttpMethod.PUT, path, body)
    private fun purchase(material: UUID, unit: UUID, quantity: BigDecimal, amount: BigDecimal) = put(
        "purchases/${UUID.randomUUID()}",
        mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to quantity.toPlainString(),
            "amount" to amount.setScale(2).toPlainString(),
            "supplier" to "Fornecedor de teste",
            "date" to purchaseDate,
        ),
    )
    private fun originalPurchase(material: UUID) = purchase(material, plate, workbookNumber("7!C4"), workbookNumber("7!D4"))
    private fun period(metric: String, day: LocalDate) = get("dashboard/management/$metric?from=$day&until=$day")
    private fun amount(cell: String, scenario: String = "original") = workbookNumber(cell, scenario).setScale(2, HALF_UP).toPlainString()

    @Test fun purchaseSummaryFilterAndWeightedCostMatchThePurchasedMaterial() {
        val wood = item(Kind.MATERIAL, "Placa de teste", plate)
        originalPurchase(wood)
        val summary = "purchases/summary?materialId=$wood"
        val filtered = get("$summary&from=$purchaseDate&until=$purchaseDate")
        assertEquals(workbookNumber("7!J4", "compra").intValueExact(), filtered["quantity"].asString().toInt())
        assertEquals(amount("7!J5", "compra"), filtered["amount"].asString())
        assertEquals(amount("1!B6"), filtered["amount"].asString())
        assertEquals(amount("9!H4"), filtered["average"].asString())
        val stock = get("stock/materials/$wood")
        assertEquals(workbookNumber("9!E4").intValueExact(), stock["physical"].asString().toInt())
        assertEquals(workbookNumber("9!C4").intValueExact(), stock["movements"].single()["quantity"].asString().toInt())
        assertEquals("0.00", get("$summary&from=${purchaseDate.plusDays(1)}")["amount"].asString())
    }

    @Test fun lastSaleRowHasAValueAndEntersManagementOnDispatch() {
        val date = excelDate("10!A15")
        val quantity = workbookNumber("10!D15").intValueExact()
        val opening = workbookNumber("11!B4").intValueExact()
        put("sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to opening))
        call(HttpMethod.PATCH, "costs/channels/whatsapp", mapOf("active" to true))
        val saleId = UUID.randomUUID()
        val sale = put(
            "sales/$saleId",
            mapOf(
                "productId" to product,
                "date" to date,
                "channel" to "Canal de teste",
                "channelId" to "whatsapp",
                "quantity" to quantity,
                "unitPrice" to amount("10!E15"),
            ),
        )
        assertEquals(amount("10!F15", "venda"), sale["total"].asString())
        assertEquals(amount("1!B5"), period("sales", date)["total"].asString())
        assertEquals(opening, get("sales/products").single()["balance"]["physical"].intValue())
        val dispatchDate = date.plusDays(1)
        val dispatch = UUID.randomUUID()
        put("sales/$saleId/dispatches/$dispatch", mapOf("date" to dispatchDate, "quantity" to quantity))
        val recognized = period("sales", dispatchDate)
        assertEquals(amount("1!B5", "venda"), recognized["total"].asString())
        assertEquals(dispatch.toString(), recognized["entries"].single()["dispatchId"].asString())
        val balance = get("sales/products").single()["balance"]
        assertEquals(workbookNumber("11!D4").intValueExact(), balance["sold"].intValue())
        assertEquals(workbookNumber("11!E4").intValueExact(), balance["physical"].intValue())
        val adjustmentDate = date.plusDays(3)
        put(
            "sales/$saleId/dispatches/$dispatch/adjustments/${UUID.randomUUID()}",
            mapOf("date" to adjustmentDate, "quantity" to 1, "reason" to "Devolução comercial de teste"),
        )
        assertEquals("-${amount("10!E15")}", period("sales", adjustmentDate)["total"].asString())
        assertEquals(amount("1!B5", "venda"), period("sales", dispatchDate)["total"].asString())
    }

    @Test fun partialExternalServiceHasAValueWhileTheContractAwaitsCompletion() {
        publish(listOf(PieceLine(item(Kind.PART, "Componente de teste"), 1, listOf(RouteStep("Montagem")))))
        val order = UUID.randomUUID()
        put("production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to 100))
        put("production-orders/$order/release")
        val lot = "outsourcing/${UUID.randomUUID()}"
        val partial = LocalDate.of(2026, 11, 27)
        val complete = LocalDate.of(2026, 11, 30)
        put(
            lot,
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "quantity" to 100,
                "date" to partial,
                "partner" to "Terceiro de teste",
                "unitPrice" to "2",
            ),
        )
        fun receive(path: String, day: LocalDate, delivered: Int) = put(
            path,
            mapOf(
                "date" to day,
                "returned" to delivered,
                "lost" to 0,
                "note" to "Conferência de teste",
            ),
        )
        val first = receive("$lot/returns/${UUID.randomUUID()}", partial, 95)
        assertEquals(workbookNumber("8!I4", "terceiro_parcial").intValueExact(), first["pending"].intValue())
        assertEquals(0, first["deliveries"].single()["lost"].intValue())
        assertEquals(amount("8!K4", "terceiro_parcial"), first["serviceOnReturned"].asString())
        assertEquals(amount("1!B7"), period("outsourcing", partial)["total"].asString())
        val last = "$lot/returns/${UUID.randomUUID()}"
        val closed = receive(last, complete, 5)
        receive(last, complete, 5)
        assertEquals(workbookNumber("8!I4", "terceiro_final").intValueExact(), closed["pending"].intValue())
        assertEquals(amount("8!K4", "terceiro_final"), closed["serviceOnReturned"].asString())
        val recognized = period("outsourcing", complete)
        assertEquals(amount("1!B7", "terceiro_final"), recognized["total"].asString())
        assertEquals(1, recognized["entries"].size())
    }

    @Test fun costOfIntermediateAndChannelPricesUseAllPricedMaterials() {
        val wood = item(Kind.MATERIAL, "Placa de teste", plate)
        val litre = item(Kind.UNIT, "Litro")
        val paint = item(Kind.MATERIAL, "Tinta de teste", litre)
        val boxUnit = item(Kind.UNIT, "Caixa")
        val box = item(Kind.MATERIAL, "Embalagem de teste", boxUnit)
        publish(
            listOf(PieceLine(item(Kind.PART, "Peça de teste"), 1, listOf(RouteStep("Conferência")))),
            listOf(
                MaterialLine(wood, plate, BigDecimal.ONE),
                MaterialLine(paint, litre, "0.1".toBigDecimal()),
                MaterialLine(box, boxUnit, BigDecimal.ONE),
            ),
        )
        originalPurchase(wood)
        fun simulate(channel: String, colCommission: String, colTax: String, colMargin: String): JsonNode {
            fun percent(col: String) = workbookNumber("15!${col}4").movePointRight(2).stripTrailingZeros().toPlainString()
            return call(
                HttpMethod.POST,
                "costs/products/$product/versions/1/simulation",
                mapOf(
                    "method" to "average",
                    "stages" to listOf(mapOf("name" to "Conferência", "rate" to "60")),
                    "external" to "0",
                    "channel" to channel,
                    "commission" to percent(colCommission),
                    "tax" to percent(colTax),
                    "margin" to percent(colMargin),
                ),
            )
        }
        val incomplete = simulate("Site", "C", "D", "E")
        assertTrue(incomplete["materialTotal"].isNull)
        assertTrue(incomplete["price"].isNull)
        purchase(paint, litre, BigDecimal.ONE, "20".toBigDecimal())
        purchase(box, boxUnit, BigDecimal.ONE, BigDecimal.ONE)
        val website = simulate("Site", "C", "D", "E")
        assertEquals(amount("9!H5", "custo"), website["materials"][1]["unitCost"].asString().toBigDecimal().setScale(2).toPlainString())
        assertEquals(amount("12!D6", "custo"), website["labor"].asString())
        assertEquals(workbookNumber("12!E6", "custo").add(BigDecimal.ONE).setScale(2).toPlainString(), website["direct"].asString())
        assertEquals(amount("12!E6", "custo_completo"), website["materialTotal"].asString())
        assertEquals(amount("15!F4", "custo_completo"), website["price"].asString())
        assertEquals(amount("15!J4", "custo_completo"), simulate("Marketplace", "G", "H", "I")["price"].asString())
        assertEquals(amount("15!N4", "custo_completo"), simulate("Loja", "K", "L", "M")["price"].asString())
    }

    /** Composição, 1.4: a simulação usa o preço em uso de Compras: o digitado vale até uma compra de um dia mais recente. */
    @Test fun aTypedPricePricesAMaterialUntilANewerPurchase() {
        val wood = item(Kind.MATERIAL, "Placa do inventário", plate)
        publish(
            listOf(PieceLine(item(Kind.PART, "Peça de teste"), 1, listOf(RouteStep("Conferência")))),
            listOf(MaterialLine(wood, plate, BigDecimal.ONE)),
        )
        put("stock/materials/$wood/opening/${UUID.randomUUID()}", mapOf("unitId" to plate, "quantity" to "500"))
        fun unitCost() = call(
            HttpMethod.POST,
            "costs/products/$product/versions/1/simulation",
            mapOf("method" to "last", "stages" to listOf(mapOf("name" to "Conferência", "rate" to "0")), "external" to "0"),
        )["materials"].single()["unitCost"]
        assertTrue(unitCost().isNull)
        assertEquals("35.90", put("purchases/prices/$wood", mapOf("unitId" to plate, "unitPrice" to "35.9"))["unitPrice"].asString())
        val balance = get("stock/materials/$wood")
        assertEquals("35.90", balance["priceInUse"]["unitPrice"].asString())
        assertTrue(balance["showsCosts"].asBoolean())
        assertEquals("500", balance["physical"].asString())
        assertEquals(0, "35.90".toBigDecimal().compareTo(unitCost().asString().toBigDecimal()))
        purchase(wood, plate, BigDecimal.TEN, "140".toBigDecimal())
        assertEquals(0, "35.90".toBigDecimal().compareTo(unitCost().asString().toBigDecimal()))
        put(
            "purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to wood,
                "unitId" to plate,
                "quantity" to "10",
                "amount" to "140.00",
                "supplier" to "Fornecedor de teste",
                "date" to calendar.today(PlantId(plant)),
            ),
        )
        assertEquals(0, "14".toBigDecimal().compareTo(unitCost().asString().toBigDecimal()))
    }

    @Test fun laborUsesTheElevenLaserTimesOfTheUnassembledVariant() {
        // Columns D, F and H of "2. Estrutura Roteiros", rows 55–65. Row 66 has no laser operation.
        val steps = listOf(RouteStep("Corte Laser"), RouteStep("Limpeza"), RouteStep("Emb. Parcial"))
        val cutting = listOf(
            Triple(2, 49, 57), Triple(2, 68, 57), Triple(1, 16, 93), Triple(1, 30, 95),
            Triple(
                1,
                15,
                57,
            ),
            Triple(1, 56, 94), Triple(1, 33, 60), Triple(1, 49, 93), Triple(1, 52, 74), Triple(1, 70, 80), Triple(2, 61, 54),
        )
        val pieces = cutting.mapIndexed { i, (perKit, perPlate, minutes) ->
            LegacyCut(piecesPerPlate = perPlate, minutesPerCut = minutes.toBigDecimal())
                .line(PieceLine(item(Kind.PART, "Peça ${i + 1}"), perKit, steps))
        } +
            PieceLine(
                item(Kind.PART, "Conferência"),
                1,
                listOf(RouteStep("Checklist"), RouteStep("Embalagem Final"), RouteStep("Etiquetagem")),
            )
        val missing = item(Kind.MATERIAL, "Insumo sem compra", plate)
        publish(pieces, listOf(MaterialLine(missing, plate, BigDecimal.ONE)))
        fun quoteAtHourlyRate(rate: String): JsonNode {
            val stages = pieces.flatMap { it.steps }.map { it.name }.distinct().map { mapOf("name" to it, "rate" to rate) }
            return call(
                HttpMethod.POST,
                "costs/products/$product/versions/1/simulation",
                mapOf(
                    "method" to "average",
                    "stages" to stages,
                    "external" to "0",
                    "channel" to "Loja",
                    "commission" to "0",
                    "tax" to "0",
                    "margin" to "0",
                ),
            )
        }
        assertEquals(amount("12!D7", "custo"), quoteAtHourlyRate("0")["labor"].asString())
        val quote = quoteAtHourlyRate(workbookNumber("12!B3", "mao_de_obra").toPlainString())
        val laserMinutes = quote["stages"].first { it["name"].asString() == "Corte Laser" }["minutes"].asString().toBigDecimal()
        assertEquals(workbookNumber("12!C7", "custo").setScale(9, HALF_UP), laserMinutes.setScale(9, HALF_UP))
        assertEquals(amount("12!D7", "mao_de_obra"), quote["labor"].asString())
        assertTrue(quote["direct"].isNull)
    }
}
