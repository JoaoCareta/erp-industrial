package erp

import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Races
import erp.production.application.KitsReceived
import erp.production.application.OrderClosed
import erp.production.application.OrderCreated
import erp.production.application.OrderReleased
import erp.production.application.ReceiptRecounted
import erp.production.application.RecountResolved
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

/** A OS da criação à liberação: a ficha que ela copia, a reserva do material, a falta e a lista. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class OrderFlowTest : OrderScenario() {
    /** Etapas 4: a OS copia o roteiro do produto e reserva a tinta das etapas somada à da lista do produto. */
    @Test fun orderCopiesProductStepsAndSummedMaterials() {
        val paint = plate()
        val litre = RouteStep("Pintura", null, listOf(paintOf(paint, "0.1")))
        val finish = RouteStep("Acabamento", null, listOf(paintOf(paint, "0.2")))
        val sheet = Sheet(
            listOf(PieceLine(wheel, 1, listOf(litre, finish))),
            listOf(MaterialLine(paint, unit, "0.5".toBigDecimal())),
            productSteps = listOf(RouteStep("Embalagem")),
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        open(paint)
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        balances(paint, "100", "8", "92")
        val stored = db.queryForObject("select product_steps from production_order where id=?", String::class.java, order)
        assertEquals(listOf("Embalagem"), json.readTree(stored).values().map { it["name"].stringValue() })
        val steps = db.queryForObject(
            "select json_extract(pieces,'$[0].steps') from production_order where id=?",
            String::class.java,
            order,
        )
        assertEquals(listOf("Pintura", "Acabamento"), json.readTree(steps).values().map { it["name"].stringValue() })
    }

    private fun paintOf(material: UUID, quantity: String) = erp.shared.kernel.StepParameter(
        erp.shared.kernel.ParameterKind.MATERIAL,
        "Tinta",
        materialId = material,
        unitId = unit,
        quantity = quantity.toBigDecimal(),
    )

    /** Caracterização (0.6): cada comando da OS publica o seu fato uma vez; a repetição não publica de novo. */
    @Test fun orderCommandsPublishEachFactOnceAndAuditReleaseAndClosure(events: ApplicationEvents) {
        val (id, receipt, correction) = pendingRecount()
        val order = "$base/$id"
        put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))
        repeat(2) { put("$correction/resolution", mapOf("reason" to "Conferência complementar")) }
        repeat(2) { put("$order/closure", mapOf("reason" to "Lote encerrado")) }
        assertEquals(listOf(id), events.stream(OrderCreated::class.java).map { it.orderId }.toList())
        assertEquals(listOf(id), events.stream(OrderReleased::class.java).map { it.orderId }.toList())
        assertEquals(listOf(30 to 0, 1 to 0), events.stream(KitsReceived::class.java).map { it.quantity to it.lost }.toList())
        assertEquals(listOf(receipt to 28), events.stream(ReceiptRecounted::class.java).map { it.receiptId to it.counted }.toList())
        assertEquals(listOf(id), events.stream(RecountResolved::class.java).map { it.orderId }.toList())
        assertEquals(listOf(id), events.stream(OrderClosed::class.java).map { it.orderId }.toList())
        assertEquals(
            listOf("production.release", "production.close"),
            db.queryForList("select action from access_audit where target=? order by id", String::class.java, "$plant/$id"),
        )
    }

    @Test fun legacyOrderRecoversPieceIdentityFromFrozenVersion() {
        publish()
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where plant_id=? and id=?", plant, id)
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 8))
        put("$path/reports/${UUID.randomUUID()}", work(step = 1, quantity = 8))
        // Produzidas, reservadas e livres da Roda, e a capacidade de montagem: as das OS abertas não entram nela.
        fun wheels() = get(parts(wheel)).let { detail -> listOf("produced", "reserved", "free").map { detail[it].intValue() } } +
            get("/api/units/$plant/planning/products/$product/versions/1/capacity")["kits"].intValue()
        assertEquals(listOf(8, 8, 0, 0), wheels())
        val second = "$base/${UUID.randomUUID()}"
        put(second, command())
        put("$second/release")
        put("$second/reports/${UUID.randomUUID()}", work(quantity = 4))
        put("$second/reports/${UUID.randomUUID()}", work(step = 1, quantity = 4))
        assertEquals(listOf(12, 12, 0, 0), wheels())
        // A OS antiga separa as rodas que ela mesma cortou; as da outra ficam com a outra.
        put("/api/units/$plant/planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        assertEquals(listOf(12, 12, 0, 0), wheels())
        // Encerrada, as 8 rodas dela sobram do lote, com as da separação que se cancela, e vão para a outra OS, que espera.
        put("$path/closure", mapOf("reason" to "Lote encerrado"))
        val left = get(parts(wheel))["history"]["items"].single { it["kind"].stringValue() == "leftover" }
        assertEquals(listOf("$id", "8"), listOf("orderId", "quantity").map { left[it].asString() })
        assertEquals(listOf(12, 12, 0, 0), wheels())
    }

    @Test fun releasesOneHundredKitsReservingThirtyOfOneHundredPlates() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val path = "$base/${UUID.randomUUID()}"
        assertEquals("draft", put(path, command())["status"].stringValue())
        balances(plates, "100", "0", "100")
        assertEquals("released", put("$path/release")["status"].stringValue())
        balances(plates, "100", "30", "70")
    }

    @Test fun preservesSheetAndReplaysCreationAndRelease() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val path = "$base/${UUID.randomUUID()}"
        val draft = put(path, command())
        assertEquals(draft, put(path, command()))
        // P7.2: a numeração é da unidade (esta começa vazia), não a sequência global que revelaria o volume de outra.
        assertEquals(1, draft["number"].longValue())
        assertEquals("Carrinho de madeira", draft["productName"].stringValue())
        val piece = draft["pieces"].single()
        assertEquals(listOf("Corte", "Montagem"), piece["steps"].toList().map { it["name"].stringValue() })
        assertEquals(4, piece["perKit"].intValue())
        assertEquals("0.3", draft["materials"].single()["perKit"].stringValue())
        assertEquals("30", draft["materials"].single()["required"].stringValue())
        publish(plates to "0.6")
        val options = get("$base/products")
        assertEquals(listOf(2, 1), options.toList().map { it["version"].intValue() })
        put(path, command(version = 2), 409)
        put(path, command(kits = 101), 409)
        assertEquals(draft, get(path))
        val released = put("$path/release")
        assertFalse(released["releasedAt"].isNull)
        assertEquals(1, released["version"].intValue())
        assertEquals(released, put("$path/release"))
        assertEquals(released, put(path, command()))
        // Auditoria de UI: a linha da lista é a própria OS mais o que já foi conferido dela.
        val listed = (released.deepCopy() as ObjectNode).put("checked", 0L)
        fun line(query: String) = json.readTree(json.writeValueAsString(get("$base$query")["items"].single()))
        assertEquals(json.readTree(json.writeValueAsString(listed)), line(""))
        // P5.1: o cursor é o número da última OS lida; a página seguinte começa abaixo dele.
        val second = put("$base/${UUID.randomUUID()}", command())
        val first = get(base)
        assertEquals(2, second["number"].longValue())
        assertEquals(listOf(second["number"], released["number"]), first["items"].values().map { it["number"] }.toList())
        assertTrue(first["next"].isNull)
        assertEquals(json.readTree(json.writeValueAsString(listed)), line("?after=${second["number"].longValue()}"))
        assertTrue(get("$base?after=${released["number"].longValue()}")["items"].isEmpty)
        for (bad in listOf("x", "1~2")) get("$base?after=$bad", 400)
        balances(plates, "100", "30", "70")
        val actor = db.queryForList(
            "select created_by,released_by from production_order where plant_id=? and plant_number=?",
            plant,
            released["number"].longValue(),
        ).single()
        assertTrue(actor.values.all { it == account.toString() })
    }

    @Test fun insufficientSecondMaterialRollsBackReleaseAndAllReservations() {
        // The first material has stock. The second fails after the first reservation is written.
        val (first, second) = listOf(plate(), plate()).sorted()
        open(first)
        open(second, "29")
        publish(first to "0.30", second to "0.30")
        val path = "$base/${UUID.randomUUID()}"
        val draft = put(path, command())
        put("$path/release", status = 409)
        assertEquals(draft, get(path))
        balances(first, "100", "0", "100")
        balances(second, "29", "0", "29")
        put("${stock(second)}/receipts/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "1"))
        put("$path/release")
        balances(first, "100", "30", "70")
        balances(second, "30", "30", "0")
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/release")
    fun concurrentOrdersAndRetriesPreserveAvailableStock() {
        val plates = plate()
        open(plates)
        publish(plates to "0.60")
        val orders = List(2) { "$base/${UUID.randomUUID()}" }
        orders.forEach { put(it, command()) }
        assertEquals(listOf(200, 409), race(orders.first(), orders.last()))
        val winner = orders.single { get(it)["status"].stringValue() == "released" }
        assertEquals(listOf(200, 200), race(winner, winner))
        balances(plates, "100", "60", "40")
    }

    /**
     * Composição, 5.5a: "Liberar mesmo assim" disputa o mesmo material com uma liberação comum. Quem trava primeiro leva o
     * saldo; a liberação com falta sempre passa e reserva só o que sobrou livre, e o estoque nunca fica reservado além do físico.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/release")
    fun releasingAnywayRacesAPlainReleaseWithoutOverReserving() {
        val plates = plate()
        open(plates)
        publish(plates to "0.60")
        val (plain, anyway) = List(2) { "$base/${UUID.randomUUID()}" }
        listOf(plain, anyway).forEach { put(it, command()) }
        val statuses = raced("$plain/release" to null, "$anyway/release" to mapOf("withShortage" to true))
        val order = get(anyway)
        val plainWon = get(plain)["status"].stringValue() == "released"
        assertEquals((if (plainWon) listOf(200, 200) else listOf(200, 409)) to "released", statuses to order["status"].stringValue())
        assertEquals(if (plainWon) "20" else null, order["shortages"]?.single()?.get("quantity")?.stringValue())
        if (plainWon) balances(plates, "100", "100", "0") else balances(plates, "100", "60", "40")
    }

    /**
     * Composição, 5.7: duas entradas da placa correm com a liberação "mesmo assim" de uma terceira OS. A trava da conta
     * serializa tudo: a OS mais antiga com falta é coberta primeiro, a seguinte toma o resto, a mais nova nada, e o reservado
     * nunca passa do físico, qualquer que seja a ordem.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/stock/materials/{materialId}/receipts/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/release",
    )
    fun entriesRacingAReleaseCoverTheOldestShortageFirstWithoutOverReserving() {
        val plates = plate()
        open(plates, "40")
        publish(plates to "0.60")
        val (oldest, middle, newest) = List(3) { "$base/${UUID.randomUUID()}" }
        listOf(oldest, middle, newest).forEach { put(it, command()) }
        put("$oldest/release", mapOf("withShortage" to true))
        put("$middle/release", mapOf("withShortage" to true))
        val receipt = { "${stock(plates)}/receipts/${UUID.randomUUID()}" to mapOf("unitId" to unit, "quantity" to "15") }
        val statuses = raced(receipt(), receipt(), "$newest/release" to mapOf("withShortage" to true))
        assertEquals(listOf(200, 200, 200), statuses)
        fun missing(path: String) = get(path)["shortages"]?.single()?.get("quantity")?.stringValue()
        assertEquals(listOf(null, "50", "60"), listOf(oldest, middle, newest).map(::missing))
        balances(plates, "70", "70", "0")
    }

    @Test fun rejectsUnrepresentableLotBeforeCreatingOrder() {
        publish(plate() to "999999999999.999999")
        put("$base/${UUID.randomUUID()}", command(kits = 2), 409)
        assertTrue(get(base)["items"].isEmpty)
    }

    @Test fun rejectsUnpublishedSheetsAndNonIntegralKitCounts() {
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(), 404)
        for (bad in listOf(-1, 0, "100", 1.5, 2147483648L)) put(path, command() + ("quantity" to bad), 400)
        put(path, command(version = 0), 400)
        assertTrue(get(base)["items"].isEmpty)
        publish()
        put(path, command())
        val order = put("$path/release")
        assertTrue(order["materials"].isEmpty)
        // Reusing a valid UUID for another published product conflicts as well.
        val other = item(Kind.PRODUCT, "Pião")
        val draft = sheets.create(GroupId(group), other, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), other, draft, draft.revision, Actor("teste", "Direção"))
        put(path, command() + ("productId" to other), 409)
        assertEquals(order, get(path))
    }

    /**
     * Auditoria de UI: a lista de OS filtra pela situação e procura pelo número, com ou sem "OS-" e zeros, ou por parte do nome
     * ou do código do produto, e a página seguinte continua a mesma busca; cada OS diz o que já foi conferido dela.
     */
    @Test fun ordersAreFilteredByStatusAndFoundByNumberOrProduct() {
        publish()
        val orders = List(3) { "$base/${UUID.randomUUID()}".also { path -> put(path, command(kits = 2)) } }
        put("${orders[1]}/release")
        put("${orders[2]}/release")
        val work = mapOf("pieceIndex" to 0, "quantity" to 8, TOOK)
        for (step in 0..1) put("${orders[2]}/reports/${UUID.randomUUID()}", work + ("stepIndex" to step))
        put("${orders[2]}/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))
        fun list(query: String, actor: RequestPostProcessor = admin) = get("$base?$query", actor = actor)["items"].values()
        fun found(query: String) = list(query).map { "$base/${it["id"].stringValue()}" }
        assertEquals(orders.reversed(), found(""))
        assertEquals(listOf(1, 0, 0), list("").map { it["checked"].intValue() })
        assertNull(get(orders[2])["checked"])
        assertEquals(listOf(orders[0]), found("status=draft"))
        assertEquals(listOf(orders[2], orders[1]), found("status=released"))
        assertTrue(found("status=closed").isEmpty())
        for (number in listOf("OS-0002", "os 2", "2")) assertTrue(orders[1] in found("q=$number"), number)
        assertEquals(listOf(orders[1]), found("q=OS-0002"))
        assertEquals(orders.reversed(), found("q=CARRINHO"))
        val code = list("").first()["productCode"].stringValue()
        assertEquals(listOf(orders[2], orders[1]), found("q=${code.takeLast(12)}&status=released"))
        assertEquals(listOf(orders[1]), found("q=carrinho&status=released&after=3"))
        assertTrue(found("q=_").isEmpty())
        assertEquals("Situação da OS inválida.", get("$base?status=open", 400)["error"].stringValue())
        get("$base?q=" + "x".repeat(101), 400)
        get("$base?status=draft", 403, user(UUID.randomUUID()))
    }
}
