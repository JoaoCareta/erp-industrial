package erp

import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Races
import erp.planning.application.KitsSeparated
import erp.planning.application.SeparationCancelled
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Reason
import erp.shared.kernel.RouteStep
import erp.stock.application.PartMoved
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Planejamento: a separação de peças para a OS e a capacidade de montagem. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class SeparationFlowTest : OrderScenario() {
    /**
     * A OS de 10 kits recebe da reserva automática 20 rodas e 10 telhados, reservados para ela (A2-26); o resto do inventário
     * fica livre e é a capacidade dividida entre os dois produtos. A separação da OS usa primeiro as peças dela.
     */
    @Test fun separationMovesSharedCapacityAndReceiptConsumesItOnce(events: ApplicationEvents) {
        val roof = item(Kind.PART, "Telhado")
        val other = item(Kind.PRODUCT, "Outra casa")
        val piece = PieceLine(wheel, 2, listOf(RouteStep("Corte")))
        for ((id, parts) in listOf(product to listOf(piece, PieceLine(roof, 1, listOf(RouteStep("Corte")))), other to listOf(piece))) {
            val draft = sheets.create(GroupId(group), id, Sheet(parts, emptyList()))
            sheets.publishIn(db, plant, GroupId(group), id, draft, draft.revision, Actor("teste", "Engenharia"))
        }
        val planning = "/api/units/$plant/planning"
        fun opening(part: UUID, count: Int) = movePart(part, "opening", count, "Estoque conferido")
        opening(wheel, 30)
        val id = UUID.randomUUID()
        put("$base/$id", command(10))
        put("$base/$id/release")
        val selections = "$planning/products/$product/versions/1/orders"
        assertEquals(10, get(selections).single()["remaining"].intValue())
        val path = "$planning/orders/$id/separations/${UUID.randomUUID()}"
        put(path, mapOf("quantity" to 1), 409)
        opening(roof, 20)
        val dashboard = "/api/units/$plant/dashboard/current/assembly"
        fun capacities() = get(dashboard)["rows"].toList().map { it["kits"].intValue() }
        assertEquals(listOf(5, 5), capacities())
        val confirmed = put(path, mapOf("quantity" to 1))
        assertEquals(confirmed, put(path, mapOf("quantity" to 1)))
        put(path, mapOf("quantity" to 2), 409)
        assertEquals(listOf(5, 5), capacities())
        val receipt = UUID.randomUUID()
        put("$base/$id/finished-receipts/$receipt", mapOf("quantity" to 1))
        put("$base/$id/finished-receipts/$receipt", mapOf("quantity" to 1))
        val capacity = "$planning/products/$product/versions/1/capacity"
        val part = get(capacity)["parts"].first()
        assertEquals(listOf(28, 18, 10), listOf("ready", "reserved", "free").map { part[it].intValue() })
        assertEquals(1, get(selections).single()["separations"].single()["consumed"].intValue())
        val corrected = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 0, "reason" to "Conferência")
        put("$base/$id/corrections/${UUID.randomUUID()}", corrected)
        assertEquals(20, get(capacity)["parts"].first()["reserved"].intValue())
        put("$path/cancellation")
        put("$path/cancellation")
        assertEquals(listOf(5, 5), capacities())
        // Fatos e auditoria só quando grava: a repetição da separação e do cancelamento não publica de novo. Cada peça aparece no
        // inventário e outra vez no cancelamento, que a devolve ao livre.
        val moved = events.stream(PartMoved::class.java).map { it.partId }.toList()
        assertEquals(mapOf(wheel to 2, roof to 2), moved.groupingBy { it }.eachCount())
        assertEquals(listOf(1), events.stream(KitsSeparated::class.java).map { it.kits }.toList())
        assertEquals(listOf(id), events.stream(SeparationCancelled::class.java).map { it.orderId }.toList())
        val cancelled = db.queryForList(
            "select reason from access_audit where action='planning.separation.cancel' and target like ?",
            String::class.java,
            "%/$id/%",
        )
        assertEquals(listOf("1 unidades"), cancelled)
        // Uma OS liberada de outro produto não aparece entre as escolhas; outra versão do mesmo produto também não.
        val foreign = UUID.randomUUID()
        put("$base/$foreign", command(10) + ("productId" to other))
        put("$base/$foreign/release")
        assertEquals(id.toString(), get(selections).single()["orderId"].stringValue())
        assertTrue(get("$planning/products/$product/versions/2/orders").isEmpty)
        assertEquals(foreign.toString(), get("$planning/products/$other/versions/1/orders").single()["orderId"].stringValue())
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/planning/orders/{id}/separations/{key}")
    fun concurrentAssemblyOrdersCannotSeparateTheLastKitTwice() {
        publish()
        val planning = "/api/units/$plant/planning"
        val orders = List(2) { UUID.randomUUID() }
        orders.forEach {
            put("$base/$it", command(1))
            put("$base/$it/release")
            put("$base/$it/reports/${UUID.randomUUID()}", work(quantity = 4))
        }
        // As duas já cortaram o lote e não precisam de peça: a reserva automática deixa livres as 4 rodas contadas (ADR 0017).
        movePart(wheel, "opening", 4)
        val barrier = CyclicBarrier(2)
        val results = Executors.newFixedThreadPool(2).use { pool ->
            pool.invokeAll(
                orders.map { id ->
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put("$planning/orders/$id/separations/${UUID.randomUUID()}") {
                            with(admin)
                            contentType = MediaType.APPLICATION_JSON
                            content = """{"quantity":1}"""
                        }.andReturn().response.status
                    }
                },
            ).map { it.get(20, TimeUnit.SECONDS) }
        }
        assertEquals(listOf(200, 409), results.sorted())
        val winner = orders[results.indexOf(200)]
        put("$base/$winner/closure", mapOf("reason" to "Fim da montagem"))
        val loser = orders[results.indexOf(409)]
        val path = "$planning/orders/$loser/separations/${UUID.randomUUID()}"
        put(path, mapOf("quantity" to 2), 409)
        for (invalid in listOf(0, 1.5, "1", 2147483648L)) put(path, mapOf("quantity" to invalid), 400)
        put(path, mapOf("quantity" to 1))
        put("$planning/orders/$loser/separations/${UUID.randomUUID()}/cancellation", status = 404)
    }

    /** Volta ao 10/10, 3.8: a escolha de OS para separar filtra no SQL e lê os kits conferidos de todas as OS de uma vez. */
    @Test fun assemblyChoicesReadTheReceivedKitsOfEveryOrderAtOnce() {
        publish()
        val ids = (1..3).map {
            UUID.randomUUID().also { id ->
                put("$base/$id", command(10))
                put("$base/$id/release")
            }
        }
        finishRouting("$base/${ids[1]}")
        put("$base/${ids[1]}/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 4))
        val choices = get("/api/units/$plant/planning/products/$product/versions/1/orders").toList()
        assertEquals(ids.reversed().map(UUID::toString), choices.map { it["orderId"].stringValue() })
        assertEquals(listOf(10, 6, 10), choices.map { it["remaining"].intValue() })
    }

    @Test fun recountPreservesQuantityReceivedBeforeTheFirstSeparation() {
        publish()
        val id = UUID.randomUUID()
        val receipt = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command(10))
        put("$order/release")
        finishRouting("$order")
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 2))
        val planning = "/api/units/$plant/planning"
        movePart(wheel, "opening", 12)
        put("$planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 3))
        val choices = "$planning/products/$product/versions/1/orders"
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 1, "reason" to "Contagem física")
        put("$order/corrections/${UUID.randomUUID()}", recount + ("receiptId" to UUID.randomUUID()), 404)
        put("$order/corrections/${UUID.randomUUID()}", recount)
        assertEquals(0, get(choices).single()["separations"].single()["consumed"].intValue())
        put("$order/corrections/${UUID.randomUUID()}", recount + mapOf("counted" to 2, "revision" to 1))
        assertEquals(1, get(choices).single()["separations"].single()["consumed"].intValue())
        put("$order/corrections/${UUID.randomUUID()}", recount + ("revision" to 2))
        assertEquals(0, get(choices).single()["separations"].single()["consumed"].intValue())
    }

    @Test fun cancellingAPartialSeparationPreservesUsedPiecesUntilRecount() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        val prefix = "/api/units/$plant/planning"
        val first = "$prefix/orders/$id/separations/${UUID.randomUUID()}"
        val second = "$prefix/orders/$id/separations/${UUID.randomUUID()}"
        val capacity = "$prefix/products/$product/versions/1/capacity"
        fun totals() = get(capacity)["parts"].single().let { row -> listOf("ready", "reserved", "free").map { row[it].intValue() } }
        put(order, command(10))
        put(first, mapOf("quantity" to 1), 409)
        put("$order/release")
        movePart(wheel, "opening", 12)
        put(first, mapOf("quantity" to 1))
        put(second, mapOf("quantity" to 2))
        val receipt = UUID.randomUUID()
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 2))
        assertEquals(listOf(4, 4, 0), totals())
        // A2-26: as 12 rodas do inventário foram dadas à OS liberada, e a separação dela as usa primeiro; o que a separação
        // cancelada não montou volta a ficar reservado para a OS, não ao livre.
        assertEquals(1, put("$second/cancellation")["consumed"].intValue())
        assertEquals(listOf(4, 4, 0), totals())
        put(
            "$order/corrections/${UUID.randomUUID()}",
            mapOf("receiptId" to receipt, "revision" to 0, "counted" to 0, "reason" to "Recontagem"),
        )
        assertEquals(listOf(12, 12, 0), totals())
        put("$prefix/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 2))
        assertEquals(listOf(4, 4, 0), totals())
    }

    @Test fun capacityUsesFreePartsAndIgnoresReplayedAssembly() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command(kits = 10))
        put("$order/release")
        put("$order/reports/${UUID.randomUUID()}", work(quantity = 40))
        put("$order/reports/${UUID.randomUUID()}", work(step = 1, quantity = 40))
        val planning = "/api/units/$plant/planning"
        val capacity = "$planning/products/$product/versions/1/capacity"
        // As 40 ficam com a OS enquanto ela está aberta; o encerramento as deixa livres.
        assertEquals(0, get(capacity)["kits"].intValue())
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(10, get(capacity)["kits"].intValue())
        val command = mapOf("kind" to "assembly", "quantity" to 20, "reason" to "Cinco kits montados")
        val consume = "${parts(wheel)}/movements/${UUID.randomUUID()}"
        put(consume, command)
        put(consume, command)
        assertEquals(5, get(capacity)["kits"].intValue())
        movePart(wheel, "assembly", 21, status = 409)
    }

    @Test fun pieceMovementsProtectHeldStockAndTraceReversals() {
        publish()
        val root = "/api/units/$plant/planning"
        assertEquals(product.toString(), get("$root/products").single()["productId"].stringValue())
        val moves = "${parts(wheel)}/movements"
        fun move(kind: String, n: Any, status: Int = 200, origin: UUID? = null): UUID {
            val key = UUID.randomUUID()
            put("$moves/$key", mapOf("kind" to kind, "quantity" to n, "reason" to "Conferência", "origin" to origin), status)
            return key
        }
        move("opening", 40)
        move("opening", 1, 409)
        move("reserve", 12)
        move("assembly", 29, 409)
        move("release", 13, 409)
        move("assembleReserved", 2)
        move("release", 10)
        val loss = move("loss", 1)
        move("reversal", 2, 409, loss)
        val rev = move("reversal", 1, origin = loss)
        move("reversal", 1, 409, rev)
        move("reversal", 1, 409, loss)
        move("reversal", 1, 409, UUID.randomUUID())
        move("loss", 1, 400, loss)
        move("other", 1, 400)
        move("reserve", 0, 400)
        move("reserve", 1.5, 400)
        move("reserve", 2147483648L, 400)
        val key = UUID.randomUUID()
        val path = "$moves/$key"
        val command = mapOf("kind" to "assembly", "quantity" to 1, "reason" to "Motivo")
        put(path, command)
        for (change in listOf(mapOf("kind" to "loss"), mapOf("quantity" to 2), mapOf("reason" to "Outro"), mapOf("origin" to loss))) {
            put(path, command + change, 409)
        }
        // A chave já usada nesta peça não serve a outra.
        put("${parts(item(Kind.PART, "Outra"))}/movements/$key", command, 409)
        put("$moves/${UUID.randomUUID()}", command + ("reason" to ""), 400)
        assertEquals(7, get(parts(wheel))["history"]["items"].size())
    }

    /** O motivo do movimento de peças passa por `Reason.of`, como os outros motivos: só caracteres invisíveis é recusado (FC1). */
    @Test fun pieceMoveRefusesAReasonMadeOnlyOfInvisibleCharacters() {
        publish()
        for (reason in listOf("​⁠", " ", "x".repeat(Reason.MAX_LENGTH + 1))) {
            val error = movePart(wheel, "opening", 1, reason, 400)["error"].stringValue()
            assertEquals("Informe um motivo de até ${Reason.MAX_LENGTH} caracteres.", error)
        }
        assertEquals(0, get(parts(wheel))["history"]["items"].size())
        assertEquals("Abertura", movePart(wheel, "opening", 1, "  Abertura​ ")["history"]["items"].single()["reason"].stringValue())
    }

    @Test fun capacityUsesEveryMandatoryPartIncludingAnEmptyBin() {
        val frame = item(Kind.PART, "Base")
        val cap = item(Kind.PART, "Tampa")
        val sheet =
            Sheet(
                listOf(
                    PieceLine(wheel, 2, listOf(RouteStep("Corte"))),
                    PieceLine(frame, 1, listOf(RouteStep("Montagem"))),
                    PieceLine(cap, 1, listOf(RouteStep("Limpeza"))),
                ),
                emptyList(),
            )
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        val root = "/api/units/$plant/planning"
        val capacity = "$root/products/$product/versions/1/capacity"
        movePart(wheel, "opening", 40)
        movePart(wheel, "assembly", 30)
        movePart(frame, "opening", 3)
        assertEquals(0, get(capacity)["kits"].intValue())
        movePart(cap, "opening", 20)
        assertEquals(3, get(capacity)["kits"].intValue())
        movePart(cap, "reserve", 1, "x".repeat(501), 400)
        movePart(frame, "reserve", 1)
        assertEquals(2, get(capacity)["kits"].intValue())
    }
}
