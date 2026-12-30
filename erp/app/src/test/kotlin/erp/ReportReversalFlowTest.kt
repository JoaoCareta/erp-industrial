package erp

import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Races
import erp.production.application.StageReportReversed
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.NegativeStock
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** O estorno do apontamento: quem estorna, o consumo que volta e o que o impede. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class ReportReversalFlowTest @Autowired constructor(val negative: NegativeStock) : OrderScenario() {
    /**
     * Dia na fábrica, A2-15: o encarregado estorna o apontamento errado nas etapas do setor dele com "Estornar apontamento"
     * (board.reverse), sem Ordens na unidade inteira. Fora do setor, a etapa vem marcada sem estorno e o servidor recusa; quem
     * não vê a OS recebe a OS como inexistente; quem só aponta não estorna.
     */
    @Test fun aSectorLeaderReversesOnlyTheReportsOfHisSector() {
        db.update("insert into sector(plant_id,id,name) values(?,'corte','Corte'),(?,'pintura','Pintura')", plant, plant)
        val steps = listOf(RouteStep("Corte", "corte"), RouteStep("Pintura", "pintura"))
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, steps)), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        val (cut, paint) = UUID.randomUUID() to UUID.randomUUID()
        put("$path/reports/$cut", work(0, 0, 4))
        put("$path/reports/$paint", work(0, 1, 2))
        fun reverse(report: UUID, status: Int, actor: RequestPostProcessor) =
            put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report), status, actor)
        reverse(paint, 403, sectorOperator("pintura", "board.open", "board.report"))
        reverse(cut, 404, sectorOperator("pintura", "board.reverse"))
        val leader = operator("board.open" to "corte", "board.open" to "pintura", "board.reverse" to "pintura")
        val board = get("$path/execution?view=board", actor = leader)["pieces"][0]["steps"]
        assertEquals(listOf(false, true), board.values().map { it["canReverse"]?.booleanValue() ?: true })
        reverse(cut, 403, leader)
        val reversed = reverse(paint, 200, leader)
        val undone = reversed["reports"].values().filter { it["reversed"]?.booleanValue() == true }
        assertEquals(listOf(paint.toString()), undone.map { it["requestId"].stringValue() })
        val completed = get("$path/execution?view=board")["pieces"][0]["steps"].values().map { it["completed"].stringValue() }
        assertEquals(listOf("4", "0"), completed)
    }

    /**
     * Economia, estorno: a OS reservou 18 placas e apontou 20 (1 do livre e 1 além dele, estoque negativo). O estorno devolve
     * 18 à reserva e 2 ao livre, o alerta fecha, o extrato mostra a devolução ligada à baixa e a auditoria grava uma vez.
     */
    @Test fun reversalReturnsConsumptionToTheReserveThenTheFree(events: ApplicationEvents) {
        val plates = plate()
        open(plates, "19")
        publish(plates to "0.18")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        val report = UUID.randomUUID()
        val plateUse = listOf(mapOf("materialId" to plates, "quantity" to "20"))
        put("$path/reports/$report", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 4, "consumption" to plateUse, TOOK))
        balances(plates, "-1", "0", "-1")
        assertTrue(negative.alerts(PlantId(plant)).any { it.materialId == plates })
        val reversal = "$path/report-reversals/${UUID.randomUUID()}"
        val reversed = put(reversal, mapOf("reportId" to report))
        assertEquals(reversed, put(reversal, mapOf("reportId" to report)))
        assertTrue(reversed["reports"].single()["reversed"].booleanValue())
        assertTrue(get("$base/reports").values().single()["reversed"].booleanValue())
        val lanes = get("/api/units/$plant/user-administration/people/$account/preview")["lanes"].values()
        assertFalse(lanes.single { it["name"].stringValue() == "Corte" }.toString().contains("Responsável"))
        val cut = reversed["pieces"][0]["steps"][0]
        assertEquals(listOf("400", "0"), listOf(cut["available"], cut["completed"]).map { it.stringValue() })
        assertEquals("0", reversed["materials"].single()["consumed"].stringValue())
        balances(plates, "19", "18", "1")
        assertTrue(negative.alerts(PlantId(plant)).none { it.materialId == plates })
        val returned = get(stock(plates))["movements"].first()
        assertEquals(listOf("return", "20", report.toString()), listOf("kind", "quantity", "reportId").map { returned[it].stringValue() })
        val consumption = db.queryForObject(
            "select request_id from stock_movement where plant_id=? and report_id=? and kind='consumption'",
            UUID::class.java,
            plant,
            report,
        )
        assertEquals(consumption.toString(), returned["sourceId"].stringValue())
        // Dia na fábrica, A1-29: a baixa e a devolução dizem a OS pelo número.
        val orderNumber = get(path)["number"].longValue()
        val numbered = get(stock(plates))["movements"].values().filter { it["kind"].stringValue() in setOf("consumption", "return") }
        assertEquals(listOf(orderNumber, orderNumber), numbered.map { it["orderNumber"].longValue() })
        val audited = db.queryForList(
            "select reason from access_audit where action='production.report.reverse' and target=?",
            String::class.java,
            "$plant/$id",
        )
        // Revalidação da V12: o motivo cita a etapa, a quantidade e a OS pelo número, sem o id do apontamento.
        val number = db.queryForObject("select plant_number from production_order where id=?", Long::class.java, id)
        assertEquals(listOf("Estorno do apontamento de 4 em Corte na OS $number"), audited)
        assertEquals(1, events.stream(StageReportReversed::class.java).filter { it.reportId == report }.count())
        val twice = put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report), 409)
        assertEquals("Apontamento já estornado.", twice["error"].stringValue())
        put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to UUID.randomUUID()), 404)
        val shift = get("/api/units/$plant/dashboard?$ANY_YEAR").filter { it["kind"].stringValue() == "stage" }
        assertEquals(listOf(-4, 4), shift.map { it["quantity"].stringValue().toBigDecimal().toInt() }.sorted())
        val negativeLine = shift.single { it["quantity"].stringValue().startsWith("-") }["label"].stringValue()
        assertTrue(negativeLine.startsWith("Estorno · "), negativeLine)
        put("$path/closure", mapOf("reason" to "Fim do lote"))
        put(reversal, mapOf("reportId" to report))
    }

    /**
     * Os kits que voltaram de terceiros não passaram pelo roteiro: o corte que a etapa seguinte não usou ainda se estorna. Na
     * mesma etapa, estorna-se do apontamento mais novo para o mais antigo (revisão final da Economia, I1).
     */
    @Test fun kitsReturnedByPartnersDoNotHoldTheReversal() {
        publish()
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command(kits = 10))
        put("$path/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to id, "contractUnit" to "kit", "quantity" to 5, "date" to "2026-11-26", "partner" to "Montagem")
        put(shipment, lot + ("unitPrice" to "2"))
        put("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 5, "lost" to 0, "note" to "Tudo"))
        val cut = UUID.randomUUID()
        put("$path/reports/$cut", work(quantity = 4))
        val newer = UUID.randomUUID().also { put("$path/reports/$it", work(quantity = 2)) }
        val older = put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut), 409)
        assertEquals("Estorne antes os apontamentos mais recentes desta etapa.", older["error"].stringValue())
        put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to newer))
        val reversed = put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut))
        assertEquals("0", reversed["pieces"][0]["steps"][0]["completed"].stringValue())
    }

    /**
     * O estorno da última etapa tira as peças das concluídas: com elas separadas, é recusado; correndo com a separação,
     * as duas travam a OS e depois as peças, e só uma passa.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}",
        "PUT /api/units/{plant}/planning/orders/{id}/separations/{key}",
    )
    fun reversalRacingTheSeparationNeverTakesSeparatedParts() {
        publish()
        val id = UUID.randomUUID()
        val path = "$base/$id"
        val separations = "/api/units/$plant/planning/orders/$id/separations"
        put(path, command(kits = 10))
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 12))
        val assembled = List(2) { UUID.randomUUID().also { put("$path/reports/$it", work(step = 1, quantity = 4)) } }
        put("$separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        put("$separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        val separated = put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to assembled[1]), 409)
        assertEquals("As peças deste apontamento já seguiram no roteiro.", separated["error"].stringValue())
        val last = UUID.randomUUID().also { put("$path/reports/$it", work(step = 1, quantity = 4)) }
        val statuses = raced(
            "$path/report-reversals/${UUID.randomUUID()}" to mapOf("reportId" to last),
            "$separations/${UUID.randomUUID()}" to mapOf("quantity" to 1),
        )
        assertEquals(listOf(200, 409), statuses)
        assertTrue(get(parts(wheel))["produced"].intValue() >= 0)
    }

    /**
     * O estorno e o apontamento da etapa seguinte travam a mesma OS: um dos dois é recusado e nenhuma etapa fica com saldo
     * negativo. Dois estornos do mesmo apontamento com chaves diferentes devolvem o consumo uma vez só.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}",
    )
    fun reversalRacingTheNextStageNeverLeavesNegativePieces() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        val used = UUID.randomUUID()
        val plateUse = listOf(mapOf("materialId" to plates, "quantity" to "2"))
        put("$path/reports/$used", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1, "consumption" to plateUse, TOOK))
        balances(plates, "98", "1", "97")
        val twice = List(2) { "$path/report-reversals/${UUID.randomUUID()}" to mapOf("reportId" to used) }
        assertEquals(listOf(200, 409), raced(*twice.toTypedArray()))
        balances(plates, "100", "3", "97")
        val cut = UUID.randomUUID()
        put("$path/reports/$cut", work(quantity = 4))
        val statuses = raced(
            "$path/report-reversals/${UUID.randomUUID()}" to mapOf("reportId" to cut),
            "$path/reports/${UUID.randomUUID()}" to work(step = 1, quantity = 4),
        )
        assertEquals(listOf(200, 409), statuses)
        val steps = get("$path/execution")["pieces"][0]["steps"]
        assertTrue(steps.all { it["available"].stringValue().toInt() >= 0 }, steps.toString())
    }
}
