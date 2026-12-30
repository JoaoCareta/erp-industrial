package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.TYPED_DECIMALS_REFUSAL
import erp.shared.kernel.Text
import erp.stock.api.NegativeStock
import erp.stock.api.production.PartDemand
import erp.stock.api.production.StockPart
import erp.stock.application.StockWentNegative
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/**
 * Composição, Fase 7: a baixa automática do material no apontamento, com a Vila Natalina 2 do plano na fábrica eduk semeada.
 * O Chalé leva a placa pintada no corte (33 por placa) e 0,5 g de cola na montagem; a Casinha, a placa no corte (49 por
 * placa); a caixa é item direto. Cadastros, fichas, saldo e OS nascem dentro da transação do teste.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class MaterialUseFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
    val db: JdbcTemplate,
    val negative: NegativeStock,
    val demand: PartDemand,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val gram by lazy { item(Kind.UNIT, "G") }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val glue by lazy { item(Kind.MATERIAL, "Cola", gram) }
    private val product by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val house by lazy { item(Kind.PART, "Casinha Branca") }

    private fun put(path: String, body: Any? = null): MockHttpServletResponse = mvc.put(path) {
        with(admin)
        if (body != null) {
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }.andReturn().response

    private fun post(path: String, body: Any): MockHttpServletResponse = mvc.post(path) {
        with(admin)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andReturn().response

    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    private fun publishPart(part: Item, perPlate: Int, steps: List<String>, vararg others: PartInput) {
        val sheet = cutPart(painted, perPlate, others.toList(), steps.drop(1).map(::RouteStep))
        val draft = parts.create(group, part.id, sheet)
        parts.publish(group, part.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    /** A Vila Natalina 2: 1 Chalé (placa no corte, cola na montagem), 2 Casinhas (placa no corte) e a caixa direta. */
    private fun publishVillage() {
        publishPart(chalet, 33, listOf("Corte Laser", "Montagem"), PartInput(glue.id, gram.id, "0.5".toBigDecimal(), "Montagem"))
        publishPart(house, 49, listOf("Corte Laser"))
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
        )
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    private fun create(kits: Int): String {
        val id = UUID.randomUUID()
        ok(put("$orders/$id", mapOf("productId" to product.id, "version" to 1, "quantity" to kits)))
        return "$orders/$id"
    }

    private fun stockOf(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun balance(material: Item) =
        read("$units/stock/materials/${material.id}").let { b -> listOf("physical", "reserved", "available").map { b[it].stringValue() } }

    private fun report(order: String, piece: Int, step: Int, done: Int, adjustment: Pair<Item, String>? = null) = put(
        "$order/reports/${UUID.randomUUID()}",
        mapOf(
            "pieceIndex" to piece,
            "stepIndex" to step,
            "quantity" to done,
            "consumption" to adjustment?.let { (material, quantity) -> mapOf("materialId" to material.id, "quantity" to quantity) },
            TOOK,
        ),
    )

    private fun used(order: String) = read("$order/execution")["materials"].values().associate {
        it["name"].stringValue() to
            it["consumed"].stringValue()
    }

    /**
     * Composição, 7.2: o apontamento baixa sozinho o material da reserva da OS, na etapa marcada. 30 Chalés no corte levam um
     * corte inteiro (2 PL), 40 mais o segundo (mais 2 PL); 10 Chalés montados, 5 g de cola. A caixa, item direto, não sai.
     */
    @Test fun eachReportConsumesTheInputsOfItsStepFromTheReservation() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(report(order, 0, 0, 30))
        assertEquals(listOf("8", "8", "0"), balance(painted))
        ok(report(order, 0, 0, 40))
        ok(report(order, 0, 1, 10))
        assertEquals(
            listOf(listOf("6", "6", "0"), listOf("45", "45", "0"), listOf("100", "100", "0")),
            listOf(painted, glue, carton).map(::balance),
        )
        assertEquals(mapOf("Caixa" to "0", "Placa branca pintada" to "4", "Cola" to "5"), used(order))
    }

    /** A Vila só com a Casinha, 2 por kit: [inputs] e o corte da ficha dela, na versão seguinte da peça e do produto. */
    private fun publishHouse(sheet: PartSheet, perKit: Int = 2): Int {
        val part = parts.create(group, house.id, sheet)
        parts.publish(group, house.id, part.id, part.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        val kit = mapOf("pieces" to listOf(mapOf("partId" to house.id, "quantity" to perKit)), "materials" to emptyList<Any>())
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        return ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1))).intValue()
    }

    private fun yields(perPlate: Int) = PartSheet(
        listOf(PartInput(painted.id, plate.id, piecesPerUnit = perPlate, unitsPerCycle = 2)),
        listOf(RouteStep("Corte Laser")),
    )

    private fun released(version: Int, kits: Int): String {
        val order = "$orders/${UUID.randomUUID()}"
        ok(put(order, mapOf("productId" to product.id, "version" to version, "quantity" to kits)))
        ok(put("$order/release"))
        return order
    }

    /**
     * O insumo com rendimento, sem o bloco do laser, reserva e baixa pelo ciclo inteiro: 150 kits de 2 peças, 1 PL rende 49 e sai
     * de 2 em 2, são 4 ciclos (8 PL); as primeiras 98 peças levam 2 PL, e a 99ª abre o segundo ciclo.
     */
    @Test fun theInputWithAYieldIsReservedAndConsumedByTheWholeCycle() {
        stockOf(painted, plate, "20")
        val order = released(publishHouse(yields(49)), 150)
        assertEquals(listOf("20", "8", "12"), balance(painted))
        ok(report(order, 0, 0, 98))
        assertEquals(listOf("18", "6", "12"), balance(painted))
        ok(report(order, 0, 0, 1))
        assertEquals(listOf("16", "4", "12"), balance(painted))
    }

    /** Uma OS de 3 peças de uma placa que rende 237 reserva o ciclo inteiro: 2 PL. */
    @Test fun aSmallOrderReservesTheWholeCycle() {
        stockOf(painted, plate, "20")
        released(publishHouse(yields(237), perKit = 3), 1)
        assertEquals(listOf("20", "2", "18"), balance(painted))
    }

    /**
     * A OS aberta pelo bloco do laser, cujo roteiro gravado nem tem o campo "a cada" e ainda traz a marca do corte, segue com a
     * reserva e a baixa dela depois que a peça e o produto passam para outro rendimento.
     */
    @Test fun theOrderOpenedByTheLaserBlockKeepsItsNumbers() {
        stockOf(painted, plate, "20")
        val time = StepParameter(ParameterKind.TIME, "Limpeza", minutes = BigDecimal.ONE)
        val block = PartSheet(listOf(yieldInput(painted, 49)), listOf(RouteStep("Corte Laser", parameters = listOf(time))))
        val order = released(publishHouse(block), 150)
        val id = order.substringAfterLast('/')
        db.update("update production_order set pieces=replace(pieces,',\"every\":null}]','}],\"cutting\":true') where id=?", id)
        val recorded = db.one("select pieces from production_order where id=?", String::class.java, id)
        assertTrue("\"cutting\":true" in recorded && "every" !in recorded)
        publishHouse(yields(30))
        assertEquals(listOf("20", "8", "12"), balance(painted))
        ok(report(order, 0, 0, 98))
        assertEquals(listOf("18", "6", "12"), balance(painted))
        ok(report(order, 0, 0, 1))
        assertEquals(listOf("16", "4", "12"), balance(painted))
    }

    /** O previsto que o Kanban lê da OS, por material. */
    private fun planned(order: String, query: String) = read("$order/planned-materials?$query").values().associate {
        it["name"].stringValue() to it["quantity"].stringValue() + " " + it["unitCode"].stringValue()
    }

    /**
     * Economia: o Kanban lê o previsto exato de N concluídas e M perdidas na etapa, com a mesma conta da baixa automática. Com
     * 30 Chalés já cortados (um corte de 2 PL cobre 66), mais 3 não abrem corte; mais 30 e 10 perdidos abrem o segundo.
     */
    @Test fun theBoardReadsTheExactPlannedOfTheTypedPieces() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(report(order, 0, 0, 30))
        assertEquals(emptyMap<String, String>(), planned(order, "pieceIndex=0&stepIndex=0&quantity=3"))
        assertEquals(mapOf("Placa branca pintada" to "2 PL-$code"), planned(order, "pieceIndex=0&stepIndex=0&quantity=30&lost=10"))
        assertEquals(mapOf("Cola" to "5 G-$code"), planned(order, "pieceIndex=0&stepIndex=1&quantity=10"))
        val outside = mvc.get("$order/planned-materials?pieceIndex=0&stepIndex=9&quantity=1") { with(admin) }.andReturn()
        assertEquals(404, outside.response.status)
    }

    /** Separa [kits] unidades para a OS [order], no Planejamento. */
    private fun separate(order: String, kits: Int) = ok(
        put("$units/planning/orders/${order.substringAfterLast('/')}/separations/${UUID.randomUUID()}", mapOf("quantity" to kits)),
    )

    /** As [quantity] peças [part] que o Estoque conta, no inventário inicial ou num ajuste ([kind]), entram livres na pronta. */
    private fun countParts(part: Item, quantity: Int, kind: String = "opening") = ok(
        put(
            "$units/stock/parts/${part.id}/movements/${UUID.randomUUID()}",
            mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem"),
        ),
    )

    /**
     * A OS sem roteiro do produto separa 2 unidades: tira os 2 Chalés prontos que guarda e 4 Casinhas livres. Os Chalés da
     * separação não fecham unidade da OS, então as 4 Casinhas apontadas não levam caixa, e os 2 Chalés montados depois levam
     * as 2. Nos dois apontamentos o previsto lido antes é o que a baixa leva.
     */
    @Test fun thePlannedOfAnOrderWithASeparationIsWhatTheReportTakes() {
        val order = releasedVillage()
        receiveReady(order, 2, 0)
        countParts(house, 4)
        separate(order, 2)
        assertEquals(mapOf("Placa branca pintada" to "2 PL-$code"), planned(order, "pieceIndex=1&stepIndex=0&quantity=4"))
        ok(report(order, 1, 0, 4))
        assertEquals(mapOf("Caixa" to "0", "Placa branca pintada" to "2", "Cola" to "0"), used(order))
        ok(report(order, 0, 0, 2))
        assertEquals(mapOf("Cola" to "1 G-$code", "Caixa" to "2 CX-$code"), planned(order, "pieceIndex=0&stepIndex=1&quantity=2"))
        ok(report(order, 0, 1, 2))
        assertEquals(mapOf("Caixa" to "2", "Placa branca pintada" to "4", "Cola" to "1"), used(order))
    }

    /**
     * Composição, 7.2, e Economia: a OS liberada com falta baixa o que tem reservado; o que passar da reserva sai do saldo livre
     * e, sem os dois, o apontamento é aceito e o estoque fica negativo.
     */
    @Test fun withoutReservationNorFreeBalanceTheReportLeavesTheStockNegative() {
        publishVillage()
        stockOf(painted, plate, "6")
        stockOf(glue, gram, "60")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release", mapOf("withShortage" to true)))
        ok(report(order, 0, 0, 100))
        assertEquals(listOf("2", "2", "0"), balance(painted))
        ok(report(order, 1, 0, 98))
        assertEquals(listOf("0", "0", "0"), balance(painted))
        ok(report(order, 1, 0, 102))
        assertEquals(listOf("-4", "0", "-4"), balance(painted))
        ok(report(order, 0, 1, 100, glue to "1"))
        assertEquals(listOf("9", "0", "9"), balance(glue))
        assertEquals(listOf("0", "0", "0"), balance(carton))
        assertEquals(mapOf("Caixa" to "100", "Placa branca pintada" to "10", "Cola" to "51"), used(order))
    }

    /**
     * Composição, 7.3: o ajuste é opcional e tem sinal. A sobra (negativa) desconta do automático do apontamento e a perda
     * (positiva) sai a mais; a OS mostra o automático e o ajuste em separado (7.4).
     */
    @Test fun theOperatorAdjustsTheAutomaticUseWithALeftoverOrALoss() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(report(order, 0, 0, 33))
        ok(report(order, 0, 1, 10, glue to "-1"))
        assertEquals(listOf("46", "46", "0"), balance(glue))
        ok(report(order, 0, 1, 10, glue to "0.5"))
        assertEquals(listOf("40.5", "40.5", "0"), balance(glue))
        assertEquals(409, report(order, 0, 1, 2, glue to "-1.01").status)
        assertEquals(mapOf("Caixa" to "0", "Placa branca pintada" to "2", "Cola" to "9.5"), used(order))
        // Economia: o apontamento mostra o consumo real (o previsto mais o ajuste), e a mesma chave com o mesmo ajuste é repetição.
        val glued = read("$order/execution")["reports"].values().flatMap { it["consumption"].values() }
            .filter { it["materialId"].stringValue() == glue.id.toString() }.map { it["quantity"].stringValue() }
        assertEquals(listOf("4", "5.5"), glued.sorted())
        // Composição, 7.4: a OS mostra a baixa automática e os ajustes em separado.
        val glueUse = read("$order/execution")["materials"].values().single { it["name"].stringValue() == "Cola" }
        assertEquals(listOf("10", "-0.5", "9.5"), listOf("automatic", "adjusted", "consumed").map { glueUse[it].stringValue() })
        val key = "$order/reports/${UUID.randomUUID()}"
        val legacy = mapOf("materialId" to glue.id, "quantity" to "1")
        repeat(2) { ok(put(key, mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 1, "consumption" to legacy, TOOK))) }
        assertEquals(listOf("39", "39", "0"), balance(glue))
    }

    /**
     * Correção 1 da Fase 7: a perda soma à falta da OS. 100 Vilas com 6 de 10 PL: faltam 4. O corte dos 100 Chalés baixa 4 PL e
     * a perda de 2 PL na montagem leva as 2 que restavam: faltam 6. A chegada de 6 PL cobre a falta e o aviso some.
     */
    @Test fun theLossAddsToTheShortageAndTheArrivalCoversIt() {
        publishVillage()
        stockOf(painted, plate, "6")
        stockOf(glue, gram, "60")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release", mapOf("withShortage" to true)))
        fun shortage() = read(order)["shortages"]?.values()?.map { it["quantity"].stringValue() }
        assertEquals(listOf("4"), shortage())
        ok(report(order, 0, 0, 100))
        ok(report(order, 0, 1, 1, painted to "2"))
        assertEquals(listOf("6"), shortage())
        // Revisão final do PR #44: a liberação repetida responde a mesma falta da consulta, com a perda.
        assertEquals(listOf("6"), ok(put("$order/release"))["shortages"]?.values()?.map { it["quantity"].stringValue() })
        ok(put("$units/stock/materials/${painted.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to plate.id, "quantity" to "6")))
        assertEquals(null, shortage())
        assertEquals(listOf("6", "6", "0"), balance(painted))
    }

    private fun list(order: String, piece: Int, step: Int, done: Int, vararg used: Pair<Item, String>, key: UUID = UUID.randomUUID()) = put(
        "$order/reports/$key",
        mapOf(
            "pieceIndex" to piece,
            "stepIndex" to step,
            "quantity" to done,
            "consumption" to used.map { (material, quantity) -> mapOf("materialId" to material.id, "quantity" to quantity) },
            TOOK,
        ),
    )

    private fun error(response: MockHttpServletResponse, status: Int): String {
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)["error"].stringValue()
    }

    /** As linhas gravadas do apontamento [key]: material, previsto, real e custo. */
    private fun recorded(key: UUID) = db.queryForList(
        "select material_id,planned,actual,unit_cost from production_report_material where request_id=?",
        key,
    ).map { row -> listOf("material_id", "planned", "actual", "unit_cost").map { row[it]?.let(::plain) } }.toSet()

    private fun plain(value: Any) = (value as? java.math.BigDecimal)?.stripTrailingZeros()?.toPlainString() ?: value.toString()

    /**
     * Economia: o apontamento grava, por material, o previsto da baixa automática, o real da lista e o custo médio do momento.
     * 10 Chalés montados preveem 5 g de cola; o operador gastou 4 g e mais 1 caixa, fora do previsto. O material previsto que a
     * lista omite sai pelo previsto (a placa do corte), e o zero digitado não consome.
     */
    @Test fun reportStoresPlannedActualAndAverageCost() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        ok(put("$units/purchases/prices/${glue.id}", mapOf("unitId" to glue.value.unitId, "unitPrice" to "0.2")))
        val order = create(100)
        ok(put("$order/release"))
        val cut = UUID.randomUUID()
        ok(list(order, 0, 0, 30, key = cut))
        assertEquals(setOf(listOf(painted.id.toString(), "2", "2", null)), recorded(cut))
        val glued = UUID.randomUUID()
        ok(list(order, 0, 1, 10, glue to "4", carton to "1", key = glued))
        val expected = setOf(listOf(glue.id.toString(), "5", "4", "0.2"), listOf(carton.id.toString(), "0", "1", null))
        assertEquals(expected, recorded(glued))
        assertEquals(listOf(listOf("46", "46", "0"), listOf("99", "99", "0")), listOf(glue, carton).map(::balance))
        ok(list(order, 0, 1, 10, glue to "0"))
        assertEquals(listOf("46", "46", "0"), balance(glue))
        val shown = read("$order/execution")["reports"].values().first { it["requestId"].stringValue() == glued.toString() }
        assertEquals(
            setOf(glue.id.toString() to "4", carton.id.toString() to "1"),
            shown["consumption"].values().map {
                it["materialId"].stringValue() to it["quantity"].stringValue()
            }.toSet(),
        )
    }

    /**
     * Economia: o consumo além da reserva sai do livre e, sem livre, deixa o estoque negativo com alerta; o apontamento não
     * é recusado, e a repetição não baixa nem avisa de novo. A cola reservada são 50 g, e há 1 g livre; a lista leva 52 g.
     */
    @Test fun consumptionBeyondTheReserveGoesNegativeAndAlerts(events: ApplicationEvents) {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "51")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(list(order, 0, 0, 10))
        val key = UUID.randomUUID()
        repeat(2) { ok(list(order, 0, 1, 10, glue to "52", key = key)) }
        assertEquals(listOf("-1", "0", "-1"), balance(glue))
        val alert = negative.alerts(PlantId("eduk")).single { it.materialId == glue.id }
        assertEquals(listOf("-1", order.substringAfterLast('/')), listOf(alert.free.toString(), alert.orderId.toString()))
        assertEquals(1, events.stream(StockWentNegative::class.java).filter { it.materialId == glue.id }.count())
    }

    /** O consumo digitado tem até duas casas e não é negativo; o material não se repete e é da OS. */
    @Test fun theTypedConsumptionIsCheckedBeforeAnythingLeaves() {
        publishVillage()
        stockOf(glue, gram, "50")
        val order = create(100)
        ok(put("$order/release", mapOf("withShortage" to true)))
        assertEquals(Text.sentence(TYPED_DECIMALS_REFUSAL), error(list(order, 0, 0, 1, glue to "1.234"), 400))
        val format = "Informe o consumo real de cada material em até duas casas decimais"
        assertEquals(Text.sentence(format), error(list(order, 0, 0, 1, glue to "-1"), 400))
        assertEquals("Material repetido no apontamento.", error(list(order, 0, 0, 1, glue to "1", glue to "2"), 409))
        assertEquals("Material ausente na ficha da OS.", error(list(order, 0, 0, 1, product to "1"), 409))
        val noMaterial = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1, "consumption" to listOf(mapOf("quantity" to "1")))
        assertEquals(
            "Informe o material e a quantidade de cada consumo.",
            error(put("$order/reports/${UUID.randomUUID()}", noMaterial), 400),
        )
        assertEquals(listOf("50", "50", "0"), balance(glue))
    }

    private fun JsonNode.texts(vararg fields: String) = fields.map { this[it]?.takeUnless(JsonNode::isNull)?.asString() }

    /**
     * Composição, 7.1: a OS copia de cada peça os insumos com a etapa "Consumido em": a placa no corte, pelas peças por placa
     * e as 2 placas de cada corte; a cola na montagem, por peça. A caixa, item direto, não é insumo de peça.
     */
    @Test fun theOrderCopiesTheInputsOfEachPartWithTheirStep() {
        publishVillage()
        val pieces = read(create(100))["pieces"]
        val fields = arrayOf("materialId", "step", "perPiece", "piecesPerPlate", "platesPerCut")
        assertEquals(
            listOf(
                listOf(
                    listOf(painted.id.toString(), "Corte Laser", null, "33", "2"),
                    listOf(glue.id.toString(), "Montagem", "0.5", null, null),
                ),
                listOf(listOf(painted.id.toString(), "Corte Laser", null, "49", "2")),
            ),
            pieces.values().map { piece -> piece["inputs"].values().map { it.texts(*fields) } },
        )
    }

    /** Uma OS de 10 Vilas liberada, com saldo para o lote inteiro; a caixa tem 100. */
    private fun releasedVillage(): String {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        return create(10).also { ok(put("$it/release")) }
    }

    /**
     * O Estoque entrega à OS [chalets] Chalés e [houses] Casinhas prontos (na etapa depois da última de cada roteiro), que ele
     * tinha na pronta: a pronta dada à OS segue no físico, reservada para ela (A2-26).
     */
    private fun receiveReady(order: String, chalets: Int, houses: Int) {
        listOf(chalet to chalets, house to houses).filter { it.second > 0 }.forEach { (part, quantity) -> countParts(part, quantity) }
        val parts = listOf(StockPart(UUID.randomUUID(), 0, 2, chalets, null), StockPart(UUID.randomUUID(), 1, 1, houses, null))
        val id = UUID.fromString(order.substringAfterLast('/'))
        demand.receive(group, PlantId("eduk"), mapOf(id to parts.filter { it.quantity > 0 }), Actor("teste", "Estoque"))
    }

    /** Correção do I1: o lote inteiro coberto por peças prontas leva a caixa na recepção, e o encerramento não a devolve. */
    @Test fun readyStockCoveringTheWholeLotTakesTheBoxOnArrival() {
        val order = releasedVillage()
        receiveReady(order, 10, 20)
        assertEquals(listOf("90", "0", "90"), balance(carton))
        ok(put("$order/closure", mapOf("reason" to "Lote encerrado")))
        assertEquals(listOf("90", "0", "90"), balance(carton))
        assertEquals("10", arrivalOfCartons(order))
    }

    /** Correção do I1: as prontas que chegam depois de um apontamento vivo levam a caixa dos kits que elas completam. */
    @Test fun readyStockAfterAReportTakesTheBoxOfTheKitsItCompletes() {
        val order = releasedVillage()
        ok(report(order, 1, 0, 20))
        assertEquals(listOf("100", "10", "90"), balance(carton))
        receiveReady(order, 10, 0)
        assertEquals(listOf("90", "0", "90"), balance(carton))
    }

    /**
     * O terceiro corta 4 Casinhas da OS de 10, e as 16 que faltam chegam prontas do estoque com os 10 Chalés: as unidades que
     * elas completam contam as devolvidas, e saem as 10 caixas, sem reserva sobrando.
     */
    @Test fun theBoxLeavesWhenStockPartsCompleteWhatThePartnerReturned() {
        val order = releasedVillage()
        returnHouses(sendHouses(order, 4), 4)
        assertEquals(listOf("100", "10", "90"), balance(carton))
        receiveReady(order, 10, 16)
        assertEquals(listOf("90", "0", "90"), balance(carton))
    }

    /** O terceiro recebe [quantity] Casinhas da OS para cortar; devolve o endereço do lote. */
    private fun sendHouses(order: String, quantity: Int): String {
        val lot = "$units/outsourcing/${UUID.randomUUID()}"
        val service = mapOf("pieceIndex" to 1, "stepIndex" to 0, "quantity" to quantity, "partner" to "Corte externo", "unitPrice" to "2")
        ok(put(lot, service + mapOf("orderId" to order.substringAfterLast('/'), "date" to "2026-12-12")))
        return lot
    }

    private fun returnHouses(lot: String, returned: Int, id: UUID = UUID.randomUUID()) =
        ok(put("$lot/returns/$id", mapOf("date" to "2026-12-12", "returned" to returned, "lost" to 0, "note" to "Cortadas")))

    /**
     * Os 10 Chalés montados esperam as Casinhas do terceiro: cada devolução leva a caixa das unidades que completa (4 e depois
     * 6), a repetida não leva de novo, e a OS fecha nas 10 caixas, sem reserva sobrando. O Chalé, que não levou caixa, não se
     * estorna mais.
     */
    @Test fun theBoxLeavesWhenThePartnerReturnCompletesTheKit() {
        val order = releasedVillage()
        ok(report(order, 0, 0, 10))
        val chalets = reported(order, 0, 1, 10)
        val lot = sendHouses(order, 20)
        assertEquals(listOf("100", "10", "90"), balance(carton))
        val first = UUID.randomUUID()
        repeat(2) { returnHouses(lot, 8, first) }
        assertEquals(listOf("96", "6", "90"), balance(carton))
        returnHouses(lot, 12)
        assertEquals(listOf("90", "0", "90"), balance(carton))
        refused(reversal(order, chalets), "As peças devolvidas pelo terceiro$PAID_ON_ARRIVAL")
        assertEquals(listOf("90", "0", "90"), balance(carton))
        assertEquals("0", leftoverOfCartons(order))
    }

    /** As Casinhas do terceiro voltam antes: quem completa as unidades é o Chalé montado, e saem as mesmas 10 caixas. */
    @Test fun theBoxLeavesWithTheReportWhenThePartnerReturnsFirst() {
        val order = releasedVillage()
        returnHouses(sendHouses(order, 20), 20)
        assertEquals(listOf("100", "10", "90"), balance(carton))
        ok(report(order, 0, 0, 10))
        ok(report(order, 0, 1, 10))
        assertEquals(listOf("90", "0", "90"), balance(carton))
    }

    /**
     * A separação de 2 unidades tira 2 dos 10 Chalés prontos que a OS guarda. As 20 Casinhas que chegam depois completam só as 8
     * unidades dos outros Chalés, e saem 8 caixas: a unidade separada não leva a dela na recepção.
     */
    @Test fun readyStockDoesNotTakeTheBoxOfTheSeparatedKits() {
        val order = releasedVillage()
        receiveReady(order, 10, 0)
        val adjustment = "$units/stock/parts/${house.id}/adjustments/${UUID.randomUUID()}"
        assertEquals(204, put(adjustment, mapOf("current" to 0, "target" to 4)).status)
        separate(order, 2)
        assertEquals(listOf("100", "10", "90"), balance(carton))
        receiveReady(order, 0, 20)
        assertEquals(listOf("92", "2", "90"), balance(carton))
    }

    /**
     * Correção do I1: o estorno do apontamento que terminou kits, com outros vivos, devolve só a caixa dele; a dos kits das
     * prontas continua baixada, e o novo apontamento a leva de novo.
     */
    @Test fun reversingAReportKeepsTheBoxOfTheReadyStockKits() {
        val order = releasedVillage()
        receiveReady(order, 5, 10)
        assertEquals(listOf("95", "5", "90"), balance(carton))
        ok(report(order, 0, 0, 5))
        ok(report(order, 0, 1, 5))
        val houses = UUID.randomUUID()
        ok(put("$order/reports/$houses", mapOf("pieceIndex" to 1, "stepIndex" to 0, "quantity" to 10, TOOK)))
        assertEquals(listOf("90", "0", "90"), balance(carton))
        ok(put("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to houses)))
        assertEquals(listOf("95", "5", "90"), balance(carton))
        ok(report(order, 1, 0, 10))
        assertEquals(listOf("90", "0", "90"), balance(carton))
    }

    /** Aponta com chave conhecida, para estornar depois. */
    private fun reported(order: String, piece: Int, step: Int, done: Int): UUID = UUID.randomUUID().also {
        ok(put("$order/reports/$it", mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to done, TOOK)))
    }

    private fun reversal(order: String, report: UUID) = put("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))

    private fun cartons(order: String) = read("$order/execution")["materials"].values().first { it["name"].stringValue() == "Caixa" }

    /** O ajuste das caixas na OS: as que saem na chegada das peças não viram sobra. */
    private fun leftoverOfCartons(order: String) = cartons(order)["adjusted"].stringValue()

    /** As caixas que saíram na chegada das peças, que a OS encerrada mostra; nulo quando nenhuma saiu assim. */
    private fun arrivalOfCartons(order: String) = cartons(order)["arrival"]?.stringValue()

    /**
     * Validação de 30/12: a OS encerrada separa as caixas que saíram na devolução do terceiro (4) das que os apontamentos levaram e
     * da perda do encerramento (1), para o devolvido ao estoque fechar com o saldo. O apontamento estornado não conta.
     */
    @Test fun theClosedOrderTellsTheBoxesThatLeftOnArrival() {
        val order = releasedVillage()
        ok(report(order, 0, 0, 10))
        val lot = sendHouses(order, 20)
        ok(reversal(order, reported(order, 0, 1, 5)))
        ok(report(order, 0, 1, 4))
        returnHouses(lot, 20)
        assertEquals(null, arrivalOfCartons(order))
        ok(report(order, 0, 1, 2))
        assertEquals(listOf("94", "4", "90"), balance(carton))
        val lost = listOf(mapOf("materialId" to carton.id, "quantity" to "1"))
        ok(put("$order/closure", mapOf("reason" to "Lote encerrado", "materials" to lost)))
        assertEquals(listOf("93", "0", "93"), balance(carton))
        assertEquals("4", arrivalOfCartons(order))
        assertEquals("2", cartons(order)["consumed"].stringValue())
    }

    private fun refused(response: MockHttpServletResponse, message: String) {
        assertEquals(409, response.status, response.contentAsString)
        assertEquals(Text.sentence(message), json.readTree(response.contentAsString)["error"].stringValue())
    }

    /**
     * Revisão do 2b (defeito do 2a): as Casinhas, mais novas, terminam os 10 kits e levam as 10 caixas. Estornar o Chalé,
     * parceiro que não levou caixa, desfaria esses kits e o novo apontamento as levaria de novo: espera o das Casinhas. Em toda
     * ordem aceita, as caixas baixadas nunca passam dos kits terminados.
     */
    @Test fun theReversalThatUndoesKitsOfANewerReportWaitsForIt() {
        val order = releasedVillage()
        ok(report(order, 0, 0, 10))
        val chalets = reported(order, 0, 1, 10)
        val houses = reported(order, 1, 0, 20)
        assertEquals(listOf("90", "0", "90"), balance(carton))
        refused(reversal(order, chalets), "Estorne antes o apontamento mais recente que terminou unidades")
        ok(reversal(order, houses))
        assertEquals(listOf("100", "10", "90"), balance(carton))
        ok(reversal(order, chalets))
        ok(report(order, 0, 1, 10))
        ok(report(order, 1, 0, 20))
        assertEquals(listOf("90", "0", "90"), balance(carton))
    }

    /** As Casinhas prontas chegam depois do Chalé e levam a caixa na recepção: o estorno do Chalé não desfaz esses kits. */
    @Test fun theReversalThatUndoesKitsTheReadyStockPaidIsRefused() {
        val order = releasedVillage()
        ok(report(order, 0, 0, 10))
        val chalets = reported(order, 0, 1, 10)
        receiveReady(order, 0, 20)
        assertEquals(listOf("90", "0", "90"), balance(carton))
        refused(reversal(order, chalets), "As peças prontas do estoque$PAID_ON_ARRIVAL")
        assertEquals(listOf("90", "0", "90"), balance(carton))
        assertEquals("0", leftoverOfCartons(order))
    }

    /**
     * A2-31 (dia na fábrica): com roteiro do produto, os kits separados entram na Montagem (o Kanban os mostra "do estoque"), a
     * conferência espera a Embalagem, e os apontamentos baixam a cola da Montagem e a caixa e o manual dos kits embalados. As
     * peças separadas são as que sobraram do lote de outra OS, encerrada; cancelar a separação depois que a Montagem as usou é recusado.
     */
    @Test fun separatedKitsGoThroughTheProductRouteAndTakeItsMaterials() {
        db.update("insert into sector(plant_id,id,name) values('eduk','embalagem','Embalagem')")
        val manual = item(Kind.MATERIAL, "Manual", box)
        publishPart(chalet, 33, listOf("Corte Laser"))
        publishPart(house, 49, listOf("Corte Laser"))
        val gluing = mapOf("kind" to "material", "name" to "Cola", "materialId" to glue.id, "unitId" to gram.id, "quantity" to 0.5)
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(carton, manual).map { mapOf("materialId" to it.id, "unitId" to box.id, "quantity" to 1) },
            "productSteps" to listOf(mapOf("name" to "Montagem", "parameters" to listOf(gluing)), mapOf("name" to "Embalagem")),
        )
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1)))
        stockOf(painted, plate, "10")
        for ((material, unit) in listOf(glue to gram, carton to box, manual to box)) stockOf(material, unit, "100")
        val first = create(2).also { ok(put("$it/release")) }
        ok(report(first, 0, 0, 2))
        ok(report(first, 1, 0, 4))
        ok(put("$first/closure", mapOf("reason" to "Lote encerrado")))
        val order = create(10).also { ok(put("$it/release")) }
        val separation = "$units/planning/orders/${order.substringAfterLast('/')}/separations/${UUID.randomUUID()}"
        ok(put(separation, mapOf("quantity" to 2)))
        val receipt = { kits: Int -> put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to kits)) }
        val unfinished = "A conferência passa do que a última etapa do roteiro concluiu: ela não tem unidade para conferir"
        refused(receipt(1), unfinished)
        val route = read("$order/execution")["pieces"].values().single { it.has("product") }["steps"]
        assertEquals(listOf("Montagem", "2", "2"), listOf("name", "available", "fromStock").map { route[0][it].stringValue() })
        ok(report(order, 2, 0, 2))
        val busy = "A etapa Montagem já usou unidades desta separação: estorne os apontamentos dela antes de cancelar"
        refused(put("$separation/cancellation"), busy)
        refused(receipt(1), unfinished)
        ok(report(order, 2, 1, 2))
        assertEquals(mapOf("Cola" to "1", "Caixa" to "2", "Manual" to "2"), used(order).filterKeys { it != "Placa branca pintada" })
        ok(receipt(2))
        refused(receipt(1), unfinished)
    }
}

/** A recusa do estorno cujas unidades a chegada das peças completou, depois de quem as trouxe. */
private const val PAID_ON_ARRIVAL = " já completaram unidades com este apontamento, e essa entrada não se estorna: " +
    "lance no estoque de peças as que faltam, como Perda confirmada, e a diferença de material como perda ao encerrar a OS"
