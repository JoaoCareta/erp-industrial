package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Command
import erp.harness.QueryChecks
import erp.harness.QueryLog
import erp.harness.Races
import erp.harness.race
import erp.outsourcing.application.ExternalLotRepository
import erp.outsourcing.application.LotQuery
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.LotState
import erp.production.api.OrderStatus
import erp.production.api.ProductionOrders
import erp.production.application.OrderRepository
import erp.production.application.StageReports
import erp.production.domain.OrderFilter
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.purchasing.application.PurchaseService
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Limits
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StageTarget
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockedParts
import erp.stock.application.InternalLots
import erp.stock.domain.InternalLot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.PreparedStatement
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * As leituras de Terceiros, dos apontamentos por data e da média de compras não crescem com o que já passou, e mostram os mesmos
 * números da conta inteira, refeita aqui sobre todas as linhas.
 */
@SpringBootTest
@AutoConfigureMockMvc
class HistoryReadsTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val purchases: PurchaseService,
    val prices: PurchasePrices,
    val transaction: TransactionTemplate,
    val stageReports: StageReports,
    val externalLots: ExternalLotRepository,
    val partEntries: PartStockEntries,
    val internalLots: InternalLots,
    val orders: OrderRepository,
    val production: ProductionOrders,
) {
    private val account = UUID.randomUUID()
    private val group = GroupId("history-group-$account")
    private val plant = PlantId("history-plant-$account")
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val units = "/api/units/$plant"
    private val lots = "$units/outsourcing"
    private val admin = jwt().jwt { it.subject("$account").issuer(issuer) }
    private val author = Actor(issuer, "$account")
    private val order = UUID.randomUUID()

    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private val family by lazy { item(Kind.CATEGORY, "Madeira") }
    private val board by lazy { item(Kind.MATERIAL, "MDF", family, unit) }
    private val villa by lazy { publish("Vila") }

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID =
        catalog.save(group, kind, ItemInput("${UUID.randomUUID()}", name, "contagem", categoryId = category, unitId = unit), null).id

    /** Uma OS liberada de 100 Vilas, com 4 Chassis cada: a Dobra pode ir a terceiros. */
    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant.value, group.value, plant.value)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,'Direção de teste')",
            account,
            group.value,
            issuer,
            "$account",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, account)
        open(order)
    }

    private fun open(id: UUID) {
        ask(HttpMethod.PUT, "$units/production-orders/$id", mapOf("productId" to villa, "version" to 1, "quantity" to 100))
        ask(HttpMethod.PUT, "$units/production-orders/$id/release")
    }

    private fun publish(name: String, vararg materials: MaterialLine): UUID = item(Kind.PRODUCT, name).also { product ->
        val route = listOf(RouteStep("Dobra"), RouteStep("Montagem"))
        val sheet = Sheet(listOf(PieceLine(item(Kind.PART, "Chassi $name"), 4, route)), materials.toList())
        val draft = sheets.create(group, product, sheet)
        sheets.publishIn(db, plant.value, group, product, draft, draft.revision, Actor("teste", "Direção"))
    }

    private fun ask(method: HttpMethod, path: String, body: Any? = null, status: Int = 200): MvcResult {
        val result = mvc.request(method, path) {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn()
        assertEquals(status, result.response.status, "$path: ${result.response.contentAsString}")
        return result
    }

    private fun get(path: String): JsonNode = json.readTree(ask(HttpMethod.GET, path).response.contentAsString)

    private fun dispatch(quantity: Int, kit: Boolean = false, from: UUID = order): UUID = UUID.randomUUID().also { lot ->
        val service = if (kit) mapOf("contractUnit" to "kit") else mapOf("pieceIndex" to 0, "stepIndex" to 0)
        val sent = mapOf("orderId" to from, "partner" to "Oficina", "date" to SENT, "quantity" to quantity, "unitPrice" to "2.00")
        ask(HttpMethod.PUT, "$lots/$lot", sent + service)
    }

    private fun returned(quantity: Int, lost: Int = 0) = mapOf("date" to BACK, "returned" to quantity, "lost" to lost, "note" to "Volta")

    private fun receive(lot: UUID, quantity: Int, lost: Int = 0, event: UUID = UUID.randomUUID()) {
        ask(HttpMethod.PUT, "$lots/$lot/returns/$event", returned(quantity, lost))
    }

    private val supplement = mapOf("date" to BACK, "quantity" to 2, "note" to "Reposição")

    private fun putting(path: String, body: Any) =
        Command(HttpMethod.PUT, "$lots/$path/${UUID.randomUUID()}", json.writeValueAsString(body))

    /** O lote do contrato antigo, que paga conforme devolve e nunca é liberado. */
    private fun legacy(quantity: Int): UUID = UUID.randomUUID().also { lot ->
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion) values(?,?,?,0,'Oficina',?,?,2,?,?,'piece',false)""",
            plant.value,
            lot,
            order,
            SENT,
            quantity,
            "$account",
            issuer,
        )
    }

    /** A liberação sem o total, como a versão anterior da API a grava: quantos lotes ela alcançou. */
    private fun release(lot: UUID, event: UUID) = db.update(
        "update external_shipment set release_date=?,release_event=? where plant_id=? and id=? and release_event is null",
        BACK,
        event,
        plant.value,
        lot,
    )

    /** Um lote que voltou inteiro e foi liberado sem passar pelo total. */
    private fun releasedOutside(quantity: Int): UUID = dispatch(quantity).also { lot ->
        val event = UUID.randomUUID()
        db.update(
            """insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer)
            values(?,?,?,?,?,0,'Volta',?,?)""",
            plant.value,
            lot,
            event,
            BACK,
            quantity,
            "$account",
            issuer,
        )
        assertEquals(1, release(lot, event))
    }

    /**
     * As linhas que o banco leu durante [read], pelos contadores da sessão. A transação de fora prende a conexão, que é a mesma da
     * rota: o MockMvc a atende nesta thread.
     */
    private fun rowsRead(read: () -> Unit): Long = checkNotNull(
        transaction.execute {
            val start = counters()
            read()
            counters() - start
        },
    )

    private fun counters(): Long = db.query(
        """show session status where variable_name in ('Handler_read_first','Handler_read_key','Handler_read_last','Handler_read_next',
        'Handler_read_prev','Handler_read_rnd','Handler_read_rnd_next','Handler_icp_attempts')""",
    ) { row, _ -> row.getLong(2) }.sum()

    /** Os `select` que [result] mandou ao banco, com os parâmetros deles; com [table], só os que a leem. */
    private fun selects(result: MvcResult, table: String = ""): List<Pair<String, List<Any?>>> =
        QueryLog.of(result.request).filter { "from $table" in it }.distinct().mapNotNull { sql -> QueryLog.selects[sql]?.let { sql to it } }

    /** O plano de [sql], uma linha por tabela, para a mensagem de falha. */
    private fun plan(sql: String, parameters: List<Any?>): List<String> =
        schemaOwner().query("explain $sql", setting(parameters)) { row, _ ->
            listOf("table", "type", "key", "ref", "rows", "Extra").joinToString(" ") { "$it=${row.getString(it)}" }
        }

    /** As linhas que cada `select` de [path] lê sozinho. */
    private fun rowsBySelect(path: String): Map<String, Long> = selects(ask(HttpMethod.GET, path))
        .associate { (sql, parameters) -> sql to rowsRead { db.query(sql, setting(parameters)) { _, _ -> 1 } } }

    /** Os `select` de [path] que leem mais linhas que em [before], com o plano. */
    private fun heavier(path: String, before: Map<String, Long>): List<String> {
        val now = rowsBySelect(path)
        return selects(ask(HttpMethod.GET, path)).filter { (sql, _) -> now.getValue(sql) > (before[sql] ?: 0L) }
            .map { (sql, parameters) -> "$path: ${before[sql]} -> ${now[sql]} $sql\n" + plan(sql, parameters).joinToString("\n") }
    }

    private fun setting(parameters: List<Any?>) = { statement: PreparedStatement ->
        parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
    }

    /** O resumo refeito sobre todos os lotes, pela visão que os soma um a um. */
    private fun everyLot(): List<List<Any>> = db.query(
        """select contract_unit,count(*),sum(quantity),sum(delivered),sum(pending),sum(lost) from external_lot_balance
        where plant_id=? group by contract_unit order by contract_unit""",
        { row, _ -> listOf<Any>(row.getString(1)) + (2..6).map { row.getLong(it) } },
        plant.value,
    )

    private fun summary(): List<List<Any>> = get("$lots/summary").values().map { row ->
        listOf<Any>(row["contractUnit"].stringValue()) +
            listOf("lots", "planned", "delivered", "pending", "lost").map { row[it].longValue() }
    }

    /** Os lotes que o Painel mostra pendentes, com a quantidade. */
    private fun pending(): Map<UUID, Long> = get("$units/dashboard/current/outsourcing")["rows"].values()
        .flatMap { it["lots"].values() }.associate { UUID.fromString(it["shipmentId"].stringValue()) to it["pending"].longValue() }

    private fun everyPending(): Map<UUID, Long> = db.query(
        "select id,pending from external_lot_balance where plant_id=? and pending>0",
        { row, _ -> row.getObject("id", UUID::class.java) to row.getLong("pending") },
        plant.value,
    ).toMap()

    /** A conferência do ADR 0051: o que o total tem a mais ou a menos que os lotes somados, refeitos um a um. */
    private fun apart(): List<Map<String, Any?>> = db.queryForList(
        """select contract_unit,sum(lots) more_lots,sum(planned) more_planned,sum(delivered) more_delivered,sum(lost) more_lost
        from (select plant_id,contract_unit,lots,planned,delivered,lost from external_settled_total
            union all select b.plant_id,b.contract_unit,-1,-b.quantity,-b.delivered,-b.lost
            from external_lot_balance b join external_shipment s on s.plant_id=b.plant_id and s.id=b.id
            where s.settled_at is not null) d
        where plant_id=? group by contract_unit
        having more_lots<>0 or more_planned<>0 or more_delivered<>0 or more_lost<>0""",
        plant.value,
    )

    private fun assertEveryLotCounts() {
        assertEquals(everyLot(), summary())
        assertEquals(everyPending(), pending())
        assertEquals(emptyList<Any>(), apart(), "Total diferente dos lotes somados")
    }

    private fun settled(): Set<UUID> =
        db.queryForList("select id from external_shipment where plant_id=? and settled_at is not null", UUID::class.java, plant.value)
            .filterNotNull().toSet()

    @Test fun settledLotsNeverMakeTheReadsOfPartnersHeavier() {
        dispatch(3)
        val statements = listOf("release", "dispatch").map { "$lots/statement?by=$it&from=$AFTER" }
        val paths = listOf("$lots/summary", "$units/dashboard/current/outsourcing") + statements
        fun settle(times: Int) = repeat(times) { receive(dispatch(1), 1) }
        fun measured(): List<Long> {
            schemaOwner().execute("analyze table external_shipment,external_return,external_supplement")
            return paths.map { path -> rowsRead { get(path) } }
        }
        settle(FEW)
        val few = measured()
        val before = paths.associateWith(::rowsBySelect)
        settle(MANY - FEW)
        val many = measured()
        val flat = few.zip(many).all { (before, after) -> after - before < (MANY - FEW) / 2 }
        val rows = "Linhas lidas: $few com $FEW, $many com $MANY\n"
        assertTrue(flat) { rows + paths.flatMap { heavier(it, before.getValue(it)) }.joinToString("\n") }
        assertEveryLotCounts()
    }

    /** Cada caminho que zera o pendente, a repetição dele e os lotes que seguem em aberto. */
    @Test fun aLotIsSettledOnceByEveryPathThatClosesIt() {
        val event = UUID.randomUUID()
        val whole = dispatch(10).also { lot -> repeat(2) { receive(lot, 10, event = event) } }
        val replaced = dispatch(10).also { lot ->
            receive(lot, 8, lost = 2)
            assertEveryLotCounts()
            ask(HttpMethod.PUT, "$lots/$lot/supplements/${UUID.randomUUID()}", supplement)
            assertEveryLotCounts()
            receive(lot, 2)
        }
        val closed = dispatch(5, kit = true).also { lot ->
            receive(lot, 4, lost = 1)
            val closure = UUID.randomUUID()
            repeat(2) { ask(HttpMethod.PUT, "$lots/$lot/closure/$closure") }
        }
        dispatch(7)
        receive(dispatch(6), 2, lost = 1)
        receive(legacy(10), 8, lost = 2)
        receive(legacy(10), 3)
        assertEveryLotCounts()
        assertEquals(setOf(whole, replaced, closed), settled())
    }

    /**
     * O lote liberado sem passar pelo total, como os de antes da V9 e os que a versão anterior da API libera: fica fora dele e
     * continua contado. A liberação dela não alcança o lote já somado.
     */
    @Test fun aLotReleasedOutsideTheTotalIsStillCounted() {
        val known = listOf(4, 5).map { quantity -> dispatch(quantity).also { receive(it, quantity) } }
        val lot = releasedOutside(6)
        assertEquals(known.toSet(), settled())
        assertEveryLotCounts()
        ask(HttpMethod.PUT, "$lots/$lot/returns/${UUID.randomUUID()}", returned(1), status = 409)
        ask(HttpMethod.PUT, "$lots/$lot/supplements/${UUID.randomUUID()}", supplement, status = 409)
        assertEquals(0, release(known.first(), UUID.randomUUID()))
        assertEquals(known.toSet(), settled())
        assertEveryLotCounts()
    }

    /** O lote somado não muda mais: o banco recusa o lançamento nele e a volta a em aberto, e não soma o que não foi liberado. */
    @Test fun nothingReopensASettledLot() {
        val lot = dispatch(4).also { receive(it, 4) }
        val columns = "plant_id,shipment_id,id,note,actor_subject,actor_issuer"
        for (late in listOf(
            "insert into external_return($columns,received,returned,lost) values(?,?,?,'Tarde','a','b','$BACK',1,0)",
            "insert into external_supplement($columns,supplied,quantity) values(?,?,?,'Tarde','a','b','$BACK',1)",
        )) {
            assertThrows<DataAccessException> { db.update(late, plant.value, lot, UUID.randomUUID()) }
        }
        val unreleased = "ck_external_shipment_settled_released"
        for ((id, change, refusal) in listOf(
            Triple(lot, "settled_at=null", "volta a em aberto"),
            Triple(lot, "release_date=null", unreleased),
            Triple(lot, "release_event=null", unreleased),
            Triple(dispatch(2), "settled_at=utc_timestamp(6)", unreleased),
        )) {
            val refused = assertThrows<DataAccessException>(change) {
                db.update("update external_shipment set $change where plant_id=? and id=?", plant.value, id)
            }
            assertTrue(refusal in refused.message.orEmpty(), "$change: ${refused.message}")
        }
        assertEquals(setOf(lot), settled())
        assertEveryLotCounts()
    }

    /** A devolução e o complemento juntos: em qualquer ordem o lote segue em aberto com o que falta, e a última volta o soma uma vez. */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/outsourcing/{key}/returns/{event}",
        "PUT /api/units/{plant}/outsourcing/{key}/supplements/{event}",
    )
    fun aReturnAndASupplementTogetherNeverLoseAnOpenLot() {
        val lot = dispatch(10).also { receive(it, 5, lost = 2) }
        val other = dispatch(3)
        val together = arrayOf(putting("$lot/returns", returned(3)), putting("$lot/supplements", supplement))
        assertEquals(listOf(200, 200), mvc.race(admin, *together))
        assertEquals(mapOf(lot to 2L, other to 3L), pending())
        assertEveryLotCounts()
        // A OS enfileira os três: os dois lotes dela terminam, e a segunda última volta do mesmo lote é recusada.
        val last = listOf(lot to 2, lot to 2, other to 3).map { (key, quantity) -> putting("$key/returns", returned(quantity)) }
        assertEquals(listOf(200, 200, 409), mvc.race(admin, *last.toTypedArray()))
        assertEquals(setOf(lot, other), settled())
        assertEveryLotCounts()
    }

    /** O lote já liberado não entra outra vez no total, mesmo que a liberação chegue de novo com outro evento. */
    @Test fun aLotReleasedTwiceEntersTheTotalOnce() {
        val lot = dispatch(3)
        receive(lot, 3)
        assertEveryLotCounts()
        transaction.executeWithoutResult { externalLots.release(plant, lot, LocalDate.parse(BACK), UUID.randomUUID()) }
        assertEquals(setOf(lot), settled())
        assertEveryLotCounts()
    }

    /**
     * Lotes de OS diferentes não esperam um pelo outro até a linha do total. Terminam juntos e entram os dois: na primeira volta a
     * linha ainda não existe, na segunda, sim.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/outsourcing/{key}/returns/{event}")
    fun lotsOfTwoOrdersThatEndTogetherAreBothInTheTotal() {
        val orders = listOf(order, UUID.randomUUID().also { open(it) })
        val ended = mutableSetOf<UUID>()
        repeat(2) { round ->
            val total = "select count(*) from external_settled_total where plant_id=?"
            assertEquals(round, db.queryForObject(total, Int::class.java, plant.value))
            val ending = orders.map { dispatch(3, from = it) }
            assertEquals(listOf(200, 200), mvc.race(admin, *ending.map { putting("$it/returns", returned(3)) }.toTypedArray()))
            ended += ending
            assertEquals(ended, settled())
            assertEveryLotCounts()
        }
    }

    /** A situação e o pendente do lote são contados no domínio e no SQL: as duas contas dão o mesmo em todo caminho do lote. */
    @Test fun theDatabaseGivesEachLotTheStateOfTheDomain() {
        dispatch(7)
        receive(dispatch(6), 2, lost = 1)
        receive(dispatch(6), 0, lost = 6)
        receive(dispatch(10), 10)
        dispatch(10).also { lot ->
            receive(lot, 8, lost = 2)
            ask(HttpMethod.PUT, "$lots/$lot/supplements/${UUID.randomUUID()}", supplement)
        }
        dispatch(5, kit = true).also { lot ->
            receive(lot, 4, lost = 1)
            ask(HttpMethod.PUT, "$lots/$lot/closure/${UUID.randomUUID()}")
        }
        legacy(10)
        receive(legacy(10), 3)
        receive(legacy(10), 0, lost = 4)
        receive(legacy(10), 8, lost = 2)
        val outside = releasedOutside(6)
        val every = externalLots.lots(plant)
        assertEquals(LotState.CLOSED, every.single { it.id == outside }.state)
        val ever = LotPeriod.of("dispatch", null, null)
        fun listed(vararg states: LotState) =
            externalLots.page(plant, LotQuery(null, null, ever, states.toList()), null, null).items.map { it.id }
        for (state in LotState.entries) {
            val expected = every.filter { it.state == state }.map { it.id }
            assertTrue(expected.isNotEmpty(), "Nenhum lote em $state")
            assertEquals(expected, listed(state), "$state")
        }
        assertEquals(every.filter { it.state != LotState.CLOSED }.map { it.id }, listed(LotState.OPEN, LotState.PARTIAL))
        val pending = every.filter { it.pending > 0 }.associate { it.id to it.pending }
        assertEquals(pending, externalLots.pending(plant).associate { it.shipmentId to it.pending.toLong() })
    }

    /** A situação da OS também: a lista filtrada traz as que o domínio diz estarem nela, e só elas. */
    @Test fun theDatabaseGivesEachOrderTheStatusOfTheDomain() {
        ask(HttpMethod.PUT, "$units/production-orders/${UUID.randomUUID()}", mapOf("productId" to villa, "version" to 1, "quantity" to 1))
        val closed = UUID.randomUUID().also { open(it) }
        ask(HttpMethod.PUT, "$units/production-orders/$closed/closure", mapOf("reason" to "Lote encerrado"))
        fun listed(status: OrderStatus?) = orders.page(plant, OrderFilter(status, null), null, MANY)
        val every = listed(null)
        assertEquals(OrderStatus.entries.toSet(), every.map { it.status }.toSet())
        for (status in OrderStatus.entries) {
            assertEquals(every.filter { it.status == status }.map { it.id }, listed(status).map { it.id }, "$status")
        }
        assertEquals(listOf(order), orders.released(plant).map { it.id })
        assertEquals(every.filter { it.status != OrderStatus.CLOSED }.map { it.id }, orders.open(plant, villa).map { it.id })
    }

    /** A próxima data da preventiva olha só a última manutenção dela, e não todas as já feitas. */
    @Test fun theNextPreventiveReadsOnlyItsLastMaintenance() {
        val (machine, preventive) = UUID.randomUUID() to UUID.randomUUID()
        val machines = "$units/productivity/machines"
        db.update("insert into sector(plant_id,id,name) values(?,'corte','Corte')", plant.value)
        ask(HttpMethod.PUT, "$machines/$machine", mapOf("name" to "Laser", "sectorId" to "corte"), status = 204)
        val plan = mapOf("service" to "Limpeza", "everyDays" to 7, "lastDone" to "2020-01-01")
        ask(HttpMethod.PUT, "$machines/$machine/preventives/$preventive", plan, status = 204)
        fun done(times: Int) = schemaOwner().update(
            """insert into machine_maintenance(plant_id,id,machine_id,plan_id,sector_id,event_date,stopped_minutes,note,actor_subject,
            actor_issuer) select ?,uuid(),?,?,'corte',date_sub(?,interval seq-1 day),1,'Feito',?,? from seq_1_to_$times""",
            plant.value,
            machine,
            preventive,
            SENT,
            "$account",
            issuer,
        )
        fun measured(): Long {
            schemaOwner().execute("analyze table machine_maintenance,machine_maintenance_reversal,machine_plan")
            return rowsRead { get(machines) }
        }
        done(FEW)
        val few = measured()
        done(REPORTS)
        val many = measured()
        val shown = get(machines)["machines"].values().single()["preventives"].values().single()
        assertEquals(SENT, shown["lastDone"].stringValue())
        assertTrue(many - few < REPORTS / 2, "Linhas lidas: $few e, com mais $REPORTS manutenções, $many")
    }

    private fun buy(material: UUID, date: String, quantity: String, amount: String): UUID {
        val (id, day) = UUID.randomUUID() to LocalDate.parse(date)
        val bought = PurchaseOrder.of(id, material, unit, quantity.toBigDecimal(), amount, day, "Madeireira")
        return purchases.record(group, plant, bought, author).id
    }

    /** O preço médio e o da última compra pela conta feita em memória sobre todas as compras não estornadas. */
    private fun fromEveryPurchase(material: UUID, method: PriceMethod): BigDecimal {
        val rows = db.query(
            """select quantity,amount from material_purchase p where plant_id=? and material_id=?
            and not exists(select 1 from stock_reversal r where r.plant_id=p.plant_id and r.source_id=p.movement_id)
            order by purchase_date desc,created_at desc,id desc""",
            { row, _ -> row.getBigDecimal("quantity") to row.getBigDecimal("amount") },
            plant.value,
            material,
        ).let { if (method == PriceMethod.LAST) it.take(1) else it }
        val (quantity, amount) = rows.reduce { sum, row -> sum.first + row.first to sum.second + row.second }
        return amount.divide(quantity, Limits.UNIT_COST_SCALE, RoundingMode.HALF_UP)
    }

    @Test fun theAverageReadsNoPurchaseRow() {
        val glue = item(Kind.MATERIAL, "Cola", family, unit)
        buy(board, "2026-11-20", "3.333333", "10.01")
        buy(board, "2026-11-22", "7.1", "33.37")
        buy(board, "2026-11-22", "0.000007", "0.01")
        buy(glue, "2026-11-21", "3", "10.00")
        for (material in listOf(board, glue)) purchases.reverse(group, plant, buy(material, "2026-11-25", "9", "900.00"), author)
        for (method in PriceMethod.entries) {
            val expected = listOf(board, glue).associateWith { fromEveryPurchase(it, method) }
            val costs = prices.unitCosts(group, plant, method, setOf(board, glue, item(Kind.MATERIAL, "Sem compra", family, unit)))
            assertEquals(expected.mapValues { it.value.toPlainString() }, costs.mapValues { it.value.cost.amount.toPlainString() })
            assertEquals(setOf(unit), costs.values.map { it.unitId }.toSet())
        }
        val product = publish("Casa", MaterialLine(board, unit, BigDecimal.ONE))
        val stages = listOf("Dobra", "Montagem").map { mapOf("name" to it, "rate" to "0") }
        val estimate = mapOf("method" to "average", "stages" to stages, "external" to "0")
        val simulated = ask(HttpMethod.POST, "$units/costs/products/$product/versions/1/simulation", estimate)
        val loaded = selects(simulated, "material_purchase")
            .flatMap { (sql, parameters) -> db.query(sql, setting(parameters)) { _, _ -> 1 } }
        assertEquals(1, loaded.size, "Compras do MDF trazidas para a memória")
    }

    @Test fun aDayOfProductivityReadsOnlyItsReports() {
        val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
        val path = "$units/productivity?from=$today&until=$today"
        fun old(times: Int) = schemaOwner().update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,
            actor_subject,occurred_at) select ?,?,uuid(),0,0,1,'Direção',?,?,utc_timestamp(6)-interval 60 day from seq_1_to_$times""",
            plant.value,
            order,
            issuer,
            "$account",
        )
        fun measured(): Long {
            schemaOwner().execute("analyze table production_stage_report")
            return rowsRead { get(path) }
        }
        old(FEW)
        val few = measured()
        old(REPORTS)
        val many = measured()
        val plans = selects(ask(HttpMethod.GET, path), "production_stage_report").flatMap { (sql, parameters) -> plan(sql, parameters) }
        val rows = "Linhas lidas: $few e, com mais $REPORTS apontamentos antigos, $many\n"
        assertTrue(many - few < REPORTS / 2, rows + plans.joinToString("\n"))
    }

    /** Outras [times] OS da fábrica, com um apontamento cada: a média por OS fica baixa, e a deste teste tem muitos. */
    private fun shortOrders(times: Int) {
        schemaOwner().update(
            """insert into production_order(plant_id,id,product_id,version,quantity,product_code,product_name,materials,pieces,
            created_by,created_issuer,plant_number,group_id) select plant_id,uuid(),product_id,version,quantity,product_code,
            product_name,materials,pieces,created_by,created_issuer,plant_number+seq,group_id
            from production_order join seq_1_to_$times where plant_id=? and id=?""",
            plant.value,
            order,
        )
        schemaOwner().update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,
            actor_subject) select plant_id,id,uuid(),0,0,1,'Direção',?,? from production_order where plant_id=? and id<>?""",
            issuer,
            "$account",
            plant.value,
            order,
        )
    }

    /** Quem separa uma OS lê só ela, também com muitas outras liberadas. */
    @Test fun separatingAnOrderReadsNoOtherOrder() {
        fun measured(): Long {
            schemaOwner().execute("analyze table production_stage_report,production_order,external_shipment")
            return rowsRead { assertEquals(setOf(order), production.separable(group, plant, listOf(order)).keys) }
        }
        val report = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 4, TOOK)
        ask(HttpMethod.PUT, "$units/production-orders/$order/reports/${UUID.randomUUID()}", report)
        val alone = measured()
        shortOrders(MANY_ORDERS)
        db.update(
            """update production_order set released_at=utc_timestamp(6),released_by=created_by,released_issuer=created_issuer
                where plant_id=? and released_at is null""",
            plant.value,
        )
        assertEquals(MANY_ORDERS + 1, orders.released(plant).size)
        val among = measured()
        assertTrue(among - alone < MANY_ORDERS / 2, "Linhas lidas: $alone sozinha e, com outras $MANY_ORDERS liberadas, $among")
    }

    /** O nome da etapa de um lote cheio de apontamentos lê os pedidos, e não os antigos da mesma OS nem os estornos dela. */
    @Test fun aFullChunkOfStageNamesReadsOnlyItsReports() {
        fun report(times: Int) = schemaOwner().update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,
            actor_subject) select ?,?,uuid(),0,0,1,'Direção',?,? from seq_1_to_$times""",
            plant.value,
            order,
            issuer,
            "$account",
        )
        shortOrders(MANY_ORDERS)
        report(IN_CHUNK)
        val wanted = db.query(
            "select request_id from production_stage_report where plant_id=? and order_id=?",
            { row, _ -> order to row.getObject("request_id", UUID::class.java) },
            plant.value,
            order,
        )
        assertEquals(IN_CHUNK, wanted.size)
        fun measured(): Long {
            schemaOwner().execute("analyze table production_stage_report,production_report_reversal,production_order")
            return rowsRead { assertEquals(IN_CHUNK, stageReports.stageNames(plant, wanted).size) }
        }
        val few = measured()
        report(OLD_REPORTS)
        schemaOwner().update(
            """insert into production_report_reversal(plant_id,order_id,request_id,report_id,actor_name,actor_issuer,actor_subject,
            occurred_at) select plant_id,order_id,uuid(),request_id,actor_name,actor_issuer,actor_subject,occurred_at
            from production_stage_report where plant_id=? and order_id=?""",
            plant.value,
            order,
        )
        val many = measured()
        assertTrue(many - few < OLD_REPORTS / 2, "Linhas lidas: $few e, com mais $OLD_REPORTS apontamentos, $many")
    }

    /** Outros [times] cadastros do tipo de [item], iguais a ele: a média de linhas por peça ou material fica baixa. */
    private fun others(item: UUID, times: Int) = schemaOwner().update(
        """insert into item(id,group_id,kind,code,name,dimension,active,category_id,unit_id)
        select uuid(),group_id,kind,concat('O',seq),concat('Outro ',seq),dimension,active,category_id,unit_id
        from item join seq_1_to_$times where id=?""",
        item,
    )

    /** Põe [times] movimentos em cada peça do grupo entre as [parts]. */
    private fun moves(times: Int, parts: String, vararg arguments: Any) {
        val chosen = "select id from item where group_id=? and kind='part' and $parts"
        val account = "insert ignore into piece_account(plant_id,part_id) select ?,id from ($chosen) i"
        schemaOwner().update(account, plant.value, group.value, *arguments)
        schemaOwner().update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,actor_subject,
            actor_issuer) select ?,id,uuid(),'gain',1,1,0,'Achada','a','b' from ($chosen) i join seq_1_to_$times""",
            plant.value,
            group.value,
            *arguments,
        )
    }

    /** O lançamento manual, a devolução do encerramento e a reserva automática leem as somas da peça, e não a história dela. */
    @Test fun aPartEntryReadsOnlyWhatItsRulesUse() {
        val part = item(Kind.PART, "Roda")
        val path = "$units/stock/parts/$part"
        val need = StockNeed(UUID.randomUUID(), 0, part, 1, listOf(StageTarget(null, 0)))
        fun back() = StockedParts(UUID.randomUUID(), order, part, null, 1, null)
        val entries = mapOf<String, () -> Unit>(
            "Lançamento" to {
                ask(HttpMethod.PUT, "$path/movements/${UUID.randomUUID()}", mapOf("kind" to "loss", "quantity" to 1, "reason" to "Quebra"))
            },
            "Ajuste" to {
                val physical = json.readTree(ask(HttpMethod.GET, path).response.contentAsString)["physical"].intValue()
                val body = mapOf("current" to physical, "target" to physical + 1)
                ask(HttpMethod.PUT, "$path/adjustments/${UUID.randomUUID()}", body, 204)
            },
            "Devolução" to { partEntries.giveBack(group, plant, order, List(2) { back() }, emptyList(), author) },
            "Reserva automática" to { assertEquals(1, partEntries.offer(group, plant, listOf(need), author).size) },
        )
        fun measured(): Map<String, Long> {
            schemaOwner().execute("analyze table piece_movement,piece_movement_total,piece_account")
            return entries.mapValues { (_, entry) -> rowsRead(entry) }
        }
        others(part, MANY_ORDERS)
        moves(1, "id<>?", part)
        // Mais que uma página do histórico, que o lançamento devolve.
        moves(2 * Page.SIZE, "id=?", part)
        val few = measured()
        moves(OLD_REPORTS, "id=?", part)
        val many = measured()
        val grown = many.filter { (entry, rows) -> rows - few.getValue(entry) > Page.SIZE }.keys
        assertEquals(emptySet<String>(), grown, "Linhas lidas: $few e, com mais $OLD_REPORTS movimentos, $many")
    }

    /** [times] entradas do intermediário, de uma unidade cada, em cada material do grupo entre os [materials]; uma baixa usou todas. */
    private fun spentLots(times: Int, materials: String, vararg arguments: Any) {
        val chosen = "select id from item where group_id=? and kind='material' and $materials"
        val received = "from stock_movement m where m.plant_id=? and m.kind='internal' and not exists(select 1 from"
        for (sql in listOf(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,actor_issuer,actor_subject)
            select '$plant',id,uuid(),'internal',1,'a','b' from ($chosen) i join seq_1_to_$times""",
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,order_id,report_id,actor_issuer,actor_subject)
            select '$plant',id,uuid(),'consumption',-$times,'$order',uuid(),'a','b' from ($chosen) i""",
        )) {
            schemaOwner().update(sql, group.value, *arguments)
        }
        schemaOwner().update(
            """insert into internal_receipt(plant_id,order_id,request_id,material_id,unit_id,accepted,lost,movement_id,actor_name,
            actor_subject,actor_issuer,received_at) select m.plant_id,?,uuid(),m.material_id,?,1,0,m.request_id,'a','a','b',m.occurred_at
            $received internal_receipt r where r.plant_id=m.plant_id and r.movement_id=m.request_id)""",
            order,
            unit,
            plant.value,
        )
        schemaOwner().update(
            """insert into internal_consumption(plant_id,receipt_movement,consumption_movement,quantity)
            select m.plant_id,m.request_id,(select max(u.request_id) from stock_movement u where u.plant_id=m.plant_id
                and u.material_id=m.material_id and u.kind='consumption'),1
            $received internal_consumption c where c.plant_id=m.plant_id and c.receipt_movement=m.request_id)""",
            plant.value,
        )
    }

    /** A baixa do intermediário lê as entradas que ainda têm sobra; as já usadas só voltam quando a baixa delas é desfeita. */
    @Test fun spentLotsNeverMakeTheConsumptionHeavier() {
        db.update(
            """insert into internal_order_cost(plant_id,order_id,estimated_unit_cost,estimate_source,estimated_by,estimated_issuer)
            values(?,?,1,'Ensaio','a','b')""",
            plant.value,
            order,
        )
        others(board, MANY_ORDERS)
        schemaOwner().update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            select ?,id,code,name,unit_id,'PL' from item where group_id=? and kind='material'""",
            plant.value,
            group.value,
        )
        spentLots(1, "id<>?", board)
        spentLots(FEW, "id=?", board)
        fun measured(): Long {
            schemaOwner().execute("analyze table internal_receipt,internal_consumption,stock_movement")
            return rowsRead { assertEquals(emptyList<InternalLot>(), internalLots.remaining(plant, board)) }
        }
        val few = measured()
        spentLots(REPORTS, "id=?", board)
        val many = measured()
        assertTrue(many - few < REPORTS / 2, "Linhas lidas: $few e, com mais $REPORTS entradas já usadas, $many")
        val (first, quantity) = db.query(
            """select request_id,-quantity from stock_movement where plant_id=? and material_id=? and kind='consumption'
            order by sequence_id limit 1""",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getBigDecimal(2) },
            plant.value,
            board,
        ).single()
        db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,actor_issuer,
            actor_subject) values(?,?,?,'return',?,?,?,?,'a','b')""",
            plant.value,
            board,
            UUID.randomUUID(),
            quantity,
            first,
            order,
            UUID.randomUUID(),
        )
        val reopened = db.queryForList(
            "select receipt_movement from internal_consumption where plant_id=? and consumption_movement=?",
            UUID::class.java,
            plant.value,
            first,
        ).toSet()
        val back = internalLots.remaining(plant, board)
        assertEquals(reopened, back.map { it.movement }.toSet())
        assertEquals(List(reopened.size) { "1" }, back.map { it.remainder.toString() })
    }

    /** A regra das leituras (`QueryChecks`) no caso que a fez mudar: a quinzena sem o índice da data lê a fábrica inteira. */
    @Test fun theFortnightWithoutItsIndexIsCaught() {
        val read = selects(ask(HttpMethod.GET, "$units/dashboard/current/fortnight"), "finished_kit_receipt")
        val (sql, parameters) = read.single { (sql, _) -> "received_at>?" in sql }
        val bare = sql.replace(" where", " ignore index (ix_finished_kit_receipt_received_at) where")
        assertEquals(emptyList<String>(), QueryChecks.scans(sql, parameters))
        assertEquals(listOf("finished_kit_receipt"), QueryChecks.scans(bare, parameters).map { it.substringBefore(':') })
    }

    private companion object {
        const val SENT = "2026-12-01"
        const val BACK = "2026-12-03"

        /** Um período depois de todos os lotes deste teste. */
        const val AFTER = "2026-12-10"
        const val FEW = 5
        const val MANY = 35
        const val REPORTS = 500
        const val OLD_REPORTS = 10 * IN_CHUNK
        const val MANY_ORDERS = 2000
    }
}
