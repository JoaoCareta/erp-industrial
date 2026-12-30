package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.harness.Command
import erp.harness.Races
import erp.harness.race
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AvailableMaterials
import erp.stock.api.NegativeStock
import erp.stock.api.production.OrderDebit
import erp.stock.api.production.ReservationLine
import erp.stock.api.production.StockReservations
import erp.stock.application.MaterialPosted
import erp.stock.application.StockWentNegative
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class StockTest @Autowired constructor(
    val mvc: MockMvc,
    val catalog: CatalogService,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val reservations: StockReservations,
    val available: AvailableMaterials,
    val negative: NegativeStock,
    transactions: PlatformTransactionManager,
) {
    private val releaseTransaction = TransactionTemplate(transactions).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val regional = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000006").issuer(System.getenv("OIDC_ISSUER")) }
    private val createdItems = mutableListOf<UUID>()
    private val secondPlant = "stock-test-" + UUID.randomUUID()
    private val group = GroupId("mundo-eduk")
    private fun plateLine(material: UUID, unit: UUID, quantity: String) =
        ReservationLine(material, unit, Quantity.of(quantity.toBigDecimal()), "Placa", "PL")

    private fun path(material: UUID, plant: String = "eduk") = "/api/units/$plant/stock/materials/$material"
    private fun put(path: String, input: Any, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.put(path) {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(input)
        }
            .andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun get(path: String, code: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(code, response.status)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun incoming(unit: UUID, quantity: Any = "100") = mapOf("unitId" to unit, "quantity" to quantity)
    private fun reverse(source: UUID) = mapOf("sourceId" to source)

    private fun material(group: String = "mundo-eduk"): Pair<UUID, UUID> {
        val code = UUID.randomUUID().toString()
        val category = catalog.save(GroupId(group), Kind.CATEGORY, ItemInput(code, "Madeira"), null)
        val unit = catalog.save(GroupId(group), Kind.UNIT, ItemInput(code, "Placa", "contagem"), null)
        val item = catalog.save(GroupId(group), Kind.MATERIAL, ItemInput(code, "Painel", categoryId = category.id, unitId = unit.id), null)
        createdItems.addAll(listOf(category.id, unit.id, item.id))
        return item.id to unit.id
    }

    @AfterEach fun cleanup() {
        for (id in createdItems.reversed()) {
            db.rewritingLedger("stock_movement") {
                db.update("delete from stock_movement where material_id=? and source_id is not null", id)
                db.update("delete from stock_movement where material_id=?", id)
            }
            db.update("delete from stock_reservation where material_id=?", id)
            db.update("delete from stock_account where material_id=?", id)
            db.update("delete from material_price where material_id=?", id)
            db.update("delete from item where id=?", id)
        }
        db.update("delete from plant where id=?", secondPlant)
    }

    @Test fun postingsPublishOneFactAndReplaysPublishNone(events: ApplicationEvents) {
        val (id, unit) = material()
        val opening = UUID.randomUUID()
        put("${path(id)}/opening/$opening", incoming(unit))
        put("${path(id)}/opening/$opening", incoming(unit))
        put("${path(id)}/opening/${UUID.randomUUID()}", incoming(unit), 409)
        assertEquals(listOf(id), events.stream(MaterialPosted::class.java).map { it.materialId }.toList())
        val reversal = UUID.randomUUID()
        put("${path(id)}/reversals/$reversal", reverse(opening))
        put("${path(id)}/reversals/$reversal", reverse(opening))
        assertEquals(2, events.stream(MaterialPosted::class.java).count())
    }

    @Test fun opensOneHundredPlatesOnce() {
        val (id, unit) = material()
        val path = "/api/units/eduk/stock/materials/$id"
        val request = UUID.randomUUID()
        val command = """{"quantity":"100","unitId":"$unit"}"""
        repeat(2) {
            mvc.put("$path/opening/$request") {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = command
            }
                .andExpect { status { isOk() } }
        }
        mvc.get(path) { with(admin) }.andExpect {
            status { isOk() }
            jsonPath("$.physical") { value("100") }
            jsonPath("$.reserved") { value("0") }
            jsonPath("$.available") { value("100") }
            jsonPath("$.movements.length()") { value(1) }
        }
    }

    @Test fun protectsPhysicalStockAlreadyReservedForOrders() {
        val (plate, unit) = material()
        val path = path(plate)
        val opening = UUID.randomUUID()
        put("$path/opening/$opening", incoming(unit))
        for (quantity in listOf("12.000001", "17.9999990")) {
            releaseTransaction.executeWithoutResult {
                val line = ReservationLine(plate, unit, Quantity.of(quantity.toBigDecimal()), "Placa", "PL")
                reservations.reserve(PlantId("eduk"), UUID.randomUUID(), listOf(line))
            }
        }
        val balance = get(path)
        assertEquals("100", balance["physical"].stringValue())
        assertEquals("30", balance["reserved"].stringValue())
        assertEquals("70", balance["available"].stringValue())
        assertEquals(1, balance["movements"].size())
        val absent = UUID.randomUUID()
        val free = available.available(PlantId("eduk"), listOf(plate, absent)).mapValues { "${it.value}" }
        assertEquals(mapOf(plate to "70", absent to "0"), free)
        put("$path/reversals/${UUID.randomUUID()}", reverse(opening), 409)
        assertEquals(balance, get(path))
        val receipt = UUID.randomUUID()
        assertEquals("75", put("$path/receipts/$receipt", incoming(unit, "5"))["available"].stringValue())
        assertEquals("70", put("$path/reversals/${UUID.randomUUID()}", reverse(receipt))["available"].stringValue())
    }

    @Test fun consumesOnlyTheReservationOfTheReportingOrder() {
        val (plate, unit) = material()
        val materialPath = path(plate)
        val stockKey = UUID.randomUUID()
        put("$materialPath/opening/$stockKey", incoming(unit))
        val order = UUID.randomUUID()
        val otherOrder = UUID.randomUUID()
        releaseTransaction.executeWithoutResult {
            reservations.reserve(PlantId("eduk"), order, listOf(plateLine(plate, unit, "30")))
            reservations.reserve(PlantId("eduk"), otherOrder, listOf(plateLine(plate, unit, "10")))
        }
        fun consume(owner: UUID, amount: String, key: UUID = UUID.randomUUID(), plant: String = "eduk") {
            releaseTransaction.executeWithoutResult {
                reservations.consume(
                    group,
                    PlantId(plant),
                    listOf(OrderDebit(owner, key, listOf(plateLine(plate, unit, amount)))),
                    erp.shared.kernel.Actor("local", "operator"),
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC),
                )
            }
        }
        fun balances(physical: String, reserved: String, available: String) {
            val balance = get(materialPath)
            assertEquals(
                listOf(physical, reserved, available),
                listOf("physical", "reserved", "available").map { balance[it].stringValue() },
            )
        }
        consume(order, "12", stockKey) // Report IDs and stock request IDs have separate namespaces.
        balances("88", "28", "60")
        val balance = get(materialPath)
        val movement = balance["movements"].first()
        assertEquals("consumption", movement["kind"].stringValue())
        assertEquals("-12", movement["quantity"].stringValue())
        assertEquals(order.toString(), movement["orderId"].stringValue())
        assertEquals(stockKey.toString(), movement["reportId"].stringValue())
        assertTrue(movement["sourceId"].isNull)
        val movementId = UUID.fromString(movement["requestId"].stringValue())
        assertNotEquals(stockKey, movementId)
        assertEquals(
            "operator",
            db.queryForObject("select actor_subject from stock_movement where request_id=?", String::class.java, movementId),
        )
        put("$materialPath/reversals/${UUID.randomUUID()}", reverse(movementId), 409)
        assertThrows(org.springframework.dao.DuplicateKeyException::class.java) { consume(order, "12", stockKey) }
        // A quantidade inválida é recusada, e nada sai.
        for (amount in listOf("0", "-1", "0.0000001", "1000000000000")) {
            assertThrows(DomainError.Conflict::class.java) { consume(order, amount) }
        }
        assertEquals(balance, get(materialPath))
        consume(order, "18")
        consume(otherOrder, "10")
        balances("60", "0", "60")
    }

    /**
     * Economia: a baixa passa da reserva e do livre, o estoque fica negativo com alerta, a reserva nova é recusada e a entrada é
     * aceita. A devolução da baixa volta à reserva da OS só o que saiu dela, e o resto ao livre: o alerta fecha sozinho.
     */
    @Test fun consumptionBeyondTheFreeGoesNegativeAlertsAndIsReturned(events: ApplicationEvents) {
        val (plate, unit) = material()
        val plant = PlantId("eduk")
        put("${path(plate)}/opening/${UUID.randomUUID()}", incoming(unit, "10"))
        val (order, report, stranger) = List(3) { UUID.randomUUID() }
        val strangerReport = UUID.randomUUID()
        val actor = erp.shared.kernel.Actor("local", "operator")
        val now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)
        fun inTransaction(block: () -> Unit) = releaseTransaction.executeWithoutResult { block() }
        fun balances() = get(path(plate)).let { balance -> listOf("physical", "reserved", "available").map { balance[it].stringValue() } }
        fun alert() = negative.alerts(plant).singleOrNull { it.materialId == plate }
        inTransaction { reservations.reserve(plant, order, listOf(plateLine(plate, unit, "6"))) }
        fun consume(owner: UUID, key: UUID, amount: String) = inTransaction {
            reservations.consume(group, plant, listOf(OrderDebit(owner, key, listOf(plateLine(plate, unit, amount)))), actor, now)
        }
        consume(order, report, "13")
        assertEquals(listOf("-3", "0", "-3"), balances())
        assertEquals(listOf(StockWentNegative(plant, plate, order, Quantity.of("3".toBigDecimal()))), events.negative(plate))
        assertEquals(listOf("-3", order.toString()), alert()?.let { listOf("${it.free}", "${it.orderId}") })
        val refused = assertThrows(DomainError.Conflict::class.java) {
            inTransaction { reservations.reserve(plant, UUID.randomUUID(), listOf(plateLine(plate, unit, "1"))) }
        }
        assertEquals("Estoque negativo de Placa (-3 PL): dê entrada do material antes de reservar", refused.message)
        // A OS sem reserva do material também baixa, e o alerta aponta a baixa mais recente.
        consume(stranger, strangerReport, "1")
        assertEquals(stranger, alert()?.orderId)
        assertEquals("-2", put("${path(plate)}/receipts/${UUID.randomUUID()}", incoming(unit, "2"))["available"].stringValue())
        // A baixa já devolvida não aponta mais a OS do alerta: ele volta à baixa anterior ainda não devolvida.
        inTransaction { reservations.restore(plant, stranger, strangerReport, actor, now) }
        assertEquals(order, alert()?.orderId)
        repeat(2) { inTransaction { reservations.restore(plant, order, report, actor, now) } }
        // A reserva da OS volta às 6 originais; as 4 que vieram do livre e as 3 além dele voltam ao livre.
        assertEquals(listOf("12", "6", "6"), balances())
        assertNull(alert())
        val returned = get(path(plate))["movements"].first()
        assertEquals(
            listOf("return", "13", order.toString(), report.toString()),
            listOf("kind", "quantity", "orderId", "reportId").map { returned[it].stringValue() },
        )
        assertEquals(
            db.queryForObject("select request_id from stock_movement where report_id=? and kind='consumption'", UUID::class.java, report),
            UUID.fromString(returned["sourceId"].stringValue()),
        )
        // A devolução não avisa negativo; avisa o lançamento, como a abertura e a entrada.
        assertEquals(listOf(order, stranger), events.negative(plate).map { it.orderId })
        assertEquals(4, events.stream(MaterialPosted::class.java).filter { it.materialId == plate }.count())
    }

    /**
     * Economia: cada devolução desfaz exatamente o que o seu apontamento tirou da reserva da OS e do livre, mesmo com dois
     * apontamentos da mesma OS; a reserva que só nasceu do livre some com a devolução.
     */
    @Test fun eachReturnUndoesExactlyWhatItsReportTook() {
        val (plate, unit) = material()
        val plant = PlantId("eduk")
        put("${path(plate)}/opening/${UUID.randomUUID()}", incoming(unit, "10"))
        val (order, first, second) = List(3) { UUID.randomUUID() }
        val actor = erp.shared.kernel.Actor("local", "operator")
        val now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)
        fun inTransaction(block: () -> Unit) = releaseTransaction.executeWithoutResult { block() }
        fun balances() = get(path(plate)).let { balance -> listOf("physical", "reserved", "available").map { balance[it].stringValue() } }
        fun consume(owner: UUID, report: UUID, amount: String) = inTransaction {
            reservations.consume(group, plant, listOf(OrderDebit(owner, report, listOf(plateLine(plate, unit, amount)))), actor, now)
        }
        fun restore(owner: UUID, report: UUID) = inTransaction { reservations.restore(plant, owner, report, actor, now) }
        inTransaction { reservations.reserve(plant, order, listOf(plateLine(plate, unit, "6"))) }
        consume(order, first, "4")
        consume(order, second, "8")
        assertEquals(listOf("-2", "0", "-2"), balances())
        restore(order, second)
        assertEquals(listOf("6", "2", "4"), balances())
        restore(order, first)
        assertEquals(listOf("10", "6", "4"), balances())
        // A OS sem reserva toma do livre; a devolução tira a reserva que a baixa criou.
        val (stranger, report) = UUID.randomUUID() to UUID.randomUUID()
        consume(stranger, report, "3")
        assertEquals(listOf("7", "6", "1"), balances())
        restore(stranger, report)
        assertEquals(listOf("10", "6", "4"), balances())
        val rows = db.queryForObject("select count(*) from stock_reservation where order_id=?", Int::class.java, stranger)
        assertEquals(0, rows)
    }

    /** Economia: o material que nunca entrou na fábrica abre a conta na baixa, fica negativo e gera o alerta. */
    @Test fun aMaterialWithoutAccountOpensItAndGoesNegative(events: ApplicationEvents) {
        val (plate, unit) = material()
        val plant = PlantId("eduk")
        val order = UUID.randomUUID()
        releaseTransaction.executeWithoutResult {
            reservations.consume(
                group,
                plant,
                listOf(OrderDebit(order, UUID.randomUUID(), listOf(plateLine(plate, unit, "5")))),
                erp.shared.kernel.Actor("local", "operator"),
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC),
            )
        }
        val balance = get(path(plate))
        assertEquals(listOf("-5", "0", "-5"), listOf("physical", "reserved", "available").map { balance[it].stringValue() })
        assertEquals(listOf(Quantity.of("5".toBigDecimal())), events.negative(plate).map { it.quantity })
        val alert = negative.alerts(plant).single { it.materialId == plate }
        assertEquals(listOf("-5", order.toString()), listOf("${alert.free}", "${alert.orderId}"))
    }

    private fun ApplicationEvents.negative(material: UUID) =
        stream(StockWentNegative::class.java).filter { it.materialId == material }.toList()

    @Test fun competingConsumptionCannotOverdrawTheOrderReservation() {
        val (plate, unit) = material()
        val order = UUID.randomUUID()
        put("${path(plate)}/opening/${UUID.randomUUID()}", incoming(unit))
        releaseTransaction.executeWithoutResult {
            reservations.reserve(PlantId("eduk"), order, listOf(plateLine(plate, unit, "30")))
        }
        val barrier = CyclicBarrier(2)
        val outcomes = Executors.newFixedThreadPool(2).use { pool ->
            pool.invokeAll(
                List(2) {
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        try {
                            releaseTransaction.executeWithoutResult {
                                reservations.consume(
                                    group,
                                    PlantId("eduk"),
                                    listOf(OrderDebit(order, UUID.randomUUID(), listOf(plateLine(plate, unit, "60")))),
                                    erp.shared.kernel.Actor("local", "operator"),
                                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC),
                                )
                            }
                            200
                        } catch (_: DomainError.Conflict) {
                            409
                        }
                    }
                },
            ).map { it.get(15, TimeUnit.SECONDS) }.sorted()
        }
        // Economia: a trava serializa as duas baixas; a segunda passa do livre e deixa o estoque negativo, sem recusa.
        assertEquals(listOf(200, 200), outcomes)
        val balance = get(path(plate))
        assertEquals(listOf("-20", "0", "-20"), listOf("physical", "reserved", "available").map { balance[it].stringValue() })
        assertEquals(3, balance["movements"].size())
    }

    @Test fun rejectsIncompatibleReservationsWithoutHoldingMaterial() {
        val stocked = listOf(material(), material()).sortedBy { it.first }
        val (first, firstUnit) = stocked.first()
        val (second, secondUnit) = stocked.last()
        for ((materialId, unitId) in stocked) {
            put("${path(materialId)}/opening/${UUID.randomUUID()}", incoming(unitId))
        }
        fun rejects(line: ReservationLine) {
            val error = assertThrows(DomainError.Conflict::class.java) {
                releaseTransaction.executeWithoutResult {
                    reservations.reserve(
                        PlantId("eduk"),
                        UUID.randomUUID(),
                        listOf(line, plateLine(first, firstUnit, "1")),
                    )
                }
            }
            assertEquals(DomainError.Conflict::class, error::class)
            assertEquals("0", get(path(first))["reserved"].stringValue())
            assertEquals("0", get(path(second))["reserved"].stringValue())
        }
        for (invalid in listOf("0", "1000000000000", "0.0000001", "101")) {
            rejects(ReservationLine(second, secondUnit, Quantity.of(invalid.toBigDecimal()), "Placa", "PL"))
        }
        rejects(plateLine(second, firstUnit, "1"))
        rejects(ReservationLine(UUID.randomUUID(), secondUnit, Quantity.of("1".toBigDecimal()), "Placa", "PL"))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/stock/materials/{materialId}/reversals/{requestId}")
    fun serializesReservationAndReversalOfTheSameStock() {
        val (plate, unit) = material()
        val opening = UUID.randomUUID()
        put("${path(plate)}/opening/$opening", incoming(unit))
        val start = CyclicBarrier(2)
        val outcomes = Executors.newFixedThreadPool(2).use { pool ->
            val reserve = pool.submit<Int> {
                start.await(10, TimeUnit.SECONDS)
                try {
                    releaseTransaction.executeWithoutResult {
                        reservations.reserve(
                            PlantId("eduk"),
                            UUID.randomUUID(),
                            listOf(plateLine(plate, unit, "30")),
                        )
                    }
                    200
                } catch (_: DomainError.Conflict) {
                    409
                }
            }
            val reversal = pool.submit<Int> {
                start.await(10, TimeUnit.SECONDS)
                mvc.put("${path(plate)}/reversals/${UUID.randomUUID()}") {
                    with(admin)
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(reverse(opening))
                }.andReturn().response.status
            }
            listOf(reserve.get(15, TimeUnit.SECONDS), reversal.get(15, TimeUnit.SECONDS))
        }
        assertEquals(listOf(200, 409), outcomes.sorted())
        val expected = if (outcomes.first() == 200) listOf("100", "30", "70") else listOf("0", "0", "0")
        val balance = get(path(plate))
        assertEquals(expected, listOf("physical", "reserved", "available").map { balance[it].stringValue() })
        // Contra a própria repetição, o estorno entra uma vez.
        val (again, sameUnit) = material()
        val source = UUID.randomUUID()
        put("${path(again)}/opening/$source", incoming(sameUnit))
        val twice = Command(HttpMethod.PUT, "${path(again)}/reversals/${UUID.randomUUID()}", json.writeValueAsString(reverse(source)))
        assertEquals(listOf(200, 200), mvc.race(admin, twice, twice))
        assertEquals(2, get(path(again))["movements"].size())
    }

    @Test fun reconcilesReceiptsAndLinkedReversals() {
        val (id, unit) = material()
        val path = path(id)
        val opening = UUID.randomUUID()
        val receipt = UUID.randomUUID()
        val reversal = UUID.randomUUID()
        assertEquals("0", get(path)["physical"].stringValue())
        put("$path/opening/$opening", incoming(unit))
        put("$path/receipts/$receipt", incoming(unit, "1.250000"))
        val after = put("$path/reversals/$reversal", reverse(opening))
        assertEquals("1.25", after["available"].stringValue())
        val movements = after["movements"].toList().reversed()
        assertEquals(listOf("100", "1.25", "-100"), movements.map { it["quantity"].stringValue() })
        assertEquals(listOf("opening", "receipt", "reversal"), movements.map { it["kind"].stringValue() })
        assertEquals(opening.toString(), movements.last()["sourceId"].stringValue())
        // P5.1: totais no banco, marca de estorno e origem vêm prontas; o cursor é a sequência do último movimento lido.
        assertTrue(after["opened"].booleanValue())
        assertTrue(after["next"].isNull)
        assertEquals(listOf(true, false, false), movements.map { it["reversed"].booleanValue() })
        assertEquals("opening", movements.last()["sourceKind"].stringValue())
        assertEquals(movements.first()["occurredAt"], movements.last()["sourceAt"])
        val newest = db.queryForObject("select sequence_id from stock_movement where request_id=?", Long::class.java, reversal)
        val older = get("$path?after=$newest")
        assertEquals(listOf("1.25", "100"), older["movements"].toList().map { it["quantity"].stringValue() })
        assertEquals("1.25", older["physical"].stringValue())
        assertTrue(older["opened"].booleanValue())
        get("$path?after=ontem", 400)
        assertEquals(after, put("$path/reversals/$reversal", reverse(opening)))
        assertEquals(after, put("$path/receipts/$receipt", incoming(unit, "1.25")))
        assertEquals(after, get(path))
        put("$path/reversals/$reversal", reverse(receipt), 409)
        put("$path/reversals/${UUID.randomUUID()}", reverse(opening), 409)
        put("$path/reversals/${UUID.randomUUID()}", reverse(reversal), 409)
        put("$path/reversals/${UUID.randomUUID()}", reverse(UUID.randomUUID()), 404)
        put("$path/opening/${UUID.randomUUID()}", incoming(unit), 409)
        put("$path/receipts/$opening", incoming(unit), 409)
        put("$path/receipts/$receipt", incoming(unit, "1.2"), 409)
        put("$path/receipts/$receipt", incoming(UUID.randomUUID(), "1.25"), 409)
        assertEquals(after, get(path))
    }

    @Test fun checksPrecisionUnitAndHistoricalCatalog() {
        val (id, unit) = material()
        val path = path(id)
        val entry = UUID.randomUUID()
        for (bad in listOf("0", "-1", "1.1234567", "1000000000000", "1e2", 100)) {
            put("$path/receipts/$entry", incoming(unit, bad), 400)
        }
        // ADR 0016: a quantidade digitada tem no máximo duas casas, na entrada e no saldo inicial.
        for (route in listOf("receipts/$entry", "opening/${UUID.randomUUID()}")) {
            assertEquals("Informe no máximo 2 casas decimais.", put("$path/$route", incoming(unit, "1.125"), 400)["error"].stringValue())
        }
        put("$path/receipts/$entry", incoming(UUID.randomUUID()), 400)
        val before = get("/api/units/eduk/stock/materials").single { it["id"].stringValue() == id.toString() }
        assertTrue(before["canReceive"].booleanValue())
        val history = put("$path/receipts/$entry", incoming(unit, "999999999999.99"))
        assertEquals("999999999999.99", history["physical"].stringValue())
        put("$path/opening/${UUID.randomUUID()}", incoming(unit), 409)

        val group = "mundo-eduk"
        val original = catalog.get(GroupId(group), id, Kind.MATERIAL)
        val newUnit = catalog.save(GroupId(group), Kind.UNIT, ItemInput("g-$id", "Grama", "massa"), null)
        // Remove the referencing material first during cleanup.
        createdItems.add(0, newUnit.id)
        assertThrows(DomainError.Conflict::class.java) {
            catalog.edit(GroupId(group), Kind.MATERIAL, original.value.copy(unitId = newUnit.id), id)
        }
        catalog.edit(GroupId(group), Kind.MATERIAL, original.value.copy(name = "Renomeado"), id)
        // Dado anterior à trava do cadastro (auditoria 2.15): a unidade já tinha sido trocada com saldo.
        db.update("update item set unit_id=? where id=?", newUnit.id, id)
        put("$path/receipts/${UUID.randomUUID()}", incoming(newUnit.id), 409)
        val changed = get("/api/units/eduk/stock/materials").single { it["id"].stringValue() == id.toString() }
        assertFalse(changed["canReceive"].booleanValue())
        // Compras também não aceita a entrada: a matéria-prima que já não aceitava continua assim (defeito 16).
        assertFalse(
            get("/api/units/eduk/purchases/materials").single {
                it["id"].stringValue() == id.toString()
            }["canReceive"].booleanValue(),
        )
        assertEquals(before["unitCode"], changed["unitCode"])
        assertEquals("Renomeado", changed["name"].stringValue()) // o nome segue o cadastro; a unidade do saldo fica a histórica
        catalog.edit(GroupId(group), Kind.MATERIAL, original.value.copy(name = "Renomeado", unitId = newUnit.id, active = false), id)
        assertFalse(get("/api/units/eduk/stock/materials").single { it["id"].stringValue() == id.toString() }["canReceive"].booleanValue())
        put("$path/receipts/${UUID.randomUUID()}", incoming(unit), 409)
        assertEquals(history, put("$path/receipts/$entry", incoming(unit, "999999999999.99")))
        assertEquals(history, get(path))
        assertEquals("0", put("$path/reversals/${UUID.randomUUID()}", reverse(entry))["physical"].stringValue())
        val (unused, unavailableUnit) = material()
        val stale = catalog.get(GroupId(group), unavailableUnit, Kind.UNIT)
        catalog.edit(GroupId(group), Kind.UNIT, stale.value.copy(active = false), unavailableUnit)
        assertTrue(get("/api/units/eduk/stock/materials").none { it["id"].stringValue() == unused.toString() })
        get(path(unused), 404)
        put("${path(unused)}/receipts/${UUID.randomUUID()}", incoming(unavailableUnit), 404)
    }

    @Test fun isolatesPlantsAndLimitsStockGrants() {
        val (id, unit) = material()
        val key = UUID.randomUUID()
        val path = path(id)
        db.update("insert into plant(id,group_id,name) values (?,'mundo-eduk',?)", secondPlant, secondPlant)
        put("$path/opening/$key", incoming(unit))
        assertEquals("0", get(path(id, secondPlant))["available"].stringValue())
        assertEquals("25", put("${path(id,secondPlant)}/opening/$key", incoming(unit, "25"))["physical"].stringValue())
        val (other, otherUnit) = material()
        put("${path(other)}/receipts/$key", incoming(otherUnit), 409)
        put("${path(other)}/reversals/$key", reverse(key), 409)
        get(path, 403, regional)
        get(path(id, "birigui"), 404, regional)
        get("/api/units/birigui/stock/materials", 200, regional)
        put("${path(id,"birigui")}/receipts/$key", incoming(unit), 403, regional)
        val writeOnly = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000003").issuer(System.getenv("OIDC_ISSUER")) }
        val role = "stock-write-only-" + UUID.randomUUID()
        db.update("insert into job_role(id,name) values (?,?)", role, role)
        try {
            db.update("insert into role_action(role_id,action) values (?,'stock.write')", role)
            db.update(
                """insert into assignment(group_id,account_id,role_id,plant_id)
                values ('mundo-eduk','00000000-0000-4000-8000-000000000003',?,'eduk')""",
                role,
            )
            get(path, 403, writeOnly)
            put("$path/receipts/${UUID.randomUUID()}", incoming(unit), 403, writeOnly)
        } finally {
            db.update("delete from assignment where role_id=?", role)
            db.update("delete from role_action where role_id=?", role)
            db.update("delete from job_role where id=?", role)
        }
        get(path(UUID.randomUUID()), 404)
        put("${path(UUID.randomUUID())}/receipts/$key", incoming(unit), 404)
    }

    /**
     * Composição, 1.4: o extrato mostra o preço em uso de Compras, só para leitura, e o preço total do físico (11/12) a quem vê
     * `stock.data.costs`.
     */
    @Test fun thePriceInUseIsShownOnlyWithTheCostsField() {
        val (id, unit) = material()
        put("${path(id)}/opening/${UUID.randomUUID()}", incoming(unit))
        assertTrue(get(path(id))["priceInUse"].isNull)
        put("/api/units/eduk/purchases/prices/$id", mapOf("unitId" to unit, "unitPrice" to "12.5"))
        val member = "00000000-0000-4000-8000-000000000001"
        val ana = jwt().jwt { it.subject(member).issuer(System.getenv("OIDC_ISSUER")) }
        fun grant(key: String) = db.update(
            "insert into person_rule(plant_id,account_id,permission_key,decision) values('eduk',?,?,'allow')",
            member,
            key,
        )
        db.update("insert into user_policy(plant_id,account_id) values('eduk',?)", member)
        try {
            grant("stock.open")
            grant("stock.write")
            val hidden = get(path(id), actor = ana)
            assertTrue(hidden["priceInUse"].isNull)
            assertTrue(hidden["stockValue"].isNull)
            assertFalse(hidden["showsCosts"].booleanValue())
            grant("stock.data.costs")
            val shown = get(path(id), actor = ana)
            assertTrue(shown["showsCosts"].booleanValue())
            assertEquals(listOf("12.50", "typed"), listOf("unitPrice", "source").map { shown["priceInUse"][it].stringValue() })
            // Preço total, 11/12: os 100 do inventário inicial a R$ 12,50.
            assertEquals("1250.00", shown["stockValue"].stringValue())
        } finally {
            db.update("delete from person_rule where plant_id='eduk' and account_id=?", member)
            db.update("delete from user_policy where plant_id='eduk' and account_id=?", member)
        }
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/stock/materials/{materialId}/opening/{requestId}")
    fun serializesCompetingFirstMovements() {
        fun compete(id: UUID, unit: UUID, keys: List<UUID>): List<Int> {
            val start = CyclicBarrier(2)
            return Executors.newFixedThreadPool(2).use { pool ->
                pool.invokeAll(
                    keys.map { key ->
                        Callable {
                            start.await(10, TimeUnit.SECONDS)
                            mvc.put("${path(id)}/opening/$key") {
                                with(admin)
                                contentType = MediaType.APPLICATION_JSON
                                content = json.writeValueAsString(incoming(unit))
                            }.andReturn().response.status
                        }
                    },
                ).map { it.get(15, TimeUnit.SECONDS) }.sorted()
            }
        }
        val (first, unit) = material()
        val key = UUID.randomUUID()
        assertEquals(listOf(200, 200), compete(first, unit, listOf(key, key)))
        val (second, secondUnit) = material()
        assertEquals(listOf(200, 409), compete(second, secondUnit, List(2) { UUID.randomUUID() }))
        for (material in listOf(first, second)) {
            val balance = get(path(material))
            assertEquals(1, balance["movements"].size())
            assertEquals("100", balance["available"].stringValue())
        }
    }
}
