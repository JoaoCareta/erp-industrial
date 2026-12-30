package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.planning.PartBalance
import erp.stock.api.planning.PartStock
import erp.stock.api.production.PartDemand
import erp.stock.api.production.StockNeed
import erp.stock.application.PartMoved
import erp.stock.application.PartsToOffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

private const val WAIT_SECONDS = 20L

/** A Produção de verdade, que falha ao ser perguntada pelas peças de [failing] e, com [together], espera a outra oferta chegar. */
class RehearsedDemand(private val real: PartDemand) : PartDemand by real {
    val failing: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    @Volatile var together: CyclicBarrier? = null

    override fun lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed> {
        check(part !in failing) { "Falha de ensaio na oferta" }
        together?.await(WAIT_SECONDS, TimeUnit.SECONDS)
        return real.lockNeeds(plant, part, stage)
    }
}

/** O saldo de peças por etapa (ADR 0017): a etapa em que a peça parou, o custo médio e quem lança. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class PartStageStockTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val stock: PartStock,
    val demand: RehearsedDemand,
    val context: ApplicationContext,
) {
    @TestConfiguration
    class Rehearsal {
        @Bean
        @Primary
        fun rehearsedDemand(@Qualifier("stockPartDemand") real: PartDemand) = RehearsedDemand(real)
    }

    private val account = UUID.randomUUID()
    private val group = "stage-parts-group-$account"
    private val plant = "stage-parts-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    private val admin = user(account)

    @BeforeEach fun factory() {
        demand.together = null
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            issuer,
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    private fun item(kind: Kind, name: String): UUID =
        catalog.save(GroupId(group), kind, ItemInput(UUID.randomUUID().toString(), name, "contagem"), null).id
    private val village by lazy { item(Kind.PRODUCT, "Vila Natalina") }
    private val part by lazy { item(Kind.PART, "Chalé A") }
    private val parts = "/api/units/$plant/stock/parts"

    /** A peça A em Corte, Pintura e Montagem; a Montagem é a última etapa, a da peça pronta. */
    private fun publish(vararg stages: String = arrayOf("Corte", "Pintura", "Montagem")) {
        val draft = sheets.create(GroupId(group), village, Sheet(listOf(PieceLine(part, 1, stages.map { RouteStep(it) })), emptyList()))
        sheets.publish(GroupId(group), village, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    /** Conta gerenciada da fábrica com as [keys] liberadas na unidade inteira. */
    private fun person(vararg keys: String): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Pessoa")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, id)
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, id, key)
        }
        return user(id)
    }

    private fun put(path: String, body: Any? = null, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.put(path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun move(
        kind: String,
        quantity: Int,
        stage: String? = null,
        unitCost: String? = null,
        status: Int = 200,
        actor: RequestPostProcessor = admin,
        key: UUID = UUID.randomUUID(),
        origin: UUID? = null,
    ) = put(
        "$parts/$part/movements/$key",
        mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem", "stage" to stage, "unitCost" to unitCost, "origin" to origin)
            .filterValues { it != null },
        status,
        actor,
    )

    private fun row(actor: RequestPostProcessor = admin) = get(parts, actor = actor).single {
        it["partId"].stringValue() == part.toString()
    }

    private fun stageLine(row: JsonNode, stage: String) = row["stages"].single { it["stage"].stringValue() == stage }

    private fun counts(node: JsonNode) = listOf("physical", "reserved", "free").map { node[it].longValue() }

    @Test fun openingByStageShowsBalanceAndAverageCost() {
        publish()
        move("opening", 10, "Corte", "2.50")
        move("opening", 4)
        val row = row()
        assertEquals(listOf(4L, 0L, 4L), counts(row))
        assertTrue(row["averageCost"].isNull)
        val cut = stageLine(row, "Corte")
        assertEquals(listOf(10L, 0L, 10L), counts(cut))
        assertEquals("2.50", cut["averageCost"].stringValue())
        assertEquals("2.50", get("$parts/$part")["stages"].single()["averageCost"].stringValue())
        val reader = person("stock.open")
        assertTrue(stageLine(row(reader), "Corte")["averageCost"].isNull)
        val history = get("$parts/$part", actor = reader)["history"]["items"].toList()
        assertTrue(history.all { it["unitCost"] == null })
        assertEquals("2.50", get("$parts/$part")["history"]["items"].single { it["stage"] != null }["unitCost"].stringValue())
        move("opening", 3, "Pintura", "1.00", 403, person("stock.open", "stock.write"))
        move("opening", 3, "Pintura", "2.555", 400)
        move("loss", 1, "Corte", "1.00", 400)
        move("opening", 3, "Pintura", "1.00", 200, person("stock.open", "stock.write", "stock.data.costs"))
    }

    @Test fun oldMovementsWithoutStageStayReady() {
        publish()
        db.update("insert into piece_account(plant_id,part_id) values(?,?)", plant, part)
        db.update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,actor_subject,actor_issuer)
            values(?,?,?,'opening',5,5,0,'Antigo','teste','teste')""",
            plant,
            part,
            UUID.randomUUID(),
        )
        assertEquals(listOf(5L, 0L, 5L), counts(row()))
        assertTrue(row()["stages"].isEmpty)
        assertEquals(5, get("/api/units/$plant/planning/products/$village/versions/1/capacity")["parts"].single()["ready"].intValue())
        val order = UUID.randomUUID()
        put("/api/units/$plant/production-orders/$order", mapOf("productId" to village, "version" to 1, "quantity" to 2))
        put("/api/units/$plant/production-orders/$order/release")
        // A2-26: as 2 prontas que a OS recebeu na liberação ficam reservadas para ela, e a separação dela as usa primeiro.
        assertEquals(listOf(5L, 2L, 3L), counts(row()))
        put("/api/units/$plant/planning/orders/$order/separations/${UUID.randomUUID()}", mapOf("quantity" to 2))
        assertEquals(listOf(5L, 2L, 3L), counts(row()))
    }

    @Test fun capacityIgnoresPartsStoppedAtOtherStages() {
        publish()
        move("opening", 10, "Corte")
        assertEquals(emptyMap<UUID, PartBalance>(), stock.balances(GroupId(group), PlantId(plant), setOf(part)))
        val capacity = "/api/units/$plant/planning/products/$village/versions/1/capacity"
        assertEquals(0, get(capacity)["parts"].single()["ready"].intValue())
        move("opening", 4)
        assertEquals(mapOf(part to PartBalance(4, 0)), stock.balances(GroupId(group), PlantId(plant), setOf(part)))
        assertEquals(4, get(capacity)["parts"].single()["ready"].intValue())
    }

    @Test fun stageRulesAtTheRoute() {
        publish()
        move("opening", 10, "Corte")
        move("reserve", 1, "Corte", status = 409)
        move("excess", 1, "Corte", status = 400)
        move("opening", 1, "Limpeza", status = 409)
        move("opening", 1, "Montagem", status = 409)
        assertEquals(listOf("Corte", "Pintura"), get("$parts/$part")["stageNames"].toList().map { it.stringValue() })
    }

    /** A resposta se perdeu e a etapa saiu da ficha antes de a pessoa repetir: a repetição confirma o que já está gravado. */
    @Test fun aRepeatedMoveIsConfirmedAfterItsStageLeavesTheSheet() {
        publish()
        val key = UUID.randomUUID()
        move("opening", 10, "Pintura", key = key)
        publish("Corte", "Montagem")
        move("opening", 10, "Pintura", key = key)
        assertEquals(listOf(10L, 0L, 10L), counts(stageLine(row(), "Pintura")))
        move("opening", 9, "Pintura", key = key, status = 409)
        move("gain", 1, "Pintura", status = 409)
    }

    @Test fun stockKeeperRecordsPartMovements() {
        publish()
        val keeper = person("stock.open", "stock.write")
        move("opening", 10, "Corte", actor = keeper)
        val gain = UUID.randomUUID()
        move("gain", 2, "Corte", actor = keeper, key = gain)
        assertEquals(listOf(12L, 0L, 12L), counts(stageLine(row(), "Corte")))
        move("reversal", 2, "Corte", actor = keeper, origin = gain)
        assertEquals(listOf(10L, 0L, 10L), counts(stageLine(row(), "Corte")))
        move("opening", 3, "Pintura")
        assertEquals(listOf(3L, 0L, 3L), counts(stageLine(row(), "Pintura")))
    }

    @Test fun readerWithoutStockWriteCannotMoveParts() {
        publish()
        val reader = person("stock.open")
        move("opening", 1, "Corte", status = 403, actor = reader)
        assertEquals(listOf(0L, 0L, 0L), counts(row(reader)))
    }

    /** A OS de [kits] unidades da Vila, liberada sem peça no estoque: espera [kits] peças. */
    private fun waitingOrder(kits: Int): UUID {
        publish()
        val id = UUID.randomUUID()
        val order = "/api/units/$plant/production-orders/$id"
        put(order, mapOf("productId" to village, "version" to 1, "quantity" to kits))
        put("$order/release")
        return id
    }

    /** A entrada de 5 peças no Corte é gravada, e a oferta dela falha. */
    private fun entryWhoseOfferFails(key: UUID = UUID.randomUUID()) {
        demand.failing += part
        move("opening", 5, "Corte", key = key)
        assertEquals(0, allocated())
    }

    private fun allocated() =
        db.one("select coalesce(sum(quantity),0) from piece_movement where plant_id=? and kind='allocate'", Int::class.java, plant)

    private fun pending() = db.one("select count(*) from part_offer where plant_id=?", Int::class.java, plant)

    /** O que o sistema faz uma vez ao subir. */
    private fun start() = context.getBeansOfType(ApplicationRunner::class.java).values.forEach { it.run(DefaultApplicationArguments()) }

    /** ADR 0044: a oferta que falhou fica gravada, a entrada de outra peça a refaz, e a seguinte não reserva de novo. */
    @Test fun anOfferThatFailedIsMadeAgain() {
        waitingOrder(2)
        entryWhoseOfferFails()
        demand.failing.clear()
        repeat(2) {
            val other = item(Kind.PART, "Telhado $it")
            put("$parts/$other/movements/${UUID.randomUUID()}", mapOf("kind" to "opening", "quantity" to 1, "reason" to "Contagem"))
            assertEquals(2, allocated())
        }
        assertEquals(0, pending())
    }

    /** ADR 0044: a subida do sistema refaz a oferta; duas ao mesmo tempo, já com a mesma pendência em mãos, reservam uma vez só. */
    @Test fun theStartMakesTheOfferThatFailedOnlyOnce() {
        waitingOrder(2)
        entryWhoseOfferFails()
        demand.failing.clear()
        demand.together = CyclicBarrier(2)
        val starts = List(2) { CompletableFuture.runAsync(::start) }
        CompletableFuture.allOf(*starts.toTypedArray()).get(2 * WAIT_SECONDS, TimeUnit.SECONDS)
        assertEquals(2, allocated())
        assertEquals(0, pending())
    }

    /** A OS que perdeu as peças no corte e separou as 2 do estoque, com outra liberada depois, à espera de 2; devolve ela e a separação. */
    private fun separatedWhileAnotherWaits(): Pair<String, String> {
        val first = waitingOrder(2)
        val order = "/api/units/$plant/production-orders/$first"
        val lost = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 0, "lost" to 2, TOOK)
        put("$order/reports/${UUID.randomUUID()}", lost)
        move("opening", 2)
        val separation = "/api/units/$plant/planning/orders/$first/separations/${UUID.randomUUID()}"
        put(separation, mapOf("quantity" to 2))
        waitingOrder(2)
        assertEquals(0, allocated())
        return order to separation
    }

    /** As 2 peças que [free] solta vão para a OS que espera; a oferta que falha fica gravada, e repetir o comando não oferece de novo. */
    private fun offersOnce(free: () -> Unit) {
        demand.failing += part
        repeat(2) {
            free()
            assertEquals(1, pending())
        }
        assertEquals(0, allocated())
        demand.failing.clear()
        start()
        assertEquals(2, allocated())
        assertEquals(0, pending())
        assertEquals(listOf(2L, 2L, 0L), counts(row()))
    }

    @Test fun aCancelledSeparationOffersItsPartsToTheOrdersThatWait() {
        val (_, separation) = separatedWhileAnotherWaits()
        offersOnce { put("$separation/cancellation") }
    }

    /** O encerramento cancela a separação em aberto, e as peças dela vão para a OS que espera, como as do cancelamento. */
    @Test fun aClosedOrderOffersTheSeparatedPartsToTheOrdersThatWait() {
        val (order) = separatedWhileAnotherWaits()
        offersOnce { put("$order/closure", mapOf("reason" to "Lote encerrado")) }
    }

    /** A OS que tem sobra do lote e separação em aberto solta as duas no encerramento com um aviso só, e cada oferta é feita uma vez. */
    @Test fun aClosedOrderWithLeftoversAndASeparationWarnsOnce(events: ApplicationEvents) {
        val first = waitingOrder(2)
        val order = "/api/units/$plant/production-orders/$first"
        for (step in 0..2) {
            put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to 2, TOOK))
        }
        put("/api/units/$plant/planning/orders/$first/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        waitingOrder(2)
        events.clear()
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(1, events.stream(PartsToOffer::class.java).count())
        assertEquals(listOf(part), events.stream(PartMoved::class.java).map { it.partId }.toList())
        assertEquals(2, allocated())
        assertEquals(0, pending())
    }

    /** ADR 0044: a entrada estornada antes da oferta não tem o que reservar, e a pendência sai. */
    @Test fun anEntryReversedBeforeItsOfferLeavesNothingPending() {
        waitingOrder(2)
        val entry = UUID.randomUUID()
        entryWhoseOfferFails(entry)
        move("reversal", 5, "Corte", origin = entry)
        assertEquals(2, pending())
        demand.failing.clear()
        start()
        assertEquals(0, allocated())
        assertEquals(0, pending())
    }
}
