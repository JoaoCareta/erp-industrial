package erp

import erp.access.api.PlantAccess
import erp.costs.application.InternalCostEstimated
import erp.engineering.api.ProductionCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.harness.Races
import erp.outsourcing.application.LotClosed
import erp.outsourcing.application.LotDispatched
import erp.outsourcing.application.LotReturned
import erp.outsourcing.application.LotSupplemented
import erp.planning.application.KitsSeparated
import erp.planning.application.SeparationCancelled
import erp.production.application.KitsReceived
import erp.production.application.OrderClosed
import erp.production.application.OrderCreated
import erp.production.application.OrderReleased
import erp.production.application.ReceiptRecounted
import erp.production.application.RecountResolved
import erp.production.application.StageReportReversed
import erp.production.application.StageReported
import erp.production.application.StageReports
import erp.production.application.StageStartCancelled
import erp.production.application.StageStarted
import erp.production.application.StageStarts
import erp.production.application.StageWorkedCorrected
import erp.production.application.WorkedFixes
import erp.purchasing.application.PurchaseRecorded
import erp.purchasing.application.PurchaseReversed
import erp.sales.application.SaleAdjusted
import erp.sales.application.SaleCancelled
import erp.sales.application.SaleConfirmed
import erp.sales.application.SaleDispatched
import erp.sales.application.SaleInspectionReversed
import erp.sales.application.SaleReturned
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.RouteStep
import erp.stock.api.FinishedStock
import erp.stock.api.NegativeStock
import erp.stock.application.PartMoved
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Um ano em volta de hoje: o maior período que a API aceita (P5.2). */
private val ANY_YEAR = java.time.LocalDate.now(java.time.ZoneOffset.UTC).let { "from=${it.minusMonths(6)}&until=${it.plusMonths(6)}" }

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(SettableClockConfig::class)
class ProductionOrderTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val production: ProductionCatalog,
    val finished: FinishedStock,
    val transactions: TransactionTemplate,
    val negative: NegativeStock,
    val stageReports: StageReports,
    val fixes: WorkedFixes,
    val stageStarts: StageStarts,
    val clock: SettableClock,
) {
    private val account = UUID.randomUUID()
    private val group = "os-group-$account"
    private val plant = "os-plant-$account"
    private val base = "/api/units/$plant/production-orders"
    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(System.getenv("OIDC_ISSUER")) }
    private val admin = user(account)

    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            System.getenv("OIDC_ISSUER"),
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    @AfterEach fun systemClock() = clock.at(null)
    private fun item(kind: Kind, name: String, categoryId: UUID? = null, unitId: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = categoryId, unitId = unitId),
        null,
    ).id
    private val product by lazy { item(Kind.PRODUCT, "Carrinho de madeira") }
    private val wheel by lazy { item(Kind.PART, "Roda") }
    private val category by lazy { item(Kind.CATEGORY, "Madeira") }
    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private fun plate() = item(Kind.MATERIAL, "Placa de MDF", category, unit)
    private fun publish(vararg lines: Pair<UUID, String>, times: Map<String, java.math.BigDecimal> = emptyMap()): Int {
        val sheet = Sheet(
            listOf(PieceLine(wheel, 4, listOf(RouteStep("Corte"), RouteStep("Montagem")), stageMinutes = times)),
            lines.map { (id, perKit) -> MaterialLine(id, unit, perKit.toBigDecimal()) },
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        return sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
    }
    private fun stock(material: UUID) = "/api/units/$plant/stock/materials/$material"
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

    /** A leitura sem o nome de quem registrou: a resposta da gravação não o traz (achado 18 do manual). */
    private fun JsonNode.unsigned(): JsonNode = (deepCopy() as ObjectNode).putNull("actorName")

    private fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun open(material: UUID, quantity: String = "100") =
        put("${stock(material)}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to quantity))
    private fun parts(part: UUID) = "/api/units/$plant/stock/parts/$part"

    /** As etapas de uma peça da OS em [order] ("$base/{id}"), como o Kanban as lê. */
    private fun stepsOf(order: String, piece: Int = 0) = get("$order/execution")["pieces"][piece]["steps"]

    /** Disponível, concluído, perdido e com terceiros de uma etapa (R1-07). */
    private fun JsonNode.counts() = listOf("available", "completed", "lost", "withPartner").map { this[it].stringValue() }

    /** Lançamento manual de peça no Estoque, como administrador. */
    private fun movePart(part: UUID, kind: String, quantity: Any, reason: String = "Inventário", status: Int = 200) =
        put("${parts(part)}/movements/${UUID.randomUUID()}", mapOf("kind" to kind, "quantity" to quantity, "reason" to reason), status)
    private fun command(kits: Int = 100, version: Int = 1) = mapOf("productId" to product, "version" to version, "quantity" to kits)

    /** Toda venda sai de um canal cadastrado e habilitado (C8); aqui, o WhatsApp da fábrica de teste. */
    private val channel by lazy {
        mvc.patch("/api/units/$plant/costs/channels/whatsapp") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"active":true}"""
        }.andExpect { status { isOk() } }
        "whatsapp"
    }
    private fun saleOf(vararg fields: Pair<String, Any>) = mapOf(*fields, "channelId" to channel)

    @Test fun dashboardAggregatesOnlyTheStagesVisibleInBothModules() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command())
        put("$base/$order/release")
        val worker = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            worker,
            group,
            System.getenv("OIDC_ISSUER"),
            worker.toString(),
            "Operadora de corte",
        )
        db.update("insert into sector(plant_id,id,name) values(?,'corte','Corte'),(?,'montagem','Montagem')", plant, plant)
        db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,false)", plant, worker)
        for (key in listOf("dashboard.open", "board.open", "board.report")) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,'corte','allow')",
                plant,
                worker,
                key,
            )
        }
        val report = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1, TOOK)
        put("$base/$order/reports/${UUID.randomUUID()}", report, actor = user(worker))
        put("$base/$order/reports/${UUID.randomUUID()}", report + ("stepIndex" to 1))
        val dashboard = "/api/units/$plant/dashboard"
        val movements = get("$dashboard?$ANY_YEAR", actor = user(worker))
        assertEquals(1, movements.size())
        assertTrue(movements.single()["label"].asString().endsWith("Corte"))
        assertEquals(
            listOf("Corte"),
            get("$dashboard/current/stages", actor = user(worker))["rows"].values().map {
                it["stage"].asString()
            },
        )
        get("$dashboard/management/sales?$ANY_YEAR", 403, user(worker))

        fun assertOnlyCut() {
            val events = get("$dashboard?$ANY_YEAR", actor = user(worker))
            assertEquals(listOf("Corte"), events.values().map { it["label"].asString().substringAfterLast(" · ") })
            val stages = get("$dashboard/current/stages", actor = user(worker))["rows"]
            assertEquals(listOf("Corte"), stages.values().map { it["stage"].asString() })
        }
        // A unit-wide source still respects the partial dashboard, including stages without a matching sector.
        db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,'board.open','allow')", plant, worker)
        assertOnlyCut()
        db.update("delete from sector where plant_id=? and id='montagem'", plant)
        assertOnlyCut()
        // Conversely a unit-wide dashboard cannot broaden a partial source.
        db.update(
            "update person_rule set permission_key='dashboard.open' where plant_id=? and account_id=? and sector_id is null",
            plant,
            worker,
        )
        assertOnlyCut()
        // Eventos que não são de etapa não dependem do setor: a OS aparece ao lado do único apontamento visível.
        db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,'orders.open','allow')", plant, worker)
        val kinds = get("$dashboard?$ANY_YEAR", actor = user(worker)).values().map { it["kind"].asString() }
        assertEquals(1, kinds.count { it == "stage" })
        assertTrue("order" in kinds)
    }

    @Test fun managedUnitDashboardAndPublishedAuthorRespondToChangesInTheSameSession() {
        val issuer = System.getenv("OIDC_ISSUER")
        val worker = UUID.randomUUID()
        val actor = user(worker)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            worker,
            group,
            issuer,
            worker.toString(),
            "Leitora",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, worker)
        fun grant(vararg keys: String) {
            for (key in keys) {
                db.update(
                    """insert into person_rule(plant_id,account_id,permission_key,decision)
                values(?,?,?,'allow')""",
                    plant,
                    worker,
                    key,
                )
            }
        }
        val dashboard = "/api/units/$plant/dashboard"
        val period = "?$ANY_YEAR"
        grant("dashboard.open")
        assertTrue(get(dashboard + period, actor = actor).isEmpty)
        grant("orders.open", "dashboard.data.management", "sales.open", "purchases.open", "outsourcing.open")
        for (metric in listOf("sales", "outsourcing")) get("$dashboard/management/$metric$period", 403, actor)
        grant("dashboard.data.prices", "dashboard.data.costs", "board.open")
        for (metric in listOf("sales", "outsourcing")) {
            assertEquals("0.00", get("$dashboard/management/$metric$period", actor = actor)["total"].asString())
        }
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor(issuer, account.toString()), "Direção de teste")
        val order = UUID.randomUUID()
        put("$base/$order", command())
        assertTrue(get(dashboard + period, actor = actor).values().any { it["kind"].asString() == "order" })
        get("$dashboard/current/stages", actor = actor)

        val version = "/api/units/$plant/products/$product/versions/1"
        get(version, 403, actor)
        grant("engineering.open")
        assertFalse(get(version, actor = actor).has("actor"))
        grant("engineering.data.people")
        assertEquals("Direção de teste", get(version, actor = actor)["actor"].asString())
        db.update("update account set removed_at=utc_timestamp(6),active=false where id=?", account)
        assertEquals("Direção de teste (Removido)", get(version, actor = actor)["actor"].asString())
        db.update("delete from person_rule where account_id=? and permission_key='engineering.data.people'", worker)
        assertFalse(get(version, actor = actor).has("actor"))
    }

    @Test fun removingAnAuthorMarksOnlyTheirOwnHistoricalReports() {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        val other = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            other,
            group,
            issuer,
            other.toString(),
            "Direção de teste",
        )
        val logins = listOf(account, other)
        for (actor in logins) {
            db.update(
                """insert into production_stage_report
            (plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,actor_subject)
            values(?,?,?,0,0,1,'Direção de teste',?,?)""",
                plant,
                id,
                UUID.randomUUID(),
                issuer,
                actor.toString(),
            )
        }
        db.update("update account set active=false,removed_at=utc_timestamp(6) where id=?", other)
        val actors = get("$base/$id/execution")["reports"].values().map { it["actor"].asString() }
        assertEquals(listOf("Direção de teste (Removido)", "Direção de teste"), actors)
    }

    /** Um apontamento inserido sem o início e o tempo da tarefa, como a API anterior a eles o gravava; devolve a chave dele. */
    private fun legacyReport(order: UUID): UUID = UUID.randomUUID().also { request ->
        db.update(
            """insert into production_stage_report
            (plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,actor_subject)
            values(?,?,?,0,0,1,'Direção de teste',?,?)""",
            plant,
            order,
            request,
            System.getenv("OIDC_ISSUER"),
            account.toString(),
        )
    }

    private fun releasedOrder(): UUID {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        return id
    }

    private val access get() = PlantAccess(PlantId(plant), GroupId(group), Actor(System.getenv("OIDC_ISSUER"), "$account"), "Direção")
    private val noon = java.time.LocalDateTime.of(2026, 12, 17, 12, 0)

    @Test fun theStageTimeColumnsAcceptTheApiBefore() {
        val id = releasedOrder()
        val request = legacyReport(id)
        val report = get("$base/$id/execution")["reports"].single()
        assertTrue(report["workedMinutes"] == null || report["workedMinutes"].isNull)
        assertFalse(report.has("workedTyped"))
        assertFalse(report.has("workedFixed"))
        assertTrue(fixes.correct(access, id, UUID.randomUUID(), request, 30, noon))
        val refused = assertThrows<DataAccessException> {
            db.update("update production_report_worked_fix set minutes=1 where plant_id=? and order_id=?", plant, id)
        }
        assertTrue(refused.mostSpecificCause.message.orEmpty().contains("Lançamento só aceita inclusão"))
        assertThrows<DataAccessException> { db.update("delete from production_report_worked_fix where plant_id=?", plant) }
    }

    @Test fun theMostRecentCorrectionReplacesTheMeasuredMinutes() {
        val id = releasedOrder()
        val request = UUID.randomUUID()
        db.update(
            """insert into production_stage_report
            (plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,actor_subject,worked_minutes,worked_typed)
            values(?,?,?,0,0,1,'Direção de teste',?,?,90,true)""",
            plant,
            id,
            request,
            System.getenv("OIDC_ISSUER"),
            account.toString(),
        )
        fun minutes() = get("$base/$id/execution")["reports"].single().let { it["workedMinutes"].longValue() to it.has("workedFixed") }
        assertEquals(90L to false, minutes())
        assertTrue(fixes.correct(access, id, UUID.randomUUID(), request, 100, noon))
        assertTrue(fixes.correct(access, id, UUID.randomUUID(), request, 120, noon.plusMinutes(1)))
        assertEquals(120L to true, minutes())
        val entry = stageReports.recent(PlantId(plant), 10).single()
        assertEquals(request, entry.requestId)
        assertEquals(120L, entry.workedMinutes)
        assertTrue(entry.workedFixed)
        assertTrue(entry.workedTyped)
    }

    @Test fun aRepeatedCorrectionKeyIsRefusedWithoutWriting() {
        val id = releasedOrder()
        val request = legacyReport(id)
        val key = UUID.randomUUID()
        assertTrue(fixes.correct(access, id, key, request, 10, noon))
        assertFalse(fixes.correct(access, id, key, request, 20, noon))
        assertEquals(10L, stageReports.recent(PlantId(plant), 10).single().workedMinutes)
    }

    @Test fun aPersonHasOneOpenStartPerStage() {
        val id = releasedOrder()
        val first = UUID.randomUUID()
        assertTrue(stageStarts.insert(access, id, first, 0, 0, noon))
        assertFalse(stageStarts.insert(access, id, UUID.randomUUID(), 0, 0, noon.plusMinutes(5)))
        val other = access.copy(actor = Actor(System.getenv("OIDC_ISSUER"), "outra-pessoa"), actorName = "Outra")
        assertTrue(stageStarts.insert(other, id, UUID.randomUUID(), 0, 0, noon.plusMinutes(10)))
        val open = stageStarts.open(PlantId(plant), listOf(id))[id].orEmpty().sortedBy { it.since }
        assertEquals(listOf("Direção", "Outra"), open.map { it.name })
        assertEquals(listOf(first), open.take(1).map { it.id })
        assertEquals(noon, open.first().since)
        assertTrue(stageStarts.remove(PlantId(plant), id, first))
        assertFalse(stageStarts.remove(PlantId(plant), id, first))
        assertEquals(1, stageStarts.open(PlantId(plant), listOf(id))[id].orEmpty().size)
    }

    private fun delete(path: String, actor: RequestPostProcessor = admin, status: Int = 200): JsonNode {
        val response = mvc.delete(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /**
     * Início e fim da tarefa: o início aparece no cartão do Kanban, o nome só com `board.data.people`; quem aponta no setor
     * inicia a etapa dele, e só a própria conta cancela o seu início. A repetição não grava nem publica.
     */
    @Test fun aStartedStageShowsOnTheBoardAndOnlyItsOwnerCancelsIt(events: ApplicationEvents) {
        val id = releasedOrder()
        val path = "$base/$id"
        db.update("insert into sector(plant_id,id,name) values(?,'cut','Corte'),(?,'assembly','Montagem')", plant, plant)
        val member = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            System.getenv("OIDC_ISSUER"),
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        fun allow(key: String) = db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,'cut','allow')",
            plant,
            member,
            key,
        )
        allow("board.open")
        allow("board.report")
        val operator = user(member)
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0)
        fun starts(actor: RequestPostProcessor = admin) = get("$base/kanban", actor = actor).single().at("/pieces/0/steps/0/starts")
        val mine = UUID.randomUUID()
        val started = put("$path/stage-starts/$mine", cut).at("/pieces/0/steps/0/starts").single()
        assertEquals(listOf("true", "$mine", "Direção de teste"), listOf("mine", "id", "person").map { started[it].asString() })
        val since = started["since"].stringValue()
        put("$path/stage-starts/$mine", cut)
        put("$path/stage-starts/${UUID.randomUUID()}", cut)
        assertEquals(listOf(since), starts().values().map { it["since"].stringValue() })
        assertEquals(since, get("$path/execution?view=board").at("/pieces/0/steps/0/starts/0/since").stringValue())
        val seen = starts(operator).single()
        assertEquals(since, seen["since"].stringValue())
        assertFalse(seen["mine"].booleanValue())
        assertFalse(seen.has("id") || seen.has("person"), seen.toString())
        allow("board.data.people")
        assertEquals("Direção de teste", starts(operator).single()["person"].stringValue())
        put("$path/stage-starts/${UUID.randomUUID()}", cut + ("stepIndex" to 1), 403, operator)
        val empty = put("$path/stage-starts/${UUID.randomUUID()}", cut + ("stepIndex" to 1), 409)
        assertEquals("Não há peças para iniciar nesta etapa.", empty["error"].stringValue())
        put("$path/stage-starts/${UUID.randomUUID()}", cut + ("stepIndex" to 9), 400)
        val theirs = UUID.randomUUID()
        val both = put("$path/stage-starts/$theirs", cut, actor = operator).at("/pieces/0/steps/0/starts")
        assertEquals(listOf(false, true), both.values().map { it["mine"].booleanValue() })
        assertEquals("$theirs", both[1]["id"].stringValue())
        // Sem board.report em nenhum setor, 403; com a OS fora do alcance (a Pintura não está no roteiro), 404. Nenhum apaga.
        db.update("insert into sector(plant_id,id,name) values(?,'paint','Pintura')", plant)
        delete("$path/stage-starts/$theirs", sectorOperator("cut", "board.open"), 403)
        val unseen = delete("$path/stage-starts/$theirs", sectorOperator("paint", "board.open", "board.report"), 404)
        assertEquals("OS ausente nesta unidade.", unseen["error"].stringValue())
        // Cancelar o início de outra conta não apaga nada; o próprio some do Kanban, e a repetição não publica de novo.
        assertEquals(2, delete("$path/stage-starts/$mine", operator).at("/pieces/0/steps/0/starts").size())
        val left = delete("$path/stage-starts/$mine").at("/pieces/0/steps/0/starts")
        assertEquals(listOf(false), left.values().map { it["mine"].booleanValue() })
        delete("$path/stage-starts/$mine")
        assertEquals(listOf("$theirs"), starts(operator).values().map { it["id"].stringValue() })
        assertEquals(listOf(id, id), events.stream(StageStarted::class.java).map { it.orderId }.toList())
        assertEquals(listOf(mine), events.stream(StageStartCancelled::class.java).map { it.startId }.toList())
    }

    /** Revisão final: encerrar a OS apaga os inícios abertos dela, sem fato; os da outra OS ficam. */
    @Test fun closingTheOrderDropsItsOpenStarts(events: ApplicationEvents) {
        val id = releasedOrder()
        val other = releasedOrder()
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0)
        put("$base/$id/stage-starts/${UUID.randomUUID()}", cut)
        put("$base/$other/stage-starts/${UUID.randomUUID()}", cut)
        put("$base/$id/closure", mapOf("reason" to "Lote encerrado"))
        val open = "select count(*) from production_stage_start where plant_id=? and order_id=?"
        assertEquals(listOf(0, 1), listOf(id, other).map { db.queryForObject(open, Int::class.java, plant, it) })
        assertEquals(0, events.stream(StageStartCancelled::class.java).count())
    }

    /** 08:12 na fábrica (São Paulo), a hora do início nos testes do tempo. */
    private val eightTwelve: Instant = Instant.parse("2026-12-17T11:12:00Z")
    private val cutStage = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1)

    /**
     * Início e fim da tarefa: o apontamento fecha o início de quem aponta e grava os minutos do relógio (a etapa sem setor conta o
     * relógio inteiro). O início da outra pessoa continua no cartão (Foco 4). A mesma chave, depois que o início foi consumido,
     * devolve o gravado sem pedir o tempo nem fechar o início novo (Foco 3). O apontamento parcial também fecha o início: o
     * próximo pede início ou tempo.
     */
    @Test fun theReportClosesItsOwnStartAndRecordsTheClockMinutes(events: ApplicationEvents) {
        val path = "$base/${releasedOrder()}"
        db.update("insert into sector(plant_id,id,name) values(?,'cut','Corte')", plant)
        val operator = sectorOperator("cut", "board.open", "board.report")
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0)
        clock.at(eightTwelve)
        put("$path/stage-starts/${UUID.randomUUID()}", cut)
        val theirs = UUID.randomUUID()
        put("$path/stage-starts/$theirs", cut, actor = operator)
        clock.at(eightTwelve.plus(85, ChronoUnit.MINUTES))
        val key = UUID.randomUUID()
        val done = put("$path/reports/$key", cutStage)
        val report = done["reports"].single()
        assertEquals("2026-12-17T11:12:00Z", report["startedAt"].stringValue())
        assertEquals(85, report["workedMinutes"].intValue())
        assertFalse(report.has("workedTyped"), report.toString())
        assertEquals(listOf(false), done.at("/pieces/0/steps/0/starts").values().map { it["mine"].booleanValue() })
        val board = get("$base/kanban", actor = operator).single().at("/pieces/0/steps/0/starts")
        assertEquals(listOf("$theirs"), board.values().map { it["id"].stringValue() })
        put("$path/stage-starts/${UUID.randomUUID()}", cut)
        val replay = put("$path/reports/$key", cutStage)
        assertEquals(report, replay["reports"].single())
        assertEquals(listOf(false, true), replay.at("/pieces/0/steps/0/starts").values().map { it["mine"].booleanValue() })
        assertEquals(1, put("$path/reports/${UUID.randomUUID()}", cutStage).at("/pieces/0/steps/0/starts").size())
        val refused = put("$path/reports/${UUID.randomUUID()}", cutStage, 400)
        assertEquals("Informe quanto tempo levou.", refused["error"].stringValue())
        assertEquals(2, events.stream(StageReported::class.java).count())
    }

    /**
     * Sem início, o apontamento pede quanto tempo levou, de 1 min a 99 h 59; a recusa vem antes de qualquer gravação e não deixa
     * apontamento, consumo nem fato. Com o tempo, ele fica marcado como informado.
     */
    @Test fun withoutAStartTheReportNeedsTheTypedTime(events: ApplicationEvents) {
        val plate = plate()
        publish(plate to "1")
        open(plate)
        val path = "$base/${UUID.randomUUID()}"
        put(path, command())
        put("$path/release")
        val used = cutStage + ("consumption" to listOf(mapOf("materialId" to plate, "quantity" to "2")))
        assertEquals("Informe quanto tempo levou.", put("$path/reports/${UUID.randomUUID()}", used, 400)["error"].stringValue())
        for (minutes in listOf(0, -1, 6000)) {
            val refused = put("$path/reports/${UUID.randomUUID()}", used + ("minutes" to minutes), 400)
            assertEquals("Informe um tempo de 1 min a 99 h 59.", refused["error"].stringValue())
        }
        for (minutes in listOf("90", 1.5)) {
            val refused = put("$path/reports/${UUID.randomUUID()}", used + ("minutes" to minutes), 400)
            assertEquals("Informe quanto tempo levou em minutos inteiros.", refused["error"].stringValue())
        }
        val untouched = get("$path/execution")
        assertEquals(0, untouched["reports"].size())
        assertEquals("0", untouched["materials"].single()["consumed"].asString())
        assertEquals(0, events.stream(StageReported::class.java).count())
        val typed = put("$path/reports/${UUID.randomUUID()}", used + ("minutes" to 90))["reports"].single()
        assertEquals(listOf(90, true), listOf(typed["workedMinutes"].intValue(), typed["workedTyped"].booleanValue()))
        assertFalse(typed.has("startedAt"), typed.toString())
    }

    @Test fun aCorrectionKeyRepeatsOnlyWithTheSameDataEvenAfterAReversal(events: ApplicationEvents) {
        val id = releasedOrder()
        val path = "$base/$id"
        val report = put("$path/reports/${UUID.randomUUID()}", cutStage + ("minutes" to 90))["reports"].single()["requestId"].stringValue()
        val key = UUID.randomUUID()
        val fix = { request: String, minutes: Int, status: Int ->
            put("$path/worked-corrections/$key", mapOf("reportId" to request, "minutes" to minutes), status)
        }
        fix(report, 120, 204)
        put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))
        fix(report, 120, 204)
        val reused = "Chave de correção reutilizada com outros dados."
        assertEquals(reused, fix(report, 130, 409)["error"].stringValue())
        assertEquals(reused, fix("${UUID.randomUUID()}", 120, 409)["error"].stringValue())
        val audits = "select count(*) from access_audit where action='production.report.worked' and target=?"
        assertEquals(1, db.queryForObject(audits, Int::class.java, "$plant/$id"))
        assertEquals(1, events.stream(StageWorkedCorrected::class.java).count())
    }

    /**
     * Início e fim da tarefa: só o administrador corrige o tempo de um apontamento. A correção vale no histórico e no Kanban, a
     * mais recente prevalece, e a auditoria diz de quanto para quanto (sem tempo, quando o apontamento não tinha). A repetição da
     * chave não grava, não audita nem publica; o estornado e o de outra OS são recusados.
     */
    @Test fun theAdministratorCorrectsTheTimeOfAReport(events: ApplicationEvents) {
        val id = releasedOrder()
        val path = "$base/$id"
        db.update("insert into sector(plant_id,id,name) values(?,'cut','Corte')", plant)
        val operator = sectorOperator("cut", "board.open", "board.report")
        val report = UUID.fromString(
            put("$path/reports/${UUID.randomUUID()}", cutStage + ("minutes" to 90))["reports"].single()["requestId"].stringValue(),
        )
        val key = UUID.randomUUID()
        val fix = { minutes: Any, request: UUID, status: Int ->
            put(
                "$path/worked-corrections/$request",
                mapOf(
                    "reportId" to report,
                    "minutes" to minutes,
                ),
                status,
            )
        }
        put("$path/worked-corrections/$key", mapOf("reportId" to report, "minutes" to 120), 403, operator)
        fix(120, key, 204)
        fix(120, key, 204)
        val shown = get("$path/execution")["reports"].single()
        assertEquals(listOf(120, true), listOf(shown["workedMinutes"].intValue(), shown["workedFixed"].booleanValue()))
        assertEquals(
            listOf(120L to true),
            get("$base/reports").values().map {
                it["workedMinutes"].longValue() to
                    it["workedFixed"].booleanValue()
            },
        )
        fix(100, UUID.randomUUID(), 204)
        assertEquals(100, get("$path/execution")["reports"].single()["workedMinutes"].intValue())
        val number = db.queryForObject("select plant_number from production_order where id=?", Long::class.java, id)
        val audited = db.queryForList(
            "select reason from access_audit where action='production.report.worked' and target=? order by id",
            String::class.java,
            "$plant/$id",
        )
        assertEquals(
            listOf(
                "Tempo do apontamento de 1 em Corte na OS $number: de 90 para 120 min",
                "Tempo do apontamento de 1 em Corte na OS $number: de 120 para 100 min",
            ),
            audited,
        )
        assertEquals(2, events.stream(StageWorkedCorrected::class.java).filter { it.reportId == report && it.orderId == id }.count())
        for (minutes in listOf(0, 6000, -1, "90", 1.5)) {
            assertEquals("Informe um tempo de 1 min a 99 h 59.", fix(minutes, UUID.randomUUID(), 400)["error"].stringValue())
        }
        put("$path/worked-corrections/${UUID.randomUUID()}", mapOf("reportId" to UUID.randomUUID(), "minutes" to 10), 404)
        val other = releasedOrder()
        put("$base/$other/worked-corrections/${UUID.randomUUID()}", mapOf("reportId" to report, "minutes" to 10), 404)
        put("$path/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))
        assertEquals("Apontamento estornado não tem tempo a corrigir.", fix(10, UUID.randomUUID(), 409)["error"].stringValue())
        val untimed = legacyReport(other)
        put("$base/$other/worked-corrections/${UUID.randomUUID()}", mapOf("reportId" to untimed, "minutes" to 30), 204)
        val first = db.queryForObject(
            "select reason from access_audit where action='production.report.worked' and target=?",
            String::class.java,
            "$plant/$other",
        )
        assertEquals(
            "Tempo do apontamento de 1 em Corte na OS ${db.queryForObject(
                "select plant_number from production_order where id=?",
                Long::class.java,
                other,
            )}: de sem tempo para 30 min",
            first,
        )
        assertEquals(3, events.stream(StageWorkedCorrected::class.java).count())
    }

    /** O tempo gravado volta igual na execução da OS e no histórico de apontamentos: o medido com o início, o informado sem. */
    @Test fun theWorkedTimeComesBackInTheExecutionAndInTheHistory() {
        val path = "$base/${releasedOrder()}"
        clock.at(eightTwelve)
        put("$path/stage-starts/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0))
        clock.at(eightTwelve.plus(85, ChronoUnit.MINUTES))
        val measured = UUID.randomUUID()
        put("$path/reports/$measured", cutStage)
        val typed = UUID.randomUUID()
        put("$path/reports/$typed", cutStage + ("minutes" to 90))
        fun JsonNode.time() = listOf("startedAt", "workedMinutes", "workedTyped").map { this[it]?.asString() }
        val expected = mapOf("$typed" to listOf(null, "90", "true"), "$measured" to listOf("2026-12-17T11:12:00Z", "85", null))
        assertEquals(expected, get("$path/execution")["reports"].values().associate { it["requestId"].stringValue() to it.time() })
        val history = get("$base/reports").values().filter { it["requestId"].stringValue() in expected }
        assertEquals(expected, history.associate { it["requestId"].stringValue() to it.time() })
    }

    /**
     * Foco 1: o relógio conta só no horário das equipes do setor da etapa, na hora da fábrica. Iniciou às 16h10, turno das 7h às
     * 17h com almoço das 11h30 às 13h, apontou no dia seguinte às 9h15: 50 + 135 min, nunca 17 h 05. Vale também para a etapa
     * só com o nome do setor (OS antiga), que é do setor como no Kanban e na produtividade.
     */
    @Test fun theClockCountsOnlyTheShiftsOfTheStageSector() {
        db.update("insert into sector(plant_id,id,name) values(?,'cut','Corte')", plant)
        val zone = ZoneId.of("America/Sao_Paulo")
        val day = LocalDate.now(zone).minusDays(2)
        val shift = mapOf("days" to (1..7).toList(), "start" to "07:00", "end" to "17:00", "breakMinutes" to 90, "breakStart" to "11:30")
        val team = UUID.randomUUID()
        val schedule = mapOf("since" to "${day.minusDays(1)}", "stations" to 1, "shifts" to listOf(shift))
        mvc.post("/api/units/$plant/user-administration/teams") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("id" to team, "name" to "Turno $team", "sectorId" to "cut", "schedule" to schedule))
        }.andExpect { status { isOk() } }
        val named = PieceLine(item(Kind.PART, "Eixo"), 1, listOf(RouteStep("Corte")))
        val sheet = Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte", "cut"))), named), emptyList())
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        clock.at(day.atTime(16, 10).atZone(zone).toInstant())
        for (piece in 0..1) put("$path/stage-starts/${UUID.randomUUID()}", mapOf("pieceIndex" to piece, "stepIndex" to 0))
        clock.at(day.plusDays(1).atTime(9, 15).atZone(zone).toInstant())
        val worked = (0..1).map { piece ->
            val key = UUID.randomUUID()
            val reports = put("$path/reports/$key", cutStage + ("pieceIndex" to piece))["reports"]
            reports.single { it["requestId"].stringValue() == "$key" }["workedMinutes"].intValue()
        }
        assertEquals(listOf(185, 185), worked)
    }

    @Test fun previewShowsVisibleAuthorsAndFinishedCardsOnlyAfterTheLastRealStep() {
        val secondPiece = item(Kind.PART, "Eixo")
        val draft = sheets.create(
            GroupId(group),
            product,
            Sheet(
                listOf(
                    PieceLine(wheel, 1, listOf(RouteStep("Corte"), RouteStep("Montagem"))),
                    PieceLine(secondPiece, 1, listOf(RouteStep("Corte"))),
                ),
                emptyList(),
            ),
        )
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        val order = UUID.randomUUID()
        val path = "$base/$order"
        put(path, command(kits = 2))
        put("$path/release")
        val preview = "/api/units/$plant/user-administration/people/$account/preview"
        val initial = get(preview)
        assertTrue(initial["available"].booleanValue())
        assertFalse(initial.toString().contains("Concluído"))
        // O Corte da Roda é apontado em duas vezes: o apontamento mais recente da peça é de outra etapa que a Montagem.
        put("$path/reports/${UUID.randomUUID()}", work(0, 0, 1))
        put("$path/reports/${UUID.randomUUID()}", work(0, 1, 1))
        put("$path/reports/${UUID.randomUUID()}", work(1, 0, 1))
        put("$path/reports/${UUID.randomUUID()}", work(0, 0, 1))
        val full = get(preview)["lanes"].values()
        val finished = full.single { it["name"].stringValue() == "Concluído" }["cards"].values()
        assertEquals(setOf("Roda", "Eixo"), finished.map { it["label"].stringValue() }.toSet())
        assertTrue(
            finished.all { card ->
                card["fields"].values().any {
                    it["label"].stringValue() == "Responsável" &&
                        it["value"].stringValue() == "Direção de teste"
                }
            },
        )
        val cut = full.single { it["name"].stringValue() == "Corte" }["cards"].values()
        assertEquals(listOf("Eixo"), cut.map { it["label"].stringValue() })

        val reader = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            reader,
            group,
            System.getenv("OIDC_ISSUER"),
            reader.toString(),
            "Corte",
        )
        db.update("insert into sector(plant_id,id,name) values(?,'cut','Corte')", plant)
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, reader)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'board.open','cut','allow')",
            plant,
            reader,
        )
        val partial = get("/api/units/$plant/user-administration/people/$reader/preview")
        val partialFinished = partial["lanes"].values().single { it["name"].stringValue() == "Concluído" }["cards"].values()
        assertEquals(listOf("Eixo"), partialFinished.map { it["label"].stringValue() })
        assertFalse(partial.toString().contains("Responsável"))
    }

    @Test fun stageLossLeavesTheStepAndAppearsInTheReportHistory(events: ApplicationEvents) {
        publish()
        val order = UUID.randomUUID()
        val path = "$base/$order"
        put(path, command(kits = 10))
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 30) + ("lost" to 5))
        val cut = get("$path/execution")["pieces"][0]["steps"]
        assertEquals(listOf("5", "30", "5"), listOf(cut[0]["available"], cut[0]["completed"], cut[0]["lost"]).map { it.stringValue() })
        assertEquals("30", cut[1]["available"].stringValue())
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 0) + ("lost" to 6), 409)
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 0), 400)
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 0) + ("lost" to 5))
        val history = get("$base/reports").values()
        assertEquals(listOf(5, 5), history.map { it["lost"].intValue() })
        assertEquals(listOf(0, 30), history.map { it["quantity"].intValue() })
        assertTrue(history.all { it["actor"].stringValue() == "Direção de teste" && it["stage"].stringValue() == "Corte" })
        assertEquals("Roda", history.first()["piece"].stringValue())
        assertEquals(1, events.stream(OrderReleased::class.java).count())
        assertEquals(listOf(30 to 5, 0 to 5), events.stream(StageReported::class.java).map { it.quantity to it.lost }.toList())
    }

    @Test fun internalOrderValuationAndReceiptAuthorsHaveIndependentFieldGrants() {
        val producer = item(Kind.PRODUCT, "Intermediário do ensaio")
        val draft = sheets.create(
            GroupId(group),
            producer,
            Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList(), StockOutput(plate(), unit)),
        )
        sheets.publishIn(db, plant, GroupId(group), producer, draft, draft.revision, Actor("teste", "Engenharia"))
        val order = UUID.randomUUID()
        val path = "$base/$order"
        put(path, mapOf("productId" to producer, "version" to 1, "quantity" to 2))
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 2))
        val cost = "/api/units/$plant/costs/internal-orders/$order"
        val estimate = mapOf("unitCost" to "3.00", "source" to "Ensaio da fábrica")
        put("$cost/estimate", estimate)
        put("$path/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1, "lost" to 0))
        val reader = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            reader,
            group,
            System.getenv("OIDC_ISSUER"),
            reader.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, reader)
        fun allow(key: String) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, reader, key)
        }
        allow("orders.open")
        val actor = user(reader)
        get(cost, 403, actor)
        val receipts = "$path/receipt-lines"
        assertTrue(get(receipts, actor = actor).single()["actor"].isNull)
        allow("orders.data.costs")
        assertEquals("Ensaio da fábrica", get(cost, actor = actor)["estimateSource"].stringValue())
        put("$cost/estimate", estimate, 403, actor)
        allow("orders.close")
        put("$cost/estimate", estimate, 200, actor)
        allow("orders.data.people")
        assertEquals("Direção de teste", get(receipts, actor = actor).single()["actor"].stringValue())
        // Encerrar um intermediário registra o custo final: sem o campo de custos, nem quem pode encerrar a OS o faz.
        db.update("delete from person_rule where account_id=? and permission_key='orders.data.costs'", reader)
        val closure = mapOf("reason" to "Lote encerrado", "totalCost" to "6.00")
        put("$path/closure", closure, 403, actor)
        allow("orders.data.costs")
        assertEquals("closed", put("$path/closure", closure, 200, actor)["status"].stringValue())
    }

    @Test fun factoryCalendarIncludesLocalMidnightAndPreservesExplicitLegacyOffset() {
        db.update("insert into plant_calendar(plant_id,time_zone) values(?,?)", plant, "America/Manaus")
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        db.update("update production_order set created_at='2026-11-25 03:30:00' where plant_id=? and id=?", plant, id)
        val path = "/api/units/$plant/dashboard?from=2026-11-24&until=2026-11-24"
        assertEquals("America/Manaus", get("/api/me/context")["units"].single()["timeZone"].stringValue())
        assertEquals(id.toString(), get(path).single()["recordId"].stringValue())
        assertTrue(get("$path&offset=-180").isEmpty)
    }

    @Test fun scopedReadersCannotActOnForeignOrdersOrConsumeUnitWideStock() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        val member = UUID.randomUUID()
        val operator = user(member)
        val issuer = System.getenv("OIDC_ISSUER")
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            issuer,
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        for ((key, name) in listOf("cut" to "Corte", "paint" to "Pintura")) {
            db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, key, name)
        }
        fun allow(key: String, sector: String? = null) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
                plant,
                member,
                key,
                sector,
            )
        }
        val event = "$path/reports/" + UUID.randomUUID()
        fun report(step: Int = 0, code: Int, consume: Boolean = false) {
            val body = mutableMapOf<String, Any>("pieceIndex" to 0, "stepIndex" to step, "quantity" to 1, TOOK)
            // Economia: o operador do setor só informa o material previsto na etapa; a placa é da OS inteira.
            if (consume) body["consumption"] = listOf(mapOf("materialId" to plates, "quantity" to "1"))
            put(event, body, code, operator)
        }
        allow("board.open", "paint")
        allow("board.report", "paint")
        allow("orders.open", "paint")
        get(path, 404, operator)
        get("$path/execution?view=board", 404, operator)
        report(code = 404)
        get("$path/execution?view=estoque", 400, operator)
        allow("board.open", "cut")
        allow("board.report", "cut")
        get("$path/execution?view=board", actor = operator)
        report(step = 99, code = 403)
        report(code = 403, consume = true)
        allow("board.open")
        val broadRead = get("$path/execution?view=board", actor = operator)
        assertFalse(broadRead.at("/pieces/0/steps/1/canReport").booleanValue())
        report(step = 1, code = 403)
        report(step = 99, code = 403)
        report(code = 403, consume = true)
        allow("board.report")
        report(step = 99, code = 400)
        allow("orders.open")
        report(code = 200)
        // O apontamento só existe no Kanban (C2): a tela de Ordens não calcula mais onde a pessoa aponta.
        assertFalse(get("$path/execution?view=orders", actor = operator).at("/pieces/0/steps/0").has("canReport"))
    }

    @Test fun operatorScopeProtectsKanbanReportsOrderAndPrintableRouting() {
        publish()
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        val member = UUID.randomUUID()
        val operator = user(member)
        db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, "cut", "Corte")
        db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, "assembly", "Montagem")
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            System.getenv("OIDC_ISSUER"),
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        for (key in listOf("board.open", "board.report", "orders.open")) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
                plant,
                member,
                key,
                "cut",
            )
        }
        val data = get("$base/kanban", actor = operator).single()
        assertTrue(data.path("pieces").isArray, data.toString())
        assertEquals("Corte", data.at("/pieces/0/steps/0/name").stringValue())
        assertFalse(data.toString().contains("Montagem"))
        assertFalse(get(path, actor = operator).toString().contains("Montagem"))
        db.update(
            "insert into sales_channel(plant_id,channel_id,name,name_key,active,commission_bp) values(?,'test','Loja','loja',true,800)",
            plant,
        )
        db.update(
            "insert into product_channel_price(group_id,plant_id,product_id,channel_id,reference_cents) values(?,?,?,'test',5590)",
            group,
            plant,
            product,
        )
        assertFalse(get("$base/kanban", actor = operator).toString().contains("55,90"))
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'board.data.prices','cut','allow')",
            plant,
            member,
        )
        val prices = get("$base/kanban", actor = operator).toString()
        assertTrue(prices.contains("55,90"), prices)
        assertFalse(prices.contains("Comissão"))
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'board.data.margin','cut','allow')",
            plant,
            member,
        )
        val commercial = get("$base/kanban", actor = operator).toString()
        assertTrue(commercial.contains("Comissão · Loja"), commercial)
        assertTrue(commercial.contains("8%"), commercial)
        // Dia na fábrica, A2-21: o preço e a comissão saem no Kanban só pela concessão do setor; o admin, que tem a fábrica
        // inteira, os vê em Custos e preços.
        val whole = get("$base/kanban").toString()
        assertFalse(whole.contains("55,90") || whole.contains("Comissão"), whole)
        assertFalse(get("$path/execution", actor = operator).toString().contains("55,90"))
        val key = UUID.randomUUID()
        put("$path/reports/$key", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 1, TOOK), 403, operator)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'board.open','assembly','allow')",
            plant,
            member,
        )
        put("$path/reports/$key", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 1, TOOK), 403, operator)
        // Com a Montagem à vista, o preço do Corte fica só no cartão do Corte.
        val steps = get("$base/kanban", actor = operator).single()["pieces"][0]["steps"].values().associateBy { it["name"].stringValue() }
        assertTrue(steps.getValue("Corte")["fields"].toString().contains("55,90"))
        assertFalse(steps.getValue("Montagem").toString().contains("55,90"))
        db.update("delete from person_rule where plant_id=? and account_id=? and sector_id='assembly'", plant, member)
        val result = put("$path/reports/$key", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1, TOOK), 200, operator)
        assertFalse(result["reports"].single().has("actor"))
        val preview = get("/api/units/$plant/user-administration/people/$member/preview")
        assertTrue(preview["available"].booleanValue())
        assertEquals(1, preview["lanes"].size())
        assertEquals("Corte", preview.at("/lanes/0/name").stringValue())
        get("/api/units/$plant/user-administration/people/$member/preview", 403, operator)
        db.update("delete from person_rule where plant_id=? and account_id=? and permission_key='board.open'", plant, member)
        get("$base/kanban", 403, operator)
        get("$path/execution?view=board", 403, operator)
        put("$path/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 1, TOOK), 403, operator)
        assertFalse(get("/api/units/$plant/user-administration/people/$member/preview")["available"].booleanValue())
        assertFalse(get(path, actor = operator).toString().contains("Montagem"))
    }
    private fun balances(material: UUID, physical: String, reserved: String, available: String) {
        val current = get(stock(material))
        assertEquals(listOf(physical, reserved, available), listOf("physical", "reserved", "available").map { current[it].stringValue() })
    }

    @Test fun checksPartialInternalProductionAndReconcilesTheConsumedPlatesAtClosure() {
        val plates = plate()
        val producer = item(Kind.PRODUCT, "Placa interna")
        val draft = sheets.create(
            GroupId(group),
            producer,
            Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList(), StockOutput(plates, unit)),
        )
        sheets.publishIn(db, plant, GroupId(group), producer, draft, 1, Actor("teste", "Engenharia"))
        val id = UUID.randomUUID()
        val path = "$base/$id"
        val costs = "/api/units/$plant/costs/internal-orders/$id"
        val spreadsheetCompletion = workbookNumber("9!C9", "intermediario_encerrado").intValueExact()
        assertEquals(100, spreadsheetCompletion)
        put(path, mapOf("productId" to producer, "version" to 1, "quantity" to spreadsheetCompletion))
        put("$path/release")
        val planning = "/api/units/$plant/planning"
        assertTrue(get("/api/units/$plant/dashboard/current/assembly")["rows"].isEmpty)
        // Volta ao 10/10, 9.4: a ficha com saída intermediária fica de fora já na leitura, sem desserializar o corpo.
        assertTrue(production.kitSheets(GroupId(group)).none { it.product.productId == producer })
        assertTrue(get("$planning/products/$producer/versions/1/orders").isEmpty)
        put("$planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        val receipt = UUID.randomUUID()
        val first = "$path/finished-receipts/$receipt"
        val checked = mapOf("quantity" to 58, "lost" to 2)
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 60))
        assertEquals(
            "60",
            get("/api/units/$plant/dashboard/current/stages")["rows"].single {
                it["stage"].isNull
            }["quantity"].stringValue(),
        )
        put(first, checked, 409)
        val estimate = mapOf("unitCost" to "4.00", "source" to "Ficha de custo do ensaio")
        assertTrue(get(costs)["estimateSource"].isNull)
        put("$costs/estimate", estimate + ("unitCost" to "-1"), 400)
        put("$costs/estimate", estimate + ("source" to " "), 400)
        put("$costs/estimate", estimate)
        val boardCosts = get("$base/kanban").toString()
        assertTrue(boardCosts.contains("Custo unitário estimado") && boardCosts.contains("R$ 4,00"), boardCosts)
        put("$costs/estimate", estimate)
        put("$costs/estimate", estimate + ("source" to "Outra referência"), 409)
        put("$costs/estimate", estimate + ("unitCost" to "3.50"), 409)
        put(first, mapOf("quantity" to 0, "lost" to 0), 400)
        put(first, mapOf("quantity" to 98, "lost" to 3), 409)
        assertEquals(40, put(first, checked)["remaining"].intValue())
        put(first, checked)
        put(first, checked + ("lost" to 1), 409)
        balances(plates, "58", "0", "58")
        // Excel waits for closure. The approved ERP rule credits the first 58 approved units immediately.
        val spreadsheetPartial = workbookNumber("9!C9", "intermediario_parcial").intValueExact()
        assertEquals(0, spreadsheetPartial)
        assertEquals(58, get("$path/finished-receipts")["received"].intValue() - spreadsheetPartial)
        assertEquals(
            58,
            get(stock(plates))["physical"].stringValue().toInt() - workbookNumber("9!E9", "intermediario_parcial").intValueExact(),
        )
        val movement = get(stock(plates))["movements"].single()
        assertEquals("internal", movement["kind"].stringValue())
        assertEquals(id.toString(), movement["orderId"].stringValue())
        assertEquals(receipt.toString(), movement["receiptId"].stringValue())
        assertEquals("Direção de teste", movement["actorName"].stringValue())
        // Dia na fábrica, A1-45: o extrato traz o número da OS, para a tela não mostrar o identificador interno.
        assertEquals(get(path)["number"].longValue(), movement["orderNumber"].longValue())
        put("${stock(plates)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to movement["requestId"].stringValue()), 409)
        publish(plates to "1")
        val mountable = get("/api/units/$plant/dashboard/current/assembly")["rows"].single()
        assertEquals(product.toString(), mountable["productId"].stringValue())
        assertEquals(0, mountable["kits"].intValue())
        assertEquals(0, get("$planning/products/$product/versions/1/capacity")["parts"].single()["ready"].intValue())
        val consumer = "$base/${UUID.randomUUID()}"
        put(consumer, command(kits = 20))
        put("$consumer/release")
        balances(plates, "58", "20", "38")
        put("$planning/orders/${consumer.substringAfterLast('/')}/separations/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$consumer/reports/${UUID.randomUUID()}", work(quantity = 1, material = plates, used = "10"))
        assertEquals("40.00", get(costs)["consumptions"].single()["value"].stringValue())
        // A tela mostra a OS do consumo pelo número dela, nunca pelo identificador interno.
        assertEquals(get(consumer)["number"].longValue(), get(costs)["consumptions"].single()["orderNumber"].longValue())
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 2))
        put("$path/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 2))
        val physical = get(stock(plates))
        val closure = mapOf("reason" to "Lote encerrado", "totalCost" to "300.00")
        // Sem material nem R$/hora o custo calculado é zero, e o intermediário já consumido pede o apurado (dia na fábrica, A2-23).
        put("$path/closure", mapOf("reason" to "Sem custo final"), 400)
        put("$path/closure", closure)
        put("$path/closure", closure)
        // A repetição com outro valor é recusada, mesmo com a OS já encerrada.
        put("$path/closure", closure + ("totalCost" to "299.00"), 409)
        assertEquals(physical, get(stock(plates)))
        val valued = get(costs)
        // Excel credits all planned units. The early ERP closure keeps 60 accepted; 10 have already been issued.
        assertEquals(40, spreadsheetCompletion - valued["received"].intValue())
        assertEquals(50, workbookNumber("9!E9", "intermediario_encerrado").intValueExact() - physical["physical"].stringValue().toInt())
        assertEquals("5.00", valued["finalUnitCost"].stringValue())
        assertEquals("60.00", valued["adjustment"].stringValue())
        assertEquals("250.00", valued["remainingValue"].stringValue())
        assertEquals("50.00", valued["consumptions"].single()["value"].stringValue())
        assertEquals("10.00", valued["consumptions"].single()["adjustment"].stringValue())
        assertEquals(2, get("$path/finished-receipts")["lost"].intValue())
        assertFalse(get("$base/$id/receipt-lines").isEmpty)
    }

    @Test fun fullyDamagedInternalLotLeavesPhysicalStockAndLegacyKitReceiptsIntact() {
        val intermediate = plate()
        val pieces = listOf(PieceLine(wheel, 1, listOf(RouteStep("Montagem"))))
        publish()
        val legacyId = UUID.randomUUID()
        val legacy = "$base/$legacyId"
        put(legacy, command(kits = 4))
        put("$legacy/release")
        finishRouting("$legacy")
        put("$legacy/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 3))
        // The pre-migration payload carries no output material on the order or its publication.
        assertTrue(get(legacy)["output"].isNull)
        get("/api/units/$plant/costs/internal-orders/$legacyId", 404)
        put("$legacy/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1, "lost" to 1), 400)
        val version = sheets.create(GroupId(group), product, Sheet(pieces, emptyList(), StockOutput(intermediate, unit)))
        sheets.publishIn(db, plant, GroupId(group), product, version, 1, Actor("teste", "Engenharia"))
        val invalid = Sheet(pieces, emptyList(), StockOutput(intermediate, item(Kind.UNIT, "Peso")))
        assertThrows(DomainError::class.java) { sheets.create(GroupId(group), product, invalid) }
        val id = UUID.randomUUID()
        val cost = "/api/units/$plant/costs/internal-orders/$id"
        put("$base/$id", command(kits = 3, version = 2))
        val token = UUID.randomUUID()
        val role = "receber-$token"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            token,
            group,
            System.getenv("OIDC_ISSUER"),
            token.toString(),
            "Conferente",
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into role_action values(?,'production.read'),(?,'production.receive'),(?,'production.close')", role, role, role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, token, role, plant)
        val receiver = user(token)
        get(cost, 403, receiver)
        put("$cost/estimate", mapOf("unitCost" to "2.50", "source" to "Engenharia"), 403, receiver)
        put("$cost/estimate", mapOf("unitCost" to "2.50", "source" to "Engenharia"))
        put("$base/$id/release")
        finishRouting("$base/$id")
        val receipt = "$base/$id/finished-receipts/${UUID.randomUUID()}"
        val damage = mapOf("quantity" to 0, "lost" to 3)
        assertEquals(3, put(receipt, damage, actor = receiver)["lost"].intValue())
        put(receipt, damage, actor = receiver)
        val closure = mapOf("reason" to "Avaria total", "totalCost" to "30")
        put("$base/$id/closure", closure, 403, receiver)
        put("$base/$id/closure", closure)
        val valued = get(cost)
        assertEquals("30.00", valued["lossValue"].stringValue())
        assertTrue(valued["finalUnitCost"].isNull)
        assertEquals("0.00", valued["remainingValue"].stringValue())
        balances(intermediate, "0", "0", "0")
        assertEquals(3, get("$legacy/finished-receipts")["received"].intValue())
    }

    @Test fun internalLotsRetainTheirPhysicalOriginAndTheStockedUnitStaysFixed(events: ApplicationEvents) {
        val material = plate()
        val opening = UUID.randomUUID()
        put("${stock(material)}/opening/$opening", mapOf("quantity" to "5", "unitId" to unit))
        publish(material to "1")
        fun consume(amount: Int) {
            val consumer = "$base/${UUID.randomUUID()}"
            put(consumer, command(kits = amount))
            put("$consumer/release")
            put("$consumer/reports/${UUID.randomUUID()}", work(quantity = 1, material = material, used = amount.toString()))
        }
        consume(5)
        val producer = item(Kind.PRODUCT, "Placas intermediárias")
        val pieces = listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte"))))
        fun version(stockUnit: UUID) =
            sheets.create(GroupId(group), producer, Sheet(pieces, emptyList(), StockOutput(material, stockUnit))).let {
                sheets.publishIn(db, plant, GroupId(group), producer, it, it.revision, Actor("teste", "Engenharia"))
            }
        fun order(revision: Int): String {
            val id = UUID.randomUUID()
            val path = "$base/$id"
            put(path, mapOf("productId" to producer, "quantity" to 10, "version" to revision))
            val estimate = "/api/units/$plant/costs/internal-orders/$id/estimate"
            val body = mapOf("unitCost" to "0.03", "source" to "Ensaio")
            put("$path/release")
            val refused = put("$path/closure", mapOf("reason" to "Sem estimativa", "totalCost" to "0"), 409)
            assertEquals("Registre a estimativa antes de encerrar esta OS.", refused["error"].stringValue())
            put(estimate, body)
            finishRouting(path)
            return path
        }
        val revision = version(unit)
        val first = order(revision)
        val second = order(revision)

        // Correção auditada da estimativa (auditoria 2.6): com motivo, só com a OS aberta e depois de estimada.
        fun correction(path: String) = "/api/units/$plant/costs/internal-orders/${path.substringAfterLast('/')}/estimate/correction"
        val fixed = mapOf("unitCost" to "0.05", "source" to "Ensaio refeito", "reason" to "Digitei 0,03")
        put(correction(first), fixed + ("reason" to " "), 400)
        put(correction(first), fixed + ("unitCost" to "2000000000"), 400)
        // Quem encerra OS mas não é administrador não corrige a estimativa (C6).
        val closer = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            closer,
            group,
            System.getenv("OIDC_ISSUER"),
            closer.toString(),
            "Encarregada",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, closer)
        for (key in listOf("orders.open", "orders.close", "orders.data.costs", "costs.open")) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, closer, key)
        }
        put(correction(first), fixed, 403, user(closer))
        put(correction(first), fixed)
        val audited = db.queryForList(
            "select target,reason from access_audit where action='costs.estimate.correct' and target like ?",
            "%/${first.substringAfterLast('/')}/%",
        )
        // A1-46: o alvo diz a OS pelo número, antes da troca de valores.
        val number = get(first)["number"].longValue()
        assertEquals(
            listOf("OS $number/0.03->0.05" to "Digitei 0,03"),
            audited.map {
                it["target"].toString().split('/').takeLast(2).joinToString("/") to it["reason"]
            },
        )
        val unestimated = "$base/${UUID.randomUUID()}"
        put(unestimated, mapOf("productId" to producer, "quantity" to 10, "version" to revision))
        put(correction(unestimated), fixed, 409)
        fun receive(path: String, n: Int, status: Int = 200) =
            put("$path/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to n), status)
        receive(first, 6)
        receive(second, 4)
        put("${stock(material)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to opening), 409)
        consume(8)
        put("$second/closure", mapOf("reason" to "Custo real", "totalCost" to "3.33"))
        put(correction(second), fixed, 409)
        // Uma estimativa por OS e a correção efetiva; recusas não publicam.
        val estimated = listOf(first, second, first).map { UUID.fromString(it.substringAfterLast('/')) }
        assertEquals(estimated, events.stream(InternalCostEstimated::class.java).map { it.orderId }.toList())
        val valuation = get("/api/units/$plant/costs/internal-orders/" + second.substringAfterLast('/'))
        assertEquals("1.67", valuation["consumptions"].single()["value"].stringValue())
        assertEquals("1.66", valuation["remainingValue"].stringValue())
        balances(material, "2", "0", "2")
        val otherUnit = item(Kind.UNIT, "Par")
        val saved = catalog.get(GroupId(group), material, Kind.MATERIAL)
        val refused = assertThrows<DomainError.Conflict> {
            catalog.edit(GroupId(group), Kind.MATERIAL, saved.value.copy(unitId = otherUnit), material)
        }
        assertTrue(refused.message.orEmpty().contains("cadastre um material novo"))
        catalog.edit(GroupId(group), Kind.MATERIAL, saved.value.copy(name = "Placa renomeada"), material)
        assertEquals(2, get("$second/finished-receipts")["stock"].intValue())
    }

    /** A versão publicada guarda a unidade do intermediário; se a conta abriu depois com outra, a entrada é recusada. */
    @Test fun internalReceiptRefusesAStockAccountOpenedInAnotherUnit() {
        val material = plate()
        val producer = item(Kind.PRODUCT, "Placas cortadas")
        val sheet = Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList(), StockOutput(material, unit))
        val draft = sheets.create(GroupId(group), producer, sheet)
        val revision = sheets.publishIn(db, plant, GroupId(group), producer, draft, draft.revision, Actor("teste", "Engenharia"))
        val pair = item(Kind.UNIT, "Par")
        // Dado anterior à trava do cadastro: a unidade já tinha sido trocada depois da publicação.
        db.update("update item set unit_id=? where id=?", pair, material)
        put("${stock(material)}/opening/${UUID.randomUUID()}", mapOf("quantity" to "1", "unitId" to pair))
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, mapOf("productId" to producer, "quantity" to 2, "version" to revision))
        put("/api/units/$plant/costs/internal-orders/$id/estimate", mapOf("unitCost" to "1.00", "source" to "Ensaio"))
        put("$path/release")
        finishRouting(path)
        val refused = put("$path/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 2), 409)
        assertEquals("A unidade de estoque difere da unidade da ficha publicada.", refused["error"].stringValue())
    }

    /** Etapas 4: a OS gravada com o roteiro em texto (formato antigo) continua apontando e aparecendo nas leituras. */
    @Test fun ordersCreatedWithTextStepsStillReportAndShowTheirStages() {
        publish()
        val order = UUID.randomUUID()
        val path = "$base/$order"
        put(path, command(kits = 10))
        val part = db.queryForObject(
            "select json_unquote(json_extract(pieces,'$[0].partId')) from production_order where id=?",
            String::class.java,
            order,
        )
        db.update(
            "update production_order set pieces=?,product_steps=null where id=?",
            """[{"name":"Roda","perKit":4,"steps":["Corte","Montagem"],"partId":"$part"}]""",
            order,
        )
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 3))
        assertEquals("Corte", get("$base/reports").values().single()["stage"].stringValue())
        assertEquals(
            listOf("Corte", "Montagem"),
            get("$base/kanban").single()["pieces"][0]["steps"].values().map {
                it["name"].stringValue()
            },
        )
        val shift = get("/api/units/$plant/dashboard?$ANY_YEAR").single { it["kind"].stringValue() == "stage" }
        assertTrue(shift["label"].stringValue().endsWith("Roda · Corte"), shift["label"].stringValue())
    }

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

    /** Etapas 4: o apontamento do roteiro do produto (peça de índice `pieces.size`) mostra o nome da etapa no histórico. */
    @Test fun reportHistoryNamesProductSteps() {
        val sheet = Sheet(
            listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))),
            emptyList(),
            productSteps = listOf(RouteStep("Embalagem")),
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        // O apontamento do produto só chega pelo roteiro na Etapa 5; aqui a linha entra direto, como o banco a guardará.
        db.update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,lost,actor_name,
            actor_issuer,actor_subject,occurred_at) values(?,?,?,1,0,2,0,'Direção de teste',?,?,utc_timestamp(6))""",
            plant,
            order,
            UUID.randomUUID(),
            System.getenv("OIDC_ISSUER"),
            account.toString(),
        )
        val entry = get("$base/reports").values().single()
        assertEquals("Embalagem", entry["stage"].stringValue())
        assertEquals("Carrinho de madeira", entry["piece"].stringValue())
        val shift = get("/api/units/$plant/dashboard?$ANY_YEAR").single { it["kind"].stringValue() == "stage" }
        assertTrue(shift["label"].stringValue().endsWith("Embalagem"), shift["label"].stringValue())
    }

    /** Operador com as [keys] só no [sector] da fábrica. */
    private fun sectorOperator(sector: String, vararg keys: String) = operator(*keys.map { it to sector }.toTypedArray())

    /** Conta gerenciada com as [rules] (chave → setor) liberadas. */
    private fun operator(vararg rules: Pair<String, String>): RequestPostProcessor {
        val member = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            System.getenv("OIDC_ISSUER"),
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        for ((key, sector) in rules) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
                plant,
                member,
                key,
                sector,
            )
        }
        return user(member)
    }

    /** Etapas 6: o setor gravado na etapa decide quem vê e aponta, mesmo com um nome de etapa diferente do setor. */
    @Test fun sectorTeamReportsStepsNamedDifferentlyFromTheSector() {
        db.update("insert into sector(plant_id,id,name) values(?,'usinagem','Usinagem'),(?,'montagem','Montagem')", plant, plant)
        val steps = listOf(RouteStep("Furação", "usinagem"), RouteStep("Fresa", "usinagem"), RouteStep("Montagem"))
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, steps)), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        val operator = sectorOperator("usinagem", "board.open", "board.report", "dashboard.open")
        val board = get("$base/kanban", actor = operator).single()
        assertEquals(listOf("Furação", "Fresa"), board["pieces"][0]["steps"].values().map { it["name"].stringValue() })
        put("$path/reports/${UUID.randomUUID()}", work(0, 0, 4), actor = operator)
        put("$path/reports/${UUID.randomUUID()}", work(0, 1, 3), actor = operator)
        put("$path/reports/${UUID.randomUUID()}", work(0, 2, 1), 403, operator)
        val stages = get("/api/units/$plant/dashboard/current/stages", actor = operator)["rows"].values()
        assertEquals(listOf("Furação", "Fresa"), stages.map { it["stage"].stringValue() })
        assertEquals(listOf("usinagem"), stages.flatMap { it["cards"].values() }.map { it["sectorId"].stringValue() }.distinct())
    }

    /** Etapas 6: o roteiro do produto é apontado pelo setor dele, e a fábrica recebe só os kits que a Embalagem terminou. */
    @Test fun productRouteIsReportedByItsSectorAndBoundsTheKitsReceived() {
        db.update("insert into sector(plant_id,id,name) values(?,'acabamento','Acabamento')", plant)
        val sheet = Sheet(
            listOf(PieceLine(wheel, 4, listOf(RouteStep("Corte")))),
            emptyList(),
            productSteps = listOf(RouteStep("Limpeza", "acabamento"), RouteStep("Embalagem", "acabamento")),
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        finishRouting(path)
        val packer = sectorOperator("acabamento", "board.open", "board.report")
        val board = get("$base/kanban", actor = packer).single()["pieces"].values()
        assertEquals(listOf(true), board.map { it["product"].booleanValue() })
        assertEquals(listOf("Limpeza", "Embalagem"), board.single()["steps"].values().map { it["name"].stringValue() })
        put("$path/reports/${UUID.randomUUID()}", work(0, 0, 1), 403, packer)
        put("$path/reports/${UUID.randomUUID()}", work(1, 0, 10), actor = packer)
        val packed = put("$path/reports/${UUID.randomUUID()}", work(1, 1, 6), actor = packer)
        assertEquals("6", packed["pieces"].values().single()["steps"][1]["completed"].stringValue())
        val receipts = "$path/finished-receipts"
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 7), 409)
        assertEquals(6, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 6))["received"].intValue())
    }

    /** Etapas 10: quem só aponta o setor de uma etapa da peça não aponta o roteiro do produto, de outro setor. */
    @Test fun pieceSectorOperatorCannotReportTheProductRoute() {
        db.update("insert into sector(plant_id,id,name) values(?,'corte','Corte'),(?,'acabamento','Acabamento')", plant, plant)
        val pieces = listOf(PieceLine(wheel, 4, listOf(RouteStep("Corte", "corte"))))
        val sheet = Sheet(pieces, emptyList(), productSteps = listOf(RouteStep("Embalagem", "acabamento")))
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        val path = "$base/${UUID.randomUUID()}"
        put(path, command(kits = 10))
        put("$path/release")
        finishRouting(path)
        val cutter = sectorOperator("corte", "board.open", "board.report")
        put("$path/reports/${UUID.randomUUID()}", work(pieces.size, 0, 1), 403, cutter)
        val packer = sectorOperator("acabamento", "board.open", "board.report")
        put("$path/reports/${UUID.randomUUID()}", work(pieces.size, 0, 1), actor = packer)
    }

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

    @Test fun cuttingTheVillageConsumesTwelveWhitePlatesOnce() {
        val village = item(Kind.PRODUCT, "Vila Natalina 1 - Vermelha (Montagem Interna)")
        val house = item(Kind.PART, "Casinha Branca")
        val white = item(Kind.MATERIAL, "Placa MDF 2,5mm UF Branca", category, unit)
        val sheet = Sheet(
            listOf(PieceLine(house, 2, listOf(RouteStep("Corte Laser"), RouteStep("Limpeza"), RouteStep("Emb. Parcial")))),
            listOf(MaterialLine(white, unit, "0.20".toBigDecimal())),
        )
        val draft = sheets.create(GroupId(group), village, sheet)
        sheets.publishIn(db, plant, GroupId(group), village, draft, draft.revision, Actor("teste", "Engenharia"))
        open(white)
        val path = "$base/${UUID.randomUUID()}"
        put(path, mapOf("productId" to village, "version" to 1, "quantity" to 150))
        put("$path/release")
        balances(white, "100", "30", "70")
        val url = "$path/reports/${UUID.randomUUID()}"
        val cut = mapOf(
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 60,
            "consumption" to mapOf("materialId" to white, "quantity" to "12"),
            TOOK,
        )
        val execution = put(url, cut)
        balances(white, "88", "18", "70")
        assertEquals(execution, put(url, cut))
        balances(white, "88", "18", "70")
        assertEquals(1, execution["reports"].size())
        assertEquals("60", execution["pieces"][0]["steps"][1]["available"].stringValue())
        assertEquals("18", execution["materials"][0]["remaining"].stringValue())
        assertEquals(execution, get("$path/execution"))
        assertEquals(execution, get("$base/kanban").single())
        assertEquals("Direção de teste", execution["reports"][0]["actor"].stringValue())
        val logged = db.queryForMap("select actor_subject,actor_issuer from production_stage_report where plant_id=?", plant)
        assertEquals(account.toString(), logged["actor_subject"])
        assertEquals(System.getenv("OIDC_ISSUER"), logged["actor_issuer"])
    }

    @Test fun checkingThirtyVillageKitsReceivesThemOnceAndKeepsOrderOpen() {
        val village = item(Kind.PRODUCT, "Vila Natalina")
        val draft = sheets.create(GroupId(group), village, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Montagem")))), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), village, draft, draft.revision, Actor("teste", "Engenharia"))
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to village, "version" to 1, "quantity" to 150))
        val receipts = "$order/finished-receipts"
        val first = "$receipts/${UUID.randomUUID()}"
        val thirty = mapOf("quantity" to 30)
        put(first, thirty, 409)
        put("$order/release")
        finishRouting("$order")
        val result = put(first, thirty)
        assertEquals(30, result["received"].intValue())
        assertEquals(120, result["remaining"].intValue())
        assertEquals(30, result["stock"].intValue())
        assertEquals(result, put(first, thirty))
        put(first, mapOf("quantity" to 31), 409)
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 121), 409)
        assertEquals(result, get(receipts))
        assertEquals("released", get(order)["status"].stringValue())
        assertEquals(150, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 120))["stock"].intValue())
    }

    @Test fun saleReducesOnlyFinishedStockAndReplayIsSafe(events: ApplicationEvents) {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command())
        put("$order/release")
        finishRouting("$order")
        val receipts = "$order/finished-receipts"
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val url = "/api/units/$plant/sales/${UUID.randomUUID()}"
        val sale = mapOf(
            "productId" to product,
            "quantity" to 10,
            "unitPrice" to "12.50",
            "channel" to "Loja física",
            "channelId" to channel,
            "date" to "2026-11-27",
        )
        assertEquals("125.00", put(url, sale)["total"].stringValue())
        put(url, sale)
        put(url, sale + ("quantity" to 9), 409)
        put("/api/units/$plant/sales/${UUID.randomUUID()}", sale + ("quantity" to 21), 409)
        assertEquals(20, get(receipts)["stock"].intValue())
        assertEquals(30, get(receipts)["received"].intValue())
        assertEquals(90, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 70))["stock"].intValue())
        assertEquals(1, get("/api/units/$plant/sales")["items"].size())
        assertEquals(listOf(10), events.stream(SaleConfirmed::class.java).map { it.quantity }.toList())
    }

    @Test fun reconcilesShortageAndClosesUnusedReservation() {
        val material = plate()
        publish(material to "0.30")
        open(material)
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command())
        put("$order/release")
        put("$order/reports/${UUID.randomUUID()}", work(quantity = 1, material = material, used = "12"))
        finishRouting("$order", reported = 1)
        val receipts = "$order/finished-receipts"
        val original = UUID.randomUUID()
        put("$receipts/$original", mapOf("quantity" to 30))
        val committedSale = "/api/units/$plant/sales/${UUID.randomUUID()}"
        put(
            committedSale,
            mapOf(
                "date" to "2026-11-27",
                "productId" to product,
                "quantity" to 29,
                "unitPrice" to "10",
                "channel" to "Loja",
                "channelId" to channel,
            ),
        )
        val adjustment = "$order/corrections/${UUID.randomUUID()}"
        val input = mapOf("receiptId" to original, "revision" to 0, "counted" to 28, "reason" to "Recontagem física")
        val pending = put(adjustment, input)
        assertEquals("pending", pending["state"].stringValue())
        // A2-27: a divergência diz a OS, o produto e quantos kits ainda faltam no saldo, e a recusa de conciliar também.
        assertEquals(listOf("1", "1"), listOf(pending["missing"].asText(), get(receipts)["missing"].asText()))
        val listed = get("$base/corrections?order=$id&state=pending")["items"].single()
        val named = listOf(listed["orderNumber"].asText(), listed["productName"].asText())
        assertEquals(listOf(get(order)["number"].asText(), "Carrinho de madeira"), named)
        assertEquals(0, get(receipts)["stock"].intValue())
        put("$committedSale/dispatches/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 29), 409)
        assertEquals(
            "Para conciliar, o saldo do produto precisa cobrir 2 unidades e cobre 1: falta 1 unidade.",
            put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"), 409)["error"].stringValue(),
        )
        assertEquals("0", put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))["missing"].asText())
        put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"))
        assertTrue(get(receipts)["missing"].isNull)
        put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"))
        assertEquals(29, get(receipts)["received"].intValue())
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        balances(material, "88", "0", "88")
        assertEquals("closed", get(order)["status"].stringValue())
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$order/reports/${UUID.randomUUID()}", work(), 409)
    }

    @Test fun purchasesRemainLinkedToPhysicalReceiptsAndReversals(events: ApplicationEvents) {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val row = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "100.00",
            "date" to "2026-11-27",
            "supplier" to "Madeireira",
        )
        val first = "$path/${UUID.randomUUID()}"
        put(first, row)
        put(first, row)
        val second = "$path/${UUID.randomUUID()}"
        put(second, row + ("amount" to "140.00"))
        balances(material, "20", "0", "20")
        val summary = get("$path/summary?materialId=$material")
        assertEquals("12.00", summary["average"].stringValue())
        assertEquals("14.00", summary["last"].stringValue())
        put("$second/reversal")
        put("$second/reversal")
        balances(material, "10", "0", "10")
        assertEquals(1, get(path)["items"].count { it["reversed"].booleanValue() })
        // Auditoria de UI: o histórico filtra as que valem ou as estornadas, junto do fornecedor e do cursor.
        fun found(query: String) = get("$path?$query")["items"].values().map { "$path/${it["id"].stringValue()}" }
        assertEquals(setOf(first, second), found("supplier=madeireira").toSet())
        assertEquals(listOf(first), found("state=valid"))
        assertEquals(listOf(second), found("state=reversed&supplier=madeireira"))
        assertEquals(listOf(second), found("state=reversed&after=2026-11-28~2000-01-01T00:00~${UUID.randomUUID()}"))
        assertTrue(found("state=reversed&supplier=outra").isEmpty())
        assertEquals("Situação da compra inválida.", get("$path?state=all", 400)["error"].stringValue())
        assertEquals("10.00", get("$path/summary?materialId=$material")["average"].stringValue())
        assertEquals(2, events.stream(PurchaseRecorded::class.java).count())
        assertEquals(1, events.stream(PurchaseReversed::class.java).count())
        // Terceiro dia, T1-15: o estorno da compra sai numa linha só no histórico, a da compra; o movimento que ela desfaz no
        // Estoque não ganha outra.
        val unitCode = get("/api/units/$plant/stock/materials/$material")["unitCode"].stringValue()
        assertTrue(
            db.queryForList("select reason from access_audit where action='stock.reverse' and target like ?", "$plant/$material/%")
                .isEmpty(),
        )
        // Dia na fábrica, R1-10: o estorno da compra diz o material no alvo e a quantidade com a unidade no motivo; T1-15: e a
        // data e o valor da compra estornada.
        val reversed = "$plant/${second.substringAfterLast('/')}"
        assertEquals(
            listOf("$reversed/Placa de MDF" to "10 $unitCode de Madeireira, compra de 2026-11-27: 140.00"),
            db.queryForList("select target,reason from access_audit where action='purchasing.reverse' and target like ?", "$reversed/%")
                .map { it["target"] to it["reason"] },
        )
        // O material desativado depois da compra sai do alvo; a compra e o motivo continuam no histórico.
        db.update("update item set active=false where id=?", material)
        put("$first/reversal")
        val inactive = "$plant/${first.substringAfterLast('/')}"
        assertEquals(
            listOf("$inactive/" to "10 $unitCode de Madeireira, compra de 2026-11-27: 100.00"),
            db.queryForList("select target,reason from access_audit where action='purchasing.reverse' and target like ?", "$inactive/%")
                .map { it["target"] to it["reason"] },
        )
    }

    /**
     * Quantidade da compra em texto decimal positivo com até duas casas (ADR 0016); negativo e zero recebem a mesma mensagem
     * (F0-B1).
     */
    @Test fun purchaseQuantityIsAPositiveDecimalWithUpToTwoPlaces() {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val row = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "amount" to "10.00",
            "date" to "2026-11-27",
            "supplier" to "Madeireira",
        )
        for ((quantity, error) in listOf(
            "1.125" to "Informe no máximo 2 casas decimais.",
            "1.1234567" to "Informe no máximo 2 casas decimais.",
            "1,5" to "Informe uma quantidade com até duas casas decimais.",
            "0" to "Informe uma quantidade positiva.",
            "-1" to "Informe uma quantidade positiva.",
            "-1.125" to "Informe uma quantidade positiva.",
        )) {
            assertEquals(error, put("$path/${UUID.randomUUID()}", row + ("quantity" to quantity), 400)["error"].stringValue(), quantity)
        }
        put("$path/${UUID.randomUUID()}", row + ("quantity" to 1), 400)
        put("$path/${UUID.randomUUID()}", row + ("quantity" to "1.12"))
        balances(material, "1.12", "0", "1.12")
    }

    /**
     * Dia na fábrica, A1-23: no extrato do Estoque, a entrada da compra diz a compra, o fornecedor e a data da compra, e só se
     * estorna em Compras, que desfaz a compra junto; a entrada manual continua estornável no Estoque.
     */
    @Test fun aPurchaseEntryNamesItsPurchaseInTheStockAndIsReversedOnlyInPurchasing() {
        val material = plate()
        val path = "/api/units/$plant/purchases/${UUID.randomUUID()}"
        val purchase = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "20",
            "amount" to "248.00",
            "date" to "2026-11-26",
            "supplier" to "Ferragens Silva",
        )
        val id = put(path, purchase)["id"].stringValue()
        val manual = UUID.randomUUID()
        put("${stock(material)}/receipts/$manual", mapOf("quantity" to "5", "unitId" to unit))
        val movements = get(stock(material))["movements"].values()
        val bought = movements.single { !it["purchase"].isNull }
        assertEquals(
            listOf(id, "Ferragens Silva", "2026-11-26"),
            listOf("id", "supplier", "date").map {
                bought["purchase"][it].stringValue()
            },
        )
        assertTrue(movements.single { it["requestId"].stringValue() == manual.toString() }["purchase"].isNull)
        val refused = put("${stock(material)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to bought["requestId"].stringValue()), 409)
        assertEquals("Esta entrada veio de uma compra: estorne a compra em Compras.", refused["error"].stringValue())
        put("${stock(material)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to manual.toString()))
        assertTrue(put("$path/reversal")["reversed"].booleanValue())
        balances(material, "0", "0", "0")
        // Revalidação da V12 e R1-10: o estorno feito no Estoque cita o material e a quantidade com a unidade; o da compra fica
        // só na linha da compra (Terceiro dia, T1-15).
        val unitCode = get(stock(material))["unitCode"].stringValue()
        assertEquals(
            listOf("Estorno do movimento de Placa de MDF: -5.000000 $unitCode"),
            db.queryForList(
                "select reason from access_audit where action='stock.reverse' and target like ?",
                String::class.java,
                "$plant/$material/%",
            ),
        )
        // Dia na fábrica, R1-04: o estorno da compra traz a compra da entrada que desfaz, para a origem dizer a compra.
        val undone = bought["requestId"].stringValue()
        val reversal = get(stock(material))["movements"].values().single { it["sourceId"].stringValue() == undone }
        assertEquals(listOf(id, "Ferragens Silva"), listOf("id", "supplier").map { reversal["sourcePurchase"][it].stringValue() })
        assertTrue(reversal["purchase"].isNull)
    }

    /** Caracterização (0.6): o estorno da compra não deixa o disponível do material negativo; a compra segue ativa. */
    @Test fun purchaseReversalCannotTakeStockAlreadyReservedForAnOrder() {
        val material = plate()
        publish(material to "0.30")
        val path = "/api/units/$plant/purchases"
        val purchase = "$path/${UUID.randomUUID()}"
        put(
            purchase,
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "10",
                "amount" to "100.00",
                "date" to "2026-11-27",
                "supplier" to "Madeireira",
            ),
        )
        val order = "$base/${UUID.randomUUID()}"
        put(order, command(kits = 10))
        put("$order/release")
        // Dia na fábrica, A1-25: a recusa diz o que está reservado, para qual OS, e o disponível.
        val code = get("/api/units/$plant/stock/materials/$material")["unitCode"].stringValue()
        val number = "OS-" + get(order)["number"].longValue().toString().padStart(4, '0')
        assertEquals(
            "Não dá para estornar 10 $code: 3 $code estão reservadas para a $number (disponível: 7 $code).",
            put("$purchase/reversal", status = 409)["error"].stringValue(),
        )
        balances(material, "10", "3", "7")
        assertFalse(get(path)["items"].single()["reversed"].booleanValue())
    }

    /** Caracterização (0.6): a busca de fornecedor do histórico aceita até 100 caracteres. */
    @Test fun purchaseHistorySearchesSuppliersWithUpTo100Characters() {
        val path = "/api/units/$plant/purchases"
        assertTrue(get("$path?supplier=${"x".repeat(100)}")["items"].isEmpty)
        assertEquals("Busque com até 100 caracteres.", get("$path?supplier=${"x".repeat(101)}", 400)["error"].stringValue())
    }

    /** OS de kits com 30 conferidos, 29 vendidos e uma recontagem para 28 retida por falta de saldo. */
    private fun pendingRecount(): Triple<UUID, UUID, String> {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        repeat(2) { put(order, command()) }
        put("$order/release")
        finishRouting(order)
        val receipt = UUID.randomUUID()
        repeat(2) { put("$order/finished-receipts/$receipt", mapOf("quantity" to 30)) }
        put(
            "/api/units/$plant/sales/${UUID.randomUUID()}",
            saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 29, "unitPrice" to "10", "channel" to "Loja"),
        )
        val correction = "$order/corrections/${UUID.randomUUID()}"
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 28, "reason" to "Recontagem física")
        repeat(2) { assertEquals("pending", put(correction, recount)["state"].stringValue()) }
        return Triple(id, receipt, correction)
    }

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

    /** Caracterização (0.6): venda e expedição de kits respeitam o saldo de acabados e a recontagem retida. */
    @Test fun finishedStockRefusesSalesAndDispatchesBeyondTheBalance() {
        pendingRecount()
        val sales = "/api/units/$plant/sales"
        val sale = saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 1, "unitPrice" to "10", "channel" to "Loja")
        assertEquals("Saldo de acabados insuficiente.", put("$sales/${UUID.randomUUID()}", sale, 409)["error"].stringValue())
        val committed = get(sales)["items"].single()["id"].stringValue()
        assertEquals(
            "Saldo físico comprometido pela recontagem.",
            put("$sales/$committed/dispatches/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 29), 409)["error"]
                .stringValue(),
        )
    }

    /** Volta ao 10/10, 3.7: a lista de vendas lê o saldo de todos os produtos numa consulta; quem nunca teve kit mostra zero. */
    @Test fun salesListEveryProductBalanceInOneRead() {
        val products = (1..3).map { item(Kind.PRODUCT, "Kit $it") }
        products.take(2).forEachIndexed { index, id ->
            put("/api/units/$plant/sales/products/$id/opening/${UUID.randomUUID()}", mapOf("quantity" to index + 4))
        }
        val listed = get("/api/units/$plant/sales/products").associate {
            it["productId"].stringValue() to
                it["balance"]["available"].intValue()
        }
        assertEquals(listOf(4, 5, 0), products.map { listed[it.toString()] })
    }

    /** Caracterização (0.6): a OS de kits não aceita conferência de zero kits. */
    @Test fun kitReceiptNeedsAtLeastOneKit() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command(kits = 10))
        put("$order/release")
        assertEquals(
            "Informe um número inteiro a partir de 1.",
            put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 0), 400)["error"].stringValue(),
        )
    }

    /** Volta ao 10/10, 3.9: a lista de envios lê as OS da página de uma vez. */
    @Test fun outsourcingListReadsThePageOrdersAtOnce() {
        publish()
        val ids = (1..3).map {
            UUID.randomUUID().also { id ->
                put("$base/$id", command())
                put("$base/$id/release")
            }
        }
        val lots = ids.map { id ->
            "/api/units/$plant/outsourcing/${UUID.randomUUID()}".also { lot ->
                put(
                    lot,
                    mapOf(
                        "orderId" to id,
                        "pieceIndex" to 0,
                        "stepIndex" to 0,
                        "quantity" to 10,
                        "date" to "2026-11-27",
                        "partner" to "Pintura",
                        "unitPrice" to "2.00",
                    ),
                )
            }
        }
        val listed = get("/api/units/$plant/outsourcing")["items"].toList()
        assertEquals(
            ids.associate { it.toString() to get("$base/$it")["number"].longValue() },
            listed.associate { it["orderId"].stringValue() to it["number"].longValue() },
        )
        put("${lots[1]}/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 4, "lost" to 0, "note" to "Parcial"))
        assertEquals(listOf("390", "4", "0", "6"), stepsOf("$base/${ids[1]}")[0].counts())
    }

    /**
     * R1-07: o terceiro faz uma etapa da peça. As peças mandadas saem do disponível da etapa e as devolvidas contam como
     * concluídas nela (seguem no roteiro); nada entra no estoque de peças, e o lote guarda o serviço.
     */
    @Test fun returnsToSupplierLedgerLeaveFortyPiecesOutstanding(events: ApplicationEvents) {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        val path = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 1,
            "quantity" to 100,
            "date" to "2026-11-27",
            "partner" to "Pintura",
            "unitPrice" to "2.00",
        )
        val choice = get("/api/units/$plant/outsourcing/orders").single()
        assertEquals(id.toString(), choice["id"].stringValue())
        assertEquals(listOf("Corte", "Montagem"), choice["pieces"][0]["steps"].values().map { it.stringValue() })
        // Só vai ao terceiro o que espera na etapa: nada chegou ainda à Montagem.
        val early = put(path, dispatch, 409)["error"].stringValue()
        assertEquals("Nenhuma peça espera na etapa Montagem desta OS.", early)
        put("$base/$id/reports/${UUID.randomUUID()}", work(0, 0, 400))
        val sent = put(path, dispatch)
        assertEquals("Roda · Montagem", sent["piece"].stringValue())
        put(path, dispatch)
        assertEquals(listOf("300", "0", "0", "100"), stepsOf("$base/$id")[1].counts())
        val first = "$path/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 60, "lost" to 0, "note" to "Entrega parcial")
        assertEquals(40, put(first, body)["withPartner"].intValue())
        assertEquals(40, put(first, body)["withPartner"].intValue())
        assertEquals(listOf("300", "60", "0", "40"), stepsOf("$base/$id")[1].counts())
        val openService = get("/api/units/$plant/dashboard/current/outsourcing")["rows"].single()
        assertEquals("peça", openService["unit"].stringValue())
        assertEquals(40, openService["pending"].intValue())
        assertTrue(openService["lots"].single()["lotNumber"].longValue() > 0)
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
        put("$path/returns/${UUID.randomUUID()}", body, 409)
        val partial = put("$path/returns/${UUID.randomUUID()}", body + mapOf("returned" to 35, "lost" to 5))
        assertEquals(0, partial["withPartner"].intValue())
        assertEquals(5, partial["pending"].intValue())
        assertEquals(listOf("300", "95", "5", "0"), stepsOf("$base/$id")[1].counts())
        val replacement = "$path/supplements/${UUID.randomUUID()}"
        val supply = mapOf("date" to "2026-11-28", "quantity" to 5, "note" to "Complemento")
        put(replacement, supply + ("quantity" to 6), 409)
        put(replacement, supply + ("date" to "2026-11-26"), 409)
        put(replacement, supply)
        put(replacement, supply + ("quantity" to 1), 409)
        // A reposição sai da fila da etapa: as 5 peças vão ao terceiro e voltam concluídas.
        assertEquals(listOf("295", "95", "5", "5"), stepsOf("$base/$id")[1].counts())
        val final = put("$path/returns/${UUID.randomUUID()}", body + mapOf("date" to "2026-11-28", "returned" to 5))
        assertEquals(0, final["pending"].intValue())
        assertEquals("2026-11-28", final["releasedOn"].stringValue())
        assertEquals(listOf("295", "100", "5", "0"), stepsOf("$base/$id")[1].counts())
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
        // Fatos só quando grava: repetições e recusas não publicam.
        assertEquals(listOf(100), events.stream(LotDispatched::class.java).map { it.quantity }.toList())
        assertEquals(listOf(60 to 0, 35 to 5, 5 to 0), events.stream(LotReturned::class.java).map { it.returned to it.lost }.toList())
        assertEquals(listOf(5), events.stream(LotSupplemented::class.java).map { it.quantity }.toList())
    }

    /**
     * R1-07, o roteiro do achado: 5 kits (20 rodas) cortados; 4 vão ao terceiro na Montagem e saem do disponível dela (o
     * Kanban diz quantas estão com ele); com peças no terceiro a OS não encerra e o Corte não se estorna; a reposição sai da
     * fila da etapa, e a Montagem termina com 19 concluídas e 1 perdida, nunca acima do lote.
     */
    @Test fun thePartnerDoesOneStepOfThePieceAndTheOrderNeverGoesAboveTheLot() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command(kits = 5))
        put("$order/release")
        val cut = UUID.randomUUID()
        put("$order/reports/$cut", work(0, 0, 20))
        val root = "/api/units/$plant/outsourcing"
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 1,
            "quantity" to 21,
            "date" to "2026-11-27",
            "partner" to "Pintura",
            "unitPrice" to "1.00",
        )
        val over = put("$root/${UUID.randomUUID()}", dispatch, 409)["error"].stringValue()
        assertEquals("Quantidade acima do que espera na etapa Montagem desta OS: até 20 peças.", over)
        val lot = "$root/${UUID.randomUUID()}"
        put(lot, dispatch + ("quantity" to 4))
        val board = get("$base/kanban").single { it["orderId"].stringValue() == id.toString() }
        assertEquals(listOf("16", "0", "0", "4"), board["pieces"][0]["steps"][1].counts())
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 17), 409)
        put("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut), 409)
        val closure = mapOf("reason" to "Lote encerrado")
        assertEquals("Há peças desta OS com terceiros.", put("$order/closure", closure, 409)["error"].stringValue())
        put("$lot/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 2, "lost" to 1, "note" to "Parcial"))
        put("$lot/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "quantity" to 1, "note" to "Reposição"))
        put("$lot/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "returned" to 2, "lost" to 0, "note" to "Final"))
        assertEquals(listOf("15", "4", "1", "0"), stepsOf(order)[1].counts())
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 16), 409)
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 15))
        assertEquals(listOf("0", "19", "1", "0"), stepsOf(order)[1].counts())
        assertEquals("closed", put("$order/closure", closure)["status"].stringValue())
    }

    @Test fun currentDashboardExplainsStagesAndFortnightSuggestions() {
        val material = plate()
        val draft = sheets.create(
            GroupId(group),
            product,
            Sheet(
                listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte"), RouteStep("Pintura")))),
                listOf(MaterialLine(material, unit, "5.5".toBigDecimal())),
            ),
        )
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        open(material, "75")
        val order = UUID.randomUUID()
        put("$base/$order", command(10))
        put("$base/$order/release")
        put("$base/$order/reports/${UUID.randomUUID()}", work(quantity = 6, material = material, used = "25"))
        put("$base/$order/reports/${UUID.randomUUID()}", work(step = 1, quantity = 2))
        val current = "/api/units/$plant/dashboard/current"
        val fortnight = get("$current/fortnight")
        val materialRow = fortnight["materials"].single()
        assertEquals(material.toString(), materialRow["id"].stringValue())
        assertEquals(listOf("25", "20", "0", "0"), listOf("total", "free", "demand", "suggestion").map { materialRow[it].stringValue() })
        assertEquals("25", materialRow["daily"][14].stringValue())
        assertEquals("up", materialRow["trend"]["direction"].stringValue())
        assertTrue(materialRow["forecast"].isNull)
        assertEquals(fortnight["materials"], get("/api/units/$plant/planning/fortnight")["materials"])
        assertTrue(fortnight["products"].isEmpty)
        val stages = get("$current/stages")["rows"].toList()
        assertEquals(listOf("4", "4", "2"), stages.map { it["quantity"].stringValue() })
        assertEquals(listOf("Corte", "Pintura", null), stages.map { if (it["stage"].isNull) null else it["stage"].stringValue() })
        assertTrue(stages.all { it["cardCount"].intValue() == 1 && it["cards"].single()["orderId"].stringValue() == order.toString() })
        db.rewritingLedger("stock_movement") {
            db.update(
                "update stock_movement set occurred_at=date_sub(utc_timestamp(6),interval 16 day) where plant_id=? and kind='consumption'",
                plant,
            )
        }
        assertTrue(get("$current/fortnight")["materials"].isEmpty)
        val untouched = plate()
        open(untouched, "2")
        assertTrue(get("/api/units/$plant/planning/fortnight")["materials"].none { it["id"].stringValue() == untouched.toString() })

        val other = "other-$plant"
        db.update("insert into plant(id,group_id,name) values(?,?,?)", other, group, other)
        assertTrue(get(current.replace(plant, other) + "/stages")["rows"].isEmpty)
        val viewer = UUID.randomUUID()
        val role = "stage-$viewer"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            viewer,
            group,
            System.getenv("OIDC_ISSUER"),
            viewer.toString(),
            role,
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into role_action values(?,'dashboard.read'),(?,'production.read')", role, role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, viewer, role, plant)
        val session = user(viewer)
        get("$current/stages", actor = session)
        for (section in listOf("fortnight", "assembly", "outsourcing")) get("$current/$section", 403, session)
        get(current.replace(plant, other) + "/stages", 403, session)
        db.update("delete from role_action where role_id=? and action='production.read'", role)
        get("$current/stages", 403, session)
    }

    /**
     * Quinzena: a venda confirmada de hoje sobe a tendência do produto, e a sugestão desce pela ficha até a peça e a matéria-prima,
     * descontando o livre de cada nível. A venda cancelada e a de fora dos 15 dias não contam; a leitura pede Planejamento e Estoque.
     */
    @Test fun fortnightCascadesTheSalesTrendIntoTheSheets() {
        val material = plate()
        publish(material to "0.5")
        open(material, "1")
        put("/api/units/$plant/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 50))
        val planning = "/api/units/$plant/planning/fortnight"
        val today = LocalDate.parse(get(planning)["until"].stringValue())
        fun sell(quantity: Int, date: LocalDate) = "/api/units/$plant/sales/${UUID.randomUUID()}".also {
            put(
                it,
                saleOf(
                    "productId" to product,
                    "quantity" to quantity,
                    "unitPrice" to "10",
                    "channel" to "Loja",
                    "date" to date.toString(),
                ),
            )
        }
        sell(12, today)
        put("${sell(5, today)}/cancellation", mapOf("date" to today.toString()))
        sell(3, today.minusDays(15))
        val view = get(planning)
        assertEquals(
            listOf(today.minusDays(14), today, today.plusDays(15)).map { it.toString() },
            listOf("from", "until", "next").map { view[it].stringValue() },
        )
        val car = view["products"].single()
        assertEquals(
            listOf("12", "44", "44", "35", "0", "9"),
            listOf("total", "forecast", "demand", "free", "inProduction", "suggestion").map { car[it].stringValue() },
        )
        val wheels = view["parts"].single()
        assertEquals(listOf(wheel.toString(), "36", "36"), listOf("id", "demand", "suggestion").map { wheels[it].stringValue() })
        val asked = wheels["sources"].single()
        assertEquals(listOf("Carrinho de madeira", "36"), listOf(asked["name"].stringValue(), asked["quantity"].stringValue()))
        val plates = view["materials"].single()
        assertEquals(listOf("4.5", "1", "3.5"), listOf("demand", "free", "suggestion").map { plates[it].stringValue() })
        assertTrue(plates["inProduction"].isNull)
        assertEquals(view["products"], get("/api/units/$plant/dashboard/current/fortnight")["products"])

        val viewer = UUID.randomUUID()
        val role = "planner-$viewer"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            viewer,
            group,
            System.getenv("OIDC_ISSUER"),
            viewer.toString(),
            role,
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into role_action values(?,'planning.read')", role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, viewer, role, plant)
        get(planning, 403, user(viewer))
        db.update("insert into role_action values(?,'stock.read')", role)
        assertEquals(view["products"], get(planning, actor = user(viewer))["products"])
    }

    /** Os tetos (peças por kit e kits por OS) mantêm os totais longe do limite do JavaScript e do `Long` (auditoria N6). */
    @Test fun stageTotalsPreserveEveryPieceAtTheCeilings() {
        val draft = sheets.create(
            GroupId(group),
            product,
            Sheet(listOf(PieceLine(wheel, 100_000, listOf(RouteStep("Corte")))), emptyList()),
        )
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        put("$base/${UUID.randomUUID()}", command(1_000_001), 400)
        repeat(3) {
            val order = "$base/${UUID.randomUUID()}"
            put(order, command(1_000_000))
            put("$order/release")
        }
        val stages = get("/api/units/$plant/dashboard/current/stages")["rows"]
        val cutting = stages.single { it["stage"].isString }
        assertEquals("300000000000", cutting["quantity"].stringValue())
        assertEquals(List(3) { "100000000000" }, cutting["cards"].toList().map { it["quantity"].stringValue() })
        assertEquals("0", stages.single { it["stage"].isNull }["quantity"].stringValue())
    }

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

    @Test fun costsApplyEachStageRateAndChannelPercentages() {
        val material = plate()
        publish(material to "1", times = mapOf("Corte" to 6.toBigDecimal(), "Montagem" to 3.toBigDecimal()))
        put(
            "/api/units/$plant/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "10",
                "amount" to "120",
                "date" to "2026-11-27",
                "supplier" to "Fornecedor",
            ),
        )
        val path = "/api/units/$plant/costs/products/$product/versions/1/simulation"
        val body = mapOf(
            "method" to "average",
            "stages" to listOf(
                mapOf("name" to "Corte", "minutes" to "6", "rate" to "60"),
                mapOf("name" to "Montagem", "minutes" to "3", "rate" to "40"),
            ),
            "external" to "0",
            "channel" to "Loja",
            "commission" to "10",
            "tax" to "5",
            "margin" to "25",
        )
        fun simulate(input: Any, status: Int): JsonNode {
            val r = mvc.post(path) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(input)
            }.andReturn().response
            assertEquals(status, r.status, r.contentAsString)
            return json.readTree(r.contentAsString.ifEmpty { "null" })
        }
        val result = simulate(body, 200)
        assertEquals("20.00", result["direct"].stringValue())
        assertEquals("33.33", result["price"].stringValue())
        simulate(body + ("margin" to "85"), 400)
        // ADR 0016: comissão, imposto e margem digitados têm no máximo duas casas.
        assertEquals("Informe no máximo 2 casas decimais.", simulate(body + ("commission" to "10.125"), 400)["error"].stringValue())
    }

    @Test fun costsUsePublishedTimesAndRoundAfterSumming() {
        val piece = PieceLine(
            wheel,
            2,
            listOf(cutStep(3.toBigDecimal(), 10, "Corte"), RouteStep("Pintura")),
            stageMinutes = mapOf("Pintura" to "0.3".toBigDecimal()),
        )
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(piece), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        val estimate = mapOf(
            "method" to "average",
            "stages" to piece.steps.map { mapOf("name" to it.name, "rate" to "1", "minutes" to "999") },
            "external" to "0",
            "channel" to "Loja",
            "tax" to "0",
            "margin" to "0",
            "commission" to "0",
        )
        val response = mvc.post("/api/units/$plant/costs/products/$product/versions/1/simulation") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(estimate)
        }.andReturn().response
        assertEquals(200, response.status)
        val quote = json.readTree(response.contentAsString)
        assertEquals(listOf("0.3", "0.3"), quote["stages"].toList().map { it["minutes"].stringValue() })
        assertEquals("0.01", quote["labor"].stringValue())
        assertEquals("0.01", quote["price"].stringValue())
    }

    @Test fun shiftDashboardTracesReceivedKitsToTheirOrder() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command())
        put("$order/release")
        finishRouting("$order")
        put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        val result = get("/api/units/$plant/dashboard?from=${today.minusDays(1)}&until=${today.plusDays(1)}")
        val received = result.single { it["kind"].stringValue() == "finished" }
        assertEquals("30", received["quantity"].stringValue())
        assertEquals(order.substringAfterLast("/"), received["orderId"].stringValue())
    }

    @Test fun plantGrantsCanBeChangedWithoutReplacingTheSession() {
        val reader = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            reader,
            group,
            System.getenv("OIDC_ISSUER"),
            reader.toString(),
            "Líder local",
        )
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,'leader',?)", group, reader, plant)
        val leader = user(reader)
        // A tela e a rota de concessões operacionais saíram (C1); as concessões gravadas continuam valendo no mesmo token.
        get("/api/units/$plant/operational-access", 404)
        get(base, 403, leader)
        grantOperation(reader, "production.read", true)
        get(base, actor = leader)
        grantOperation(reader, "production.read", false)
        get(base, 403, leader)
    }

    private fun grantOperation(account: UUID, action: String, enabled: Boolean) {
        db.update(
            """insert into operational_grant(group_id,plant_id,account_id,action,enabled) values(?,?,?,?,?)
                on duplicate key update enabled=values(enabled)""",
            group,
            plant,
            account,
            action,
            enabled,
        )
    }

    @Test fun managementRecognizesShipmentAndCommercialAdjustmentOnTheirOwnDates() {
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        val dashboard = "/api/units/$plant/dashboard/management/sales"
        val confirmation =
            saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40")
        fun totals(date: String, end: String = date) = get("$dashboard?from=$date&until=$end")
        fun stock(expected: List<Int>) {
            val b = get("$sales/products").single()["balance"]
            assertEquals(expected, listOf("physical", "reserved", "available").map { b[it].intValue() })
        }
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        put(sale, confirmation)
        stock(listOf(30, 10, 20))
        assertEquals("0.00", totals("2026-11-23")["total"].stringValue())
        val shipped = mapOf("date" to "2026-11-24", "quantity" to 10)
        put(dispatch, shipped)
        put(dispatch, shipped)
        put(dispatch, shipped + ("quantity" to 8), 409)
        assertEquals(10, get("$sale/dispatches").single()["quantity"].intValue())
        stock(listOf(20, 0, 20))
        assertEquals("400.00", totals("2026-11-24")["total"].stringValue())
        val adjustment = "$dispatch/adjustments/${UUID.randomUUID()}"
        val credit = mapOf("date" to "2026-11-26", "quantity" to 2, "reason" to "Estorno comercial")
        put(adjustment, credit)
        put(adjustment, credit)
        put("$dispatch/adjustments/${UUID.randomUUID()}", credit + ("quantity" to 9), 409)
        assertEquals("-80.00", totals("2026-11-26")["total"].stringValue())
        assertEquals("320.00", totals("2026-11-24", "2026-11-26")["total"].stringValue())
        assertEquals(2, totals("2026-11-24", "2026-11-26")["entries"].size())
        stock(listOf(20, 0, 20))
        val inspection = "$dispatch/inspections/${UUID.randomUUID()}"
        // Dia na fábrica, A1-36: a inspeção cabe só nos 2 kits estornados.
        val returned = mapOf("date" to "2026-11-27", "good" to 1, "damaged" to 1, "reason" to "Inspeção")
        put(inspection, returned)
        put(inspection, returned)
        put("$dispatch/inspections/${UUID.randomUUID()}", returned, 409)
        stock(listOf(21, 0, 21))
        assertEquals("0.00", totals("2026-11-27")["total"].stringValue())
        put("$sale/cancellation", mapOf("date" to "2026-11-24"), 409)
        val cancelled = "$sales/${UUID.randomUUID()}"
        put(cancelled, confirmation)
        val cancellation = mapOf("date" to "2026-11-23")
        put("$cancelled/cancellation", cancellation)
        put("$cancelled/cancellation", cancellation)
        // Dia na fábrica, R1-10: o cancelamento diz o produto e o canal no alvo do histórico de acessos.
        val audited = "$plant/${cancelled.substringAfterLast('/')}"
        assertEquals(
            listOf("$audited/Carrinho de madeira/WhatsApp" to "10 unidades em 2026-11-23"),
            db.queryForList("select target,reason from access_audit where action='sales.cancel' and target like ?", "$audited/%")
                .map { it["target"] to it["reason"] },
        )
        put("$cancelled/dispatches/${UUID.randomUUID()}", shipped, 409)
        stock(listOf(21, 0, 21))
        assertEquals("0.00", totals("2026-11-23")["total"].stringValue())
        get("$dashboard?from=2026-11-24&until=2026-11-23", 400)
    }

    /** As chamadas (rota e corpo) partem juntas, como dois cliques ao mesmo tempo; devolve os status em ordem crescente. */
    private fun raced(vararg calls: Pair<String, Any?>): List<Int> {
        val barrier = CyclicBarrier(calls.size)
        return Executors.newFixedThreadPool(calls.size).use { pool ->
            pool.invokeAll(
                calls.map { (path, body) ->
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put(path) {
                            with(admin)
                            if (body != null) {
                                contentType = MediaType.APPLICATION_JSON
                                content = json.writeValueAsString(body)
                            }
                        }.andReturn().response.status
                    }
                },
            ).map { it.get(20, TimeUnit.SECONDS) }.sorted()
        }
    }

    private fun kits(sales: String) =
        get("$sales/products").single()["balance"].let { b -> listOf("physical", "reserved", "available").map { b[it].intValue() } }

    /** Volta ao 10/10, 2.3: as baixas de acabados têm teto no banco; sem saldo, recusam (409) em vez de estourar o CHECK. */
    @Test fun finishedDebitsBeyondTheBalanceAreConflictsThatChangeNothing() {
        put("/api/units/$plant/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val factory = PlantId(plant)
        val cancel = assertThrows<DomainError.Conflict> { transactions.execute { finished.cancelSale(factory, product, 1) } }
        assertEquals("A reserva de unidades é menor que a venda cancelada", cancel.message)
        val inspect = assertThrows<DomainError.Conflict> { transactions.execute { finished.inspectReturn(factory, product, 1) } }
        assertEquals("A devolução passa das unidades vendidas", inspect.message)
        val reverse = assertThrows<DomainError.Conflict> { transactions.execute { finished.reverseInspection(factory, product, 1) } }
        assertEquals("As unidades aproveitáveis da inspeção já saíram do disponível de acabados", reverse.message)
        assertEquals(
            listOf(0L, 0L, 0L),
            db.queryForList("select sale_reserved,sold,sale_returned from finished_stock where plant_id=? and product_id=?", plant, product)
                .single().values.map { (it as Number).toLong() },
        )
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/cancellation")
    fun competingCancellationsOfASaleReleaseItsReserveOnce() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        assertEquals(listOf(30, 10, 20), kits(sales))
        val cancellation = "$sale/cancellation" to mapOf("date" to "2026-11-23")
        assertEquals(listOf(200, 200), raced(cancellation, cancellation))
        assertEquals(listOf(30, 0, 30), kits(sales))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/dispatches/{dispatch}/inspections/{event}")
    fun competingInspectionsCannotReturnMoreThanWasShipped() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 10))
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "quantity" to 10, "reason" to "Devolução"))
        val returned = mapOf("date" to "2026-11-27", "good" to 8, "damaged" to 0, "reason" to "Inspeção")
        val inspections = List(2) { "$dispatch/inspections/${UUID.randomUUID()}" to returned }
        assertEquals(listOf(200, 409), raced(*inspections.toTypedArray()))
        assertEquals(listOf(28, 0, 28), kits(sales))
    }

    /** Dia na fábrica, A1-36: dois estornos da mesma inspeção ao mesmo tempo tiram os kits dela uma vez só. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/dispatches/{dispatch}/inspections/{inspection}/reversals/{event}")
    fun competingReversalsOfAnInspectionTakeItsKitsOnce() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 10))
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "quantity" to 10, "reason" to "Devolução"))
        val inspection = "$dispatch/inspections/${UUID.randomUUID()}"
        put(inspection, mapOf("date" to "2026-11-27", "good" to 8, "damaged" to 0, "reason" to "Inspeção"))
        assertEquals(listOf(28, 0, 28), kits(sales))
        val reversal = mapOf("date" to "2026-11-28", "reason" to "Lançada errada")
        val same = "$inspection/reversals/${UUID.randomUUID()}" to reversal
        assertEquals(listOf(200, 200), raced(same, same))
        assertEquals(listOf(20, 0, 20), kits(sales))
        val again = "$dispatch/inspections/${UUID.randomUUID()}"
        put(again, mapOf("date" to "2026-11-28", "good" to 8, "damaged" to 0, "reason" to "Inspeção certa"))
        val reversals = List(2) { "$again/reversals/${UUID.randomUUID()}" to reversal }
        assertEquals(listOf(200, 409), raced(*reversals.toTypedArray()))
        assertEquals(listOf(20, 0, 20), kits(sales))
    }

    /**
     * Dia na fábrica, A1-36: a inspeção física cabe só nos kits estornados da remessa, e a lançada errada é estornada: os
     * kits aproveitáveis saem do estoque de acabados, a remessa volta a aceitar inspeção e a mesma chave não grava de novo.
     */
    @Test fun aMistakenInspectionIsReversedAndItsKitsLeaveTheFinishedStock(events: ApplicationEvents) {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 8, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 5))
        val returned = mapOf("date" to "2026-11-25", "good" to 2, "damaged" to 1, "reason" to "Teste sem estorno")
        assertEquals(
            "Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física.",
            put("$dispatch/inspections/${UUID.randomUUID()}", returned, 409)["error"].asString(),
        )
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-25", "quantity" to 3, "reason" to "Devolução"))
        val inspection = UUID.randomUUID()
        put("$dispatch/inspections/$inspection", returned)
        assertEquals(listOf(7, 3, 4), kits(sales))
        val reversal = "$dispatch/inspections/$inspection/reversals/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-26", "reason" to "Os kits não voltaram")
        put(reversal, body + ("date" to "2026-11-24"), 409)
        put(reversal, body + ("reason" to " "), 400)
        put("$dispatch/inspections/${UUID.randomUUID()}/reversals/${UUID.randomUUID()}", body, 404)
        assertEquals(0, put(reversal, body)["inspected"].intValue())
        put(reversal, body)
        assertEquals(
            "Esta inspeção já foi estornada.",
            put("$dispatch/inspections/$inspection/reversals/${UUID.randomUUID()}", body, 409)["error"].asString(),
        )
        assertEquals(listOf(5, 3, 2), kits(sales))
        val shipment = get("$sale/dispatches").values().single()
        assertEquals(0, shipment["inspected"].intValue())
        assertEquals(
            listOf(inspection.toString(), "2", "1", "Teste sem estorno", "2026-11-26"),
            shipment["inspections"].values().single().let { i ->
                listOf("id", "good", "damaged", "reason", "reversedOn").map { i[it].asString() }
            },
        )
        // A remessa volta a aceitar a inspeção certa; os kits dela vendidos de novo não saem por estorno.
        val right = UUID.randomUUID()
        put("$dispatch/inspections/$right", returned + mapOf("good" to 3, "damaged" to 0, "reason" to "Inspeção certa"))
        put(
            "$sales/${UUID.randomUUID()}",
            saleOf(
                "date" to "2026-11-26",
                "productId" to product,
                "quantity" to 5,
                "channel" to "Loja",
                "unitPrice" to "40",
            ),
        )
        assertEquals(
            "O estorno tira 3 unidades aproveitáveis do estoque de acabados; disponível: 0 unidades.",
            put("$dispatch/inspections/$right/reversals/${UUID.randomUUID()}", body, 409)["error"].asString(),
        )
        assertEquals(listOf(3), events.stream(SaleInspectionReversed::class.java).map { it.quantity }.toList())
        val refused =
            assertThrows<DataAccessException> { db.update("delete from sale_inspection_reversal where inspection_id=?", inspection) }
        assertTrue(refused.mostSpecificCause.message.orEmpty().contains("Lançamento só aceita inclusão; corrija por estorno"))
    }

    /** FA1: a venda cancelada (só a que nada expediu) sai de "Kits vendidos"; a que segue confirmada continua. */
    @Test fun shiftDashboardLeavesACancelledSaleOutOfTheSoldKits() {
        val sales = "/api/units/$plant/sales"
        val cancelled = UUID.randomUUID()
        val kept = UUID.randomUUID()
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        for ((sale, quantity) in listOf(cancelled to 10, kept to 4)) {
            put(
                "$sales/$sale",
                saleOf("date" to "2026-11-23", "productId" to product, "quantity" to quantity, "channel" to "Loja", "unitPrice" to "40"),
            )
        }
        put("$sales/$cancelled/cancellation", mapOf("date" to "2026-11-23"))
        val sold = get("/api/units/$plant/dashboard?from=2026-11-23&until=2026-11-23").filter { it["kind"].stringValue() == "sale" }
        assertEquals(
            listOf(listOf(kept.toString(), "4", "kits", "2026-11-23")),
            sold.map { event -> listOf("sourceId", "quantity", "unit", "date").map { event[it].stringValue() } },
        )
    }

    @Test fun kitServiceReleasesFullContractOnlyAfterTheLastDelivery() {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to id,
                "contractUnit" to "kit",
                "quantity" to 100,
                "date" to "2026-11-26",
                "partner" to "Montagem externa",
                "unitPrice" to "2",
            ),
        )
        val body = mapOf("date" to "2026-11-27", "returned" to 95, "lost" to 5, "note" to "Parcial")
        assertEquals(5, put("$shipment/returns/${UUID.randomUUID()}", body)["pending"].intValue())
        val receivedLine = get("$base/$id/receipt-lines").single()
        put(
            "$base/$id/corrections/${UUID.randomUUID()}",
            mapOf(
                "receiptId" to receivedLine["id"].stringValue(),
                "revision" to 0,
                "counted" to 96,
                "reason" to "Recontagem acima da quantidade entregue",
            ),
            409,
        )
        val current = "/api/units/$plant/dashboard/current/outsourcing"
        val pending = get(current)["rows"].single()
        assertEquals("produto", pending["unit"].stringValue())
        assertEquals(1, pending["openLots"].intValue())
        assertEquals(5, pending["pending"].intValue())
        assertEquals(shipment.substringAfterLast('/'), pending["lots"].single()["shipmentId"].stringValue())
        put("$base/$id/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$base/$id/closure", mapOf("reason" to "Lote em aberto"), 409)
        val dashboard = "/api/units/$plant/dashboard/management/outsourcing"
        assertEquals("0.00", get("$dashboard?from=2026-11-27&until=2026-11-27")["total"].stringValue())
        val last = "$shipment/returns/${UUID.randomUUID()}"
        val final = body + mapOf("date" to "2026-11-30", "returned" to 5, "lost" to 0)
        put(last, final, 409)
        val supplement = "$shipment/supplements/${UUID.randomUUID()}"
        val replacement = mapOf("date" to "2026-11-30", "quantity" to 5, "note" to "Reposição de componentes")
        put(supplement, replacement)
        put(supplement, replacement)
        assertEquals(0, put(last, final)["pending"].intValue())
        put(last, final)
        assertTrue(get(current)["rows"].isEmpty)
        put("$shipment/returns/${UUID.randomUUID()}", final, 409)
        val result = get("$dashboard?from=2026-11-30&until=2026-11-30")
        assertEquals("200.00", result["total"].stringValue())
        assertEquals(shipment.substringAfterLast('/'), result["entries"].single()["sourceId"].stringValue())
        // Varredura (A13): a Gestão mostra a OS como as outras telas, "OS-0001", e não "OS 1".
        val label = result["entries"].single()["label"].stringValue()
        assertTrue(Regex(" · OS-[0-9]{4,}$").containsMatchIn(label), label)
        assertEquals(100, get("$base/$id/finished-receipts")["received"].intValue())
    }

    /**
     * Terceiro dia, Q1-11: 5 kits a R$ 0,80, 4 voltam e 1 se perde, e a reposição não vem. "Encerrar com a perda" libera o lote
     * no dia do clique pelas 4 devolvidas (R$ 3,20), zera o pendente, recusa o complemento e não paga duas vezes na repetição.
     */
    @Test fun closingAKitLotWithLossPaysOnlyTheReturnedOnce(events: ApplicationEvents) {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command(kits = 5))
        put("$base/$id/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to id, "contractUnit" to "kit", "quantity" to 5, "partner" to "Montagem", "unitPrice" to "0.80")
        put(shipment, lot + ("date" to "2026-11-25"))
        val closure = "$shipment/closure/${UUID.randomUUID()}"
        // Com kits ainda no terceiro, não há o que encerrar.
        assertEquals(
            "Ainda há peças com o terceiro: registre o retorno ou a perda antes de encerrar.",
            put(closure, status = 409)["error"].stringValue(),
        )
        put("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 3, "lost" to 1, "note" to "Parcial"))
        put("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 1, "lost" to 0, "note" to "Última"))
        val current = "/api/units/$plant/dashboard/current/outsourcing"
        assertEquals(1, get(current)["rows"].single()["pending"].intValue())
        val management = "/api/units/$plant/dashboard/management/outsourcing?$ANY_YEAR"
        assertEquals("0.00", get(management)["total"].stringValue())

        val clerk = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            clerk,
            group,
            System.getenv("OIDC_ISSUER"),
            clerk.toString(),
            "Consulta de terceiros",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, clerk)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,'outsourcing.open','allow')",
            plant,
            clerk,
        )
        put(closure, actor = user(clerk), status = 403)
        put("/api/units/$plant/outsourcing/${UUID.randomUUID()}/closure/${UUID.randomUUID()}", status = 404)

        val closed = put(closure)
        assertEquals(0, closed["pending"].intValue())
        assertEquals(0, closed["withPartner"].intValue())
        assertEquals("3.20", closed["serviceOnReturned"].stringValue())
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        assertTrue(java.time.LocalDate.parse(closed["releasedOn"].stringValue()) in today.minusDays(1)..today.plusDays(1))
        assertEquals(closed, put(closure))
        assertEquals(closed, get(shipment).unsigned())
        assertEquals("Lote encerrado.", put("$shipment/closure/${UUID.randomUUID()}", status = 409)["error"].stringValue())
        // O encerramento fica gravado com o autor, uma vez só por lote (outro id é recusado e nada se grava); a liberação aponta
        // para a última devolução, como a conclusão normal (a chave estrangeira vale), e a Gestão lança o lote uma vez só.
        val key = UUID.fromString(shipment.substringAfterLast('/'))
        val row = db.queryForMap("select id,closed_on,actor_subject,actor_issuer from external_closure where shipment_id=?", key)
        assertEquals(closure.substringAfterLast('/'), row["id"].toString())
        assertEquals(closed["releasedOn"].stringValue(), row["closed_on"].toString())
        assertEquals(account.toString(), row["actor_subject"])
        assertEquals(System.getenv("OIDC_ISSUER"), row["actor_issuer"])
        assertEquals(1, db.queryForObject("select count(*) from external_closure where shipment_id=?", Int::class.java, key))
        val last = db.queryForObject(
            "select id from external_return where shipment_id=? and returned>0 order by received desc limit 1",
            UUID::class.java,
            key,
        )
        assertEquals(last, db.queryForObject("select release_event from external_shipment where id=?", UUID::class.java, key))
        assertEquals(1, db.queryForObject("select count(*) from outsourcing_management_posting where source_id=?", Int::class.java, key))
        assertThrows<DataAccessException> { db.update("update external_closure set closed_on='2026-01-01' where shipment_id=?", key) }
        assertThrows<DataAccessException> { db.update("delete from external_closure where shipment_id=?", key) }
        put("$shipment/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "quantity" to 1, "note" to "Reposição"), 409)
        val another = mapOf("date" to "2026-11-28", "returned" to 0, "lost" to 1, "note" to "Mais uma")
        put("$shipment/returns/${UUID.randomUUID()}", another, 409)

        assertTrue(get(current)["rows"].isEmpty)
        val posted = get(management)
        assertEquals("3.20", posted["total"].stringValue())
        assertEquals(shipment.substringAfterLast('/'), posted["entries"].single()["sourceId"].stringValue())
        assertEquals(0, get("/api/units/$plant/outsourcing/summary").single()["pending"].intValue())
        // O fato sai uma vez, na gravação; a repetição e as recusas não publicam.
        assertEquals(listOf(4), events.stream(LotClosed::class.java).map { it.returned }.toList())
    }

    @Test fun backdatedKitDeliveryReconcilesDailySupplierStockBeforeRecognizingTheWholeLot() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "quantity" to 10,
                "unitPrice" to "2",
                "partner" to "Oficina",
                "date" to "2026-11-25",
            ),
        )
        fun deliver(date: String, good: Int, lost: Int, status: Int = 200) = put(
            "$shipment/returns/${UUID.randomUUID()}",
            mapOf("date" to date, "returned" to good, "lost" to lost, "note" to "Conferência"),
            status,
        )
        fun supply(date: String, note: String) = mapOf("date" to date, "quantity" to 1, "note" to note)

        val loss = deliver("2026-11-26", 0, 2)
        assertEquals(10, loss["pending"].intValue())
        assertEquals(8, loss["withPartner"].intValue())
        assertFalse(loss.has("remaining"), "o saldo com o terceiro sai só em withPartner")
        assertEquals(0, get("$base/$order/finished-receipts")["received"].intValue())

        val first = "$shipment/supplements/${UUID.randomUUID()}"
        put(first, supply("2026-11-27", " "), 400)
        put(first, supply("2026-11-27", "a".repeat(501)), 400)
        put(first, supply("2026-11-27", "Reposição de uma peça"))
        val second = "$shipment/supplements/${UUID.randomUUID()}"
        put(second, supply("2026-11-30", "Segunda reposição"))

        // Only nine kits were physically possible on the 29th, before the second replacement.
        deliver("2026-11-29", 10, 0, 409)
        assertEquals(0, get("$base/$order/finished-receipts")["received"].intValue())
        assertEquals(1, deliver("2026-11-30", 9, 0)["pending"].intValue())
        val closed = deliver("2026-11-29", 1, 0)
        assertEquals(0, closed["pending"].intValue())
        assertEquals("2026-11-30", closed["releasedOn"].stringValue())
        val period = "/api/units/$plant/dashboard/management/outsourcing"
        assertEquals("0.00", get("$period?from=2026-11-29&until=2026-11-29")["total"].stringValue())
        assertEquals("20.00", get("$period?from=2026-11-30&until=2026-11-30")["total"].stringValue())
        assertEquals(10, get("$base/$order/finished-receipts")["received"].intValue())
    }

    @Test fun legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val shipment = UUID.randomUUID()
        // V43 marks existing piece contracts as paid per returned piece.
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion)
            values(?,?,?,0,'Oficina anterior','2026-11-25',10,2,?,?,'piece',false)""",
            plant,
            shipment,
            order,
            account.toString(),
            System.getenv("OIDC_ISSUER"),
        )
        val path = "/api/units/$plant/outsourcing/$shipment"
        val receipt = put(
            "$path/returns/${UUID.randomUUID()}",
            mapOf("date" to "2026-11-26", "returned" to 8, "lost" to 2, "note" to "Entrega final"),
        )
        assertEquals(0, receipt["withPartner"].intValue())
        assertEquals(0, receipt["pending"].intValue())
        assertEquals("16.00", receipt["serviceOnReturned"].stringValue())
        // R1-07: o lote antigo sem etapa nem material só fecha o saldo dele; o roteiro da OS não muda.
        assertEquals(listOf("40", "0", "0", "0"), stepsOf("$base/$order")[0].counts())
        put(
            "$path/supplements/${UUID.randomUUID()}",
            mapOf("date" to "2026-11-27", "quantity" to 2, "note" to "Reposição"),
            409,
        )
        val root = "/api/units/$plant/outsourcing"
        val stored = get(root)["items"].single()
        // P5.1: busca e cursor no servidor; o lote avulso e o resumo cobrem o que a página não traz.
        assertEquals(stored, get("$root?q=ANTERIOR")["items"].single())
        assertEquals(stored, get("$root?q=" + stored["lotNumber"].longValue())["items"].single())
        assertTrue(get("$root?q=ninguem")["items"].isEmpty)
        assertTrue(get("$root?after=2000-01-01~1")["items"].isEmpty)
        assertEquals(stored, get("$root?after=2999-01-01~1")["items"].single())
        get("$root?after=x", 400)
        assertEquals(stored, get("$root/$shipment"))
        get("$root/${UUID.randomUUID()}", 404)
        val summary = get("$root/summary").single()
        assertEquals(
            listOf("piece", 1L, 10L, 8L, 0L, 2L),
            listOf(summary["contractUnit"].stringValue()) +
                listOf("lots", "planned", "delivered", "pending", "lost").map { summary[it].longValue() },
        )
        assertTrue(stored["releasedOn"].isNull)
        assertTrue(stored["supplements"].isEmpty)
        assertTrue(get("/api/units/$plant/dashboard/current/outsourcing")["rows"].isEmpty)
        assertEquals(
            "0.00",
            get("/api/units/$plant/dashboard/management/outsourcing?from=2026-11-25&until=2026-11-30")["total"].stringValue(),
        )
    }

    /**
     * Volta ao 10/10, 9.4: o pendente do resumo é a conta de `ExternalLot.pending` copiada no SQL. Com perda e complemento
     * nos dois contratos, ele é a soma do pendente de cada lote, que o domínio calcula.
     */
    @Test fun theSummaryPendingIsTheSumOfEachLotPending() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val root = "/api/units/$plant/outsourcing"
        val kits = "$root/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to order, "contractUnit" to "kit", "unitPrice" to "2", "partner" to "Oficina", "date" to "2026-11-25")
        put(kits, lot + mapOf("quantity" to 10))
        put("$kits/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 3, "lost" to 2, "note" to "Conferência"))
        put("$kits/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 1, "note" to "Reposição"))
        val pieces = UUID.randomUUID()
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion)
            values(?,?,?,0,'Oficina anterior','2026-11-25',10,2,?,?,'piece',false)""",
            plant,
            pieces,
            order,
            account.toString(),
            System.getenv("OIDC_ISSUER"),
        )
        put("$root/$pieces/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 6, "lost" to 1, "note" to "Parcial"))
        val lots = get(root)["items"].toList()
        val summary = get("$root/summary").toList()
        assertEquals(listOf("kit", "piece"), summary.map { it["contractUnit"].stringValue() })
        assertEquals(listOf(7L, 3L), summary.map { it["pending"].longValue() })
        summary.forEach { row ->
            val unit = row["contractUnit"].stringValue()
            val each = lots.filter { it["contractUnit"].stringValue() == unit }.sumOf { it["pending"].longValue() }
            assertEquals(each, row["pending"].longValue())
        }
    }

    @Test fun managementTotalsAndRowsRequireBothCurrentPlantGrants() {
        val viewerId = UUID.randomUUID()
        val viewer = user(viewerId)
        val role = "management-$viewerId"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            viewerId,
            group,
            System.getenv("OIDC_ISSUER"),
            viewerId.toString(),
            "Gestão",
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, viewerId, role, plant)
        db.update("insert into role_action values(?,'dashboard.read'),(?,'production.read')", role, role)
        val path = "/api/units/$plant/dashboard/management"
        val period = "?from=2026-11-01&until=2026-11-30"
        get("$path/sales$period", 403, viewer)
        db.update("insert into role_action values(?,'dashboard.management'),(?,'sales.read')", role, role)
        assertEquals("0.00", get("$path/sales$period", actor = viewer)["total"].stringValue())
        get("$path/outsourcing$period", 403, viewer)
        get("/api/units/birigui/dashboard/management/sales$period", 403, viewer)
        db.update("delete from role_action where role_id=? and action='sales.read'", role)
        get("$path/sales$period", 403, viewer)
        db.update("insert into role_action values(?,'outsourcing.read')", role)
        get("$path/outsourcing$period", actor = viewer)
        db.update("delete from role_action where role_id=? and action='dashboard.management'", role)
        get("$path/outsourcing$period", 403, viewer)
    }

    private fun compete(commands: List<Pair<String, Any>>): List<Int> {
        val barrier = CyclicBarrier(commands.size)
        return Executors.newFixedThreadPool(commands.size).use { pool ->
            val tasks = commands.map { (path, input) ->
                Callable {
                    barrier.await(10, TimeUnit.SECONDS)
                    mvc.put(path) {
                        with(admin)
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(input)
                    }.andReturn().response.status
                }
            }
            pool.invokeAll(tasks, 20, TimeUnit.SECONDS).map { it.get() }
        }
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/closure", "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun closingDuringConsumptionReleasesOnlyTheUnspentReservation() {
        val material = plate()
        open(material)
        publish(material to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(material = material, used = "12"))
        balances(material, "88", "18", "70")

        val closure = mapOf("reason" to "Fim do lote", "materials" to listOf(mapOf("materialId" to material, "quantity" to "1")))
        val reportId = UUID.randomUUID()
        val report = work(material = material, used = "5")
        val reportPath = "$path/reports/$reportId"
        val (closeStatus, reportStatus) = compete(listOf("$path/closure" to closure, reportPath to report))
        assertEquals(200, closeStatus)
        assertTrue(reportStatus in listOf(200, 409), "Unexpected report status $reportStatus")
        val consumedBeforeClosure = reportStatus == 200
        val physical = if (consumedBeforeClosure) "82" else "87"
        val released = if (consumedBeforeClosure) "12" else "17"
        put("$path/closure", closure)
        put(reportPath, report, reportStatus)
        put("$path/reports/${UUID.randomUUID()}", report, 409)

        balances(material, physical, "0", physical)
        val statement = get(stock(material))
        val release = statement["releases"].single()
        assertEquals(id.toString(), release["orderId"].stringValue())
        assertEquals(released, release["quantity"].stringValue())
        val movements = statement["movements"].filter { it["reportId"]?.asString() == reportId.toString() }
        assertEquals("-1", statement["movements"].single { it["reportId"]?.asString() == id.toString() }["quantity"].stringValue())
        if (consumedBeforeClosure) {
            assertEquals("-5", movements.single()["quantity"].stringValue())
        } else {
            assertTrue(movements.isEmpty())
        }
        assertEquals("closed", get(path)["status"].stringValue())
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/outsourcing/{key}/returns/{event}",
        "PUT /api/units/{plant}/sales/{id}/dispatches/{event}",
        "PUT /api/units/{plant}/sales/{id}/cancellation",
    )
    fun simultaneousFinalDeliveriesAndDispatchCancellationUseEachBalanceOnce() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 5))
        put("$base/$order/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "quantity" to 5,
                "date" to "2026-11-26",
                "partner" to "Montagem",
                "unitPrice" to "2",
            ),
        )
        val final = mapOf("date" to "2026-11-27", "returned" to 5, "lost" to 0, "note" to "Última entrega")
        assertEquals(listOf(200, 409), compete(List(2) { "$shipment/returns/${UUID.randomUUID()}" to final }).sorted())
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val confirm = saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 5, "channel" to "Loja", "unitPrice" to "40")
        put(sale, confirm)
        val shipping = mapOf("date" to "2026-11-27", "quantity" to 5)
        assertEquals(
            listOf(200, 409),
            compete(
                listOf(
                    "$sale/dispatches/${UUID.randomUUID()}" to shipping,
                    "$sale/cancellation" to mapOf("date" to "2026-11-27"),
                ),
            ).sorted(),
        )
        val status = put(sale, confirm)["status"].stringValue()
        val b = get("$sales/products").single()["balance"]
        assertEquals(0, b["reserved"].intValue())
        assertEquals(if (status == "cancelled") 5 else 0, b["physical"].intValue())
        assertEquals(b["physical"], b["available"])
        assertEquals(
            "10.00",
            get("/api/units/$plant/dashboard/management/outsourcing?from=2026-11-27&until=2026-11-27")["total"].stringValue(),
        )
    }

    @Test fun mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        val planning = "/api/units/$plant/planning"
        val version = "$planning/products/$product/versions/1"
        val day = "2026-11-27"
        put(order, command(kits = 6))
        put("$order/release")
        movePart(wheel, "opening", 24, "Seis conjuntos de quatro rodas")
        put("$planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 6))

        fun contract(partner: String, kits: Int, price: String): String {
            val path = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
            put(
                path,
                mapOf(
                    "orderId" to id,
                    "contractUnit" to "kit",
                    "date" to day,
                    "quantity" to kits,
                    "partner" to partner,
                    "unitPrice" to price,
                ),
            )
            return path
        }
        fun delivery(good: Int, lost: Int) = mapOf("date" to day, "returned" to good, "lost" to lost, "note" to "Conferido")
        fun assertAssembly(kits: Int) {
            val receipt = get("$order/finished-receipts")
            assertEquals(kits, receipt["received"].intValue())
            assertEquals(kits, receipt["stock"].intValue())
            assertEquals(kits, get("$version/orders").single()["separations"].single()["consumed"].intValue())
            val part = get("$version/capacity")["parts"].single()
            assertEquals(listOf(24 - 4 * kits, 24 - 4 * kits, 0), listOf("ready", "reserved", "free").map { part[it].intValue() })
        }

        val first = contract("Oficina A", 3, "2.50")
        val second = contract("Oficina B", 2, "7.50")
        val local = "$order/finished-receipts/${UUID.randomUUID()}"
        put(local, mapOf("quantity" to 2), 409)
        assertAssembly(0)
        put(local, mapOf("quantity" to 1))
        val partial = "$first/returns/${UUID.randomUUID()}"
        put(partial, delivery(2, 1))
        put(partial, delivery(2, 1))
        put("$second/returns/${UUID.randomUUID()}", delivery(2, 0))
        assertAssembly(5)
        val management = "/api/units/$plant/dashboard/management/outsourcing?from=$day&until=$day"
        val released = get(management)
        assertEquals("15.00", released["total"].stringValue())
        assertEquals(second.substringAfterLast('/'), released["entries"].single()["sourceId"].stringValue())

        put("$first/supplements/${UUID.randomUUID()}", mapOf("date" to day, "quantity" to 1, "note" to "Reposição"))
        val finalDelivery = "$first/returns/${UUID.randomUUID()}"
        put(finalDelivery, delivery(1, 0))
        put(finalDelivery, delivery(1, 0))
        assertAssembly(6)
        assertEquals(4, get("$order/receipt-lines").size())
        val closed = get(management)
        assertEquals("22.50", closed["total"].stringValue())
        assertEquals(
            mapOf(first.substringAfterLast('/') to "7.50", second.substringAfterLast('/') to "15.00"),
            closed["entries"].associate { it["sourceId"].stringValue() to it["amount"].stringValue() },
        )
    }

    @Test fun returnsStayWithinEachDispatchAndOnlyGoodKitsCanBeSoldAgain() {
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val day = "2026-11-27"
        val next = "2026-11-28"
        val confirmation = saleOf("date" to day, "quantity" to 5, "productId" to product, "channel" to "Loja", "unitPrice" to "10")
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        put(sale, confirmation)
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val dispatch = "$sale/dispatches"
        put("$dispatch/$first", mapOf("date" to day, "quantity" to 2))
        put("$dispatch/$second", mapOf("date" to day, "quantity" to 3))
        val inspection = mapOf("date" to next, "good" to 1, "damaged" to 1, "reason" to "Conferência do retorno")
        val credit = mapOf("date" to next, "quantity" to 3, "reason" to "Acordo comercial")
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection + ("good" to 2), 409)
        put("$dispatch/$first/adjustments/${UUID.randomUUID()}", credit, 409)
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection, 409)
        put("$dispatch/$first/adjustments/${UUID.randomUUID()}", credit + mapOf("date" to day, "quantity" to 2))
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection)
        put("$dispatch/$second/adjustments/${UUID.randomUUID()}", credit)
        val perDispatch = get(dispatch).associate { it["id"].stringValue() to (it["inspected"].intValue() to it["adjusted"].intValue()) }
        assertEquals(mapOf(first to (2 to 2), second to (0 to 3)), perDispatch)
        val posting = get("/api/units/$plant/dashboard/management/sales?from=$next&until=$next")
        assertEquals("-30.00", posting["total"].stringValue())
        assertEquals(second, posting["entries"].single()["dispatchId"].stringValue())

        val resale = "$sales/${UUID.randomUUID()}"
        put(resale, confirmation + mapOf("date" to next, "quantity" to 2), 409)
        put(resale, confirmation + mapOf("date" to next, "quantity" to 1))
        val balance = get("$sales/products").single()["balance"]
        assertEquals(listOf(5, 1, 1, 1, 0), listOf("sold", "returned", "physical", "reserved", "available").map { balance[it].intValue() })
    }

    @Test fun inspectionAndCommercialAdjustmentEnforceIndependentPlantGrants() {
        val operator = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            operator,
            group,
            System.getenv("OIDC_ISSUER"),
            operator.toString(),
            "Conferente",
        )
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,'leader',?)", group, operator, plant)
        val session = user(operator)
        fun grant(action: String, enabled: Boolean) = grantOperation(operator, action, enabled)
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        val day = "2026-11-27"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 2))
        put(sale, saleOf("date" to day, "quantity" to 2, "productId" to product, "channel" to "Loja", "unitPrice" to "12"))
        put(dispatch, mapOf("date" to day, "quantity" to 2))
        val inspect = mapOf("date" to day, "good" to 1, "damaged" to 0, "reason" to "Conferência")
        val credit = mapOf("date" to day, "quantity" to 1, "reason" to "Estorno")
        val adjustment = "$dispatch/adjustments/${UUID.randomUUID()}"
        val inspection = "$dispatch/inspections/${UUID.randomUUID()}"
        grant("sales.read", true)
        grant("sales.write", true)
        put(inspection, inspect, 403, session)
        put(adjustment, credit, actor = session)
        grant("sales.write", false)
        grant("stock.write", true)
        put("$dispatch/adjustments/${UUID.randomUUID()}", credit, 403, session)
        put(inspection, inspect, actor = session)
        grant("sales.read", false)
        put("$dispatch/inspections/${UUID.randomUUID()}", inspect, 403, session)
        val shipment = get("$sale/dispatches").single()
        assertEquals(1, shipment["adjusted"].intValue())
        assertEquals(1, shipment["inspected"].intValue())
        assertEquals(1, get("$sales/products").single()["balance"]["available"].intValue())
        assertEquals("12.00", get("/api/units/$plant/dashboard/management/sales?from=$day&until=$day")["total"].stringValue())
    }

    @Test fun validatesPartialShipmentsDatesQuantitiesAndConflictingRetries(events: ApplicationEvents) {
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val ship = "$sale/dispatches/${UUID.randomUUID()}"
        val input = mapOf("date" to "2026-11-24", "quantity" to 2)
        val credit = input + ("reason" to "Ajuste")
        val inspect = mapOf("date" to "2026-11-25", "good" to 1, "damaged" to 0, "reason" to "Inspeção")
        get("$sale/dispatches", 404)
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        val confirm = saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "1")
        put(sale, confirm)
        put("$sale/cancellation", mapOf("date" to "2026-11-22"), 409)
        put(ship, input + ("date" to "2026-11-22"), 409)
        put(ship, input + ("quantity" to 11), 409)
        put(ship, input)
        put(ship, input + ("date" to "2026-11-25"), 409)
        put("$sale/dispatches/${UUID.randomUUID()}", input + ("quantity" to 8))
        val adjustment = "$ship/adjustments/${UUID.randomUUID()}"
        val inspection = "$ship/inspections/${UUID.randomUUID()}"
        put(adjustment, credit + ("date" to "2026-11-23"), 409)
        put(adjustment, credit + ("reason" to ""), 400)
        put(adjustment, credit)
        put(adjustment, credit + ("reason" to "Outro"), 409)
        put(inspection, inspect + mapOf("good" to 0), 400)
        put(inspection, inspect + mapOf("good" to Int.MAX_VALUE, "damaged" to 1), 400)
        put(inspection, inspect)
        put(inspection, inspect + ("good" to 2), 409)
        put("$sale/dispatches/${UUID.randomUUID()}/adjustments/${UUID.randomUUID()}", credit, 404)
        val other = "$sales/${UUID.randomUUID()}"
        put(other, confirm + ("quantity" to 1))
        put("$other/cancellation", mapOf("date" to "2026-11-25"))
        put("$other/cancellation", mapOf("date" to "2026-11-26"), 409)
        get("/api/units/$plant/dashboard/management/unknown?from=2026-11-24&until=2026-11-24", 400)
        // Dia na fábrica, A1-40: cada remessa diz quando foi registrada, para separar duas do mesmo dia.
        val shipments = get("$sale/dispatches").values()
        assertEquals(listOf(2, 8), shipments.map { it["quantity"].asInt() })
        assertTrue(shipments.all { Instant.parse(it["recordedAt"].asString()) <= Instant.now() })
        // Fatos só quando grava: recusas não publicam; só a inspeção diz que o produto voltou.
        assertEquals(listOf(2, 8), events.stream(SaleDispatched::class.java).map { it.quantity }.toList())
        assertEquals(listOf(2), events.stream(SaleAdjusted::class.java).map { it.quantity }.toList())
        assertEquals(listOf(1), events.stream(SaleReturned::class.java).map { it.quantity }.toList())
        assertEquals(listOf(other.substringAfterLast('/')), events.stream(SaleCancelled::class.java).map { it.saleId.toString() }.toList())
    }

    @Test fun aCommercialAdjustmentNeverSaysTheProductCameBack(events: ApplicationEvents) {
        val day = "2026-11-24"
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val shipment = "$sale/dispatches/${UUID.randomUUID()}"
        fun physical() = get("$sales/products").single()["balance"]["physical"].intValue()
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        put(sale, saleOf("date" to day, "productId" to product, "quantity" to 5, "channel" to "Loja", "unitPrice" to "10"))
        put(shipment, mapOf("date" to day, "quantity" to 5))

        val credit = mapOf("date" to day, "quantity" to 3, "reason" to "Acordo comercial")
        val adjustment = "$shipment/adjustments/${UUID.randomUUID()}"
        repeat(2) { put(adjustment, credit) }
        assertEquals(0, physical())
        assertEquals(listOf(3), events.stream(SaleAdjusted::class.java).map { it.quantity }.toList())
        assertEquals(0, events.stream(SaleReturned::class.java).count())

        put("$shipment/inspections/${UUID.randomUUID()}", mapOf("date" to day, "good" to 1, "damaged" to 1, "reason" to "Conferência"))
        assertEquals(1, physical())
        assertEquals(listOf(2), events.stream(SaleReturned::class.java).map { it.quantity }.toList())
        assertEquals(1, events.stream(SaleAdjusted::class.java).count())
    }

    @Test fun channelNegotiationReservesOnceAndKeepsHistoricalTermsOnRetry() {
        val sales = "/api/units/$plant/sales"
        fun configure(body: Map<String, Any>, endpoint: String = "/api/units/$plant/costs/channels/ml") {
            mvc.patch(endpoint) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
                .andExpect { status { isOk() } }
        }
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        val path = "$sales/${UUID.randomUUID()}"
        val data = mapOf(
            "productId" to product,
            "quantity" to 1,
            "date" to "2026-11-27",
            "channel" to "Mercado Livre",
            "channelId" to "ml",
            "unitPrice" to "18",
        )
        val listing = "/api/units/$plant/costs/products/$product/channels/ml"
        put(path, data, 400)
        configure(mapOf("active" to true))
        configure(mapOf("ref" to 2000), listing)
        val saved = put(path, data + ("referencePrice" to "1.00"))
        assertEquals("ml", saved["channelId"].stringValue())
        assertEquals("20.00", saved["referencePrice"].stringValue())
        configure(mapOf("ref" to 2100), listing)
        configure(mapOf("name" to "Outro nome", "active" to false))
        assertEquals(saved, put(path, data))
        put(path, data + ("channelId" to "shopee"), 409)
        put("$sales/${UUID.randomUUID()}", data, 400)
        val read = get(sales)["items"].single()
        assertEquals(saved, read.unsigned())
        // P5.1: busca no servidor por canal, data (dois formatos) e nome do produto; venda aberta por link pelo id.
        val name = get("$sales/products").single()["name"].stringValue()
        // Terceiro dia, T1-08: o canal não diferencia acento, como o produto ("mércado" acha "Mercado Livre").
        for (found in listOf("mercado", "mércado", "2026-11", "27/11/2026", name.takeLast(4).uppercase())) {
            assertEquals(read, get("$sales?q=$found")["items"].single(), found)
        }
        for (missing in listOf("shopee", "2026-12", "_")) assertTrue(get("$sales?q=$missing")["items"].isEmpty, missing)
        get("$sales?q=" + "x".repeat(101), 400)
        assertEquals(read, get("$sales/${saved["id"].stringValue()}"))
        get("$sales/${UUID.randomUUID()}", 404)
        assertEquals(read, get("$sales?after=2026-11-28~2000-01-01T00:00~${UUID.randomUUID()}")["items"].single())
        assertTrue(get("$sales?after=2026-11-27~2000-01-01T00:00~${UUID.randomUUID()}")["items"].isEmpty)
        get("$sales?after=ontem~x~y", 400)
        assertEquals(1, get("$sales/products").single()["balance"]["reserved"].intValue())
        assertEquals(5, get("$sales/products").single()["balance"]["physical"].intValue())
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}")
    fun finishedInventoryAndCompetingSalesNeverOverdraw() {
        publish()
        val sales = "/api/units/$plant/sales"
        val opening = "$sales/products/$product/opening/${UUID.randomUUID()}"
        put(opening, mapOf("quantity" to 1))
        put(opening, mapOf("quantity" to 1))
        put(opening, mapOf("quantity" to 2), 409)
        put(opening, mapOf("quantity" to "1"), 400)
        val sale = saleOf("productId" to product, "quantity" to 1, "date" to "2026-11-27", "channel" to "Loja", "unitPrice" to "2")
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put("$sales/${UUID.randomUUID()}") {
                            with(admin)
                            contentType = MediaType.APPLICATION_JSON
                            content =
                                json.writeValueAsString(sale)
                        }.andReturn().response.status
                    },
                )
            }.map { it.get(15, TimeUnit.SECONDS) }.sorted()
            assertEquals(listOf(200, 409), results)
        } finally {
            pool.shutdownNow()
        }
        val summary = get("$sales/products").single()["balance"]
        assertEquals(0, summary["available"].intValue())
        assertEquals(1, summary["opening"].intValue())
        for (invalid in listOf(
            mapOf("channel" to ""),
            mapOf("channel" to "x".repeat(121)),
            mapOf("unitPrice" to "1.999"),
            mapOf("quantity" to -1),
            mapOf("quantity" to 1.5),
            mapOf("quantity" to 2147483648L),
        )) {
            put("$sales/${UUID.randomUUID()}", sale + invalid, 400)
        }
        val row = get(sales)["items"].single()
        for (different in listOf(
            mapOf("quantity" to 2),
            mapOf("date" to "2026-11-26"),
            mapOf("channelId" to "ml"),
            mapOf("unitPrice" to "3"),
        )) {
            put("$sales/${row["id"].stringValue()}", sale + different, 409)
        }
    }

    @Test fun repeatedRecountsUseTheEffectiveRevisionAndPreserveHistory() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command(kits = 150))
        put("$order/closure", mapOf("reason" to "Antes da liberação"), 409)
        put("$order/release")
        finishRouting("$order")
        val receipt = UUID.randomUUID()
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 30))
        put(
            "/api/units/$plant/sales/${UUID.randomUUID()}",
            mapOf(
                "date" to "2026-11-27",
                "productId" to product,
                "quantity" to 10,
                "unitPrice" to "2.50",
                "channel" to "Site",
                "channelId" to channel,
            ),
        )
        val body = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 28, "reason" to "Recontagem")
        val key = "$order/corrections/${UUID.randomUUID()}"
        val adjusted = put(key, body)
        assertEquals("applied", adjusted["state"].stringValue())
        assertEquals(adjusted, put(key, body))
        for (change in listOf(
            mapOf("counted" to 29),
            mapOf("reason" to "Outro"),
            mapOf("revision" to 1),
            mapOf("receiptId" to UUID.randomUUID()),
        )) {
            put(key, body + change, 409)
        }
        val totals = get("$order/finished-receipts")
        assertEquals(18, totals["stock"].intValue())
        assertEquals(122, totals["remaining"].intValue())
        val line = get("$order/receipt-lines").single()
        assertEquals(28, line["effective"].intValue())
        // A correção mostra quando e quem conferiu os kits (defeito do manual: "31/12/1969" e sem a pessoa).
        assertFalse(line["receivedAt"].isNull)
        assertFalse(line["actor"].isNull)
        // O instante da correção vai em ISO com fuso, para a tela mostrar no fuso da fábrica, e não o texto cru do banco.
        java.time.Instant.parse(adjusted["createdAt"].stringValue())
        assertEquals(adjusted, get("$base/corrections")["items"].single())
        // P5.1: filtros de OS e de estado no servidor, e o cursor da página seguinte.
        assertEquals(adjusted, get("$base/corrections?order=$id&state=applied")["items"].single())
        assertTrue(get("$base/corrections?order=${UUID.randomUUID()}")["items"].isEmpty)
        assertTrue(get("$base/corrections?state=pending")["items"].isEmpty)
        assertTrue(get("$base/corrections?after=2000-01-01T00:00~${UUID.randomUUID()}")["items"].isEmpty)
        assertEquals(adjusted, get("$base/corrections?after=2999-01-01T00:00~${UUID.randomUUID()}")["items"].single())
        get("$base/corrections?state=other", 400)
        get("$base/corrections?after=x", 400)
        val newKey = "$order/corrections/${UUID.randomUUID()}"
        put(newKey, body, 409)
        put(newKey, body + mapOf("revision" to 1, "counted" to 28), 409)
        put(newKey, body + mapOf("revision" to 1, "counted" to 151), 409)
        put(newKey, body + mapOf("receiptId" to UUID.randomUUID()), 404)
        put(newKey, body + mapOf("revision" to 1, "counted" to 10))
        assertEquals(0, get("$order/finished-receipts")["stock"].intValue())
        put("$key/resolution", mapOf("reason" to "Inexistente"), 409)
        put("$order/corrections/${UUID.randomUUID()}/resolution", mapOf("reason" to "Inexistente"), 404)
        put("$order/closure", mapOf("reason" to ""), 400)
        put("$order/closure", mapOf("reason" to "Fim do lote"))
        put("$order/closure", mapOf("reason" to "Outro"), 409)
    }

    @Test fun filtersPurchasesAndCalculatesReplenishmentFromActualMovements() {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val key = UUID.randomUUID()
        val body = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "140",
            "date" to "2026-11-27",
            "supplier" to "Madeiras Sul",
        )
        assertTrue(get("$path/materials").any { it["id"].stringValue() == material.toString() })
        put("$path/$key", body)
        for (diff in listOf(
            mapOf("unitId" to UUID.randomUUID()),
            mapOf("materialId" to UUID.randomUUID()),
            mapOf("quantity" to "2"),
            mapOf("date" to "2026-11-28"),
            mapOf("supplier" to "Outra"),
            mapOf("amount" to "2"),
        )) {
            put("$path/$key", body + diff, 409)
        }
        for (diff in listOf(
            mapOf("supplier" to ""),
            mapOf("supplier" to "x".repeat(161)),
            mapOf("amount" to "1.111"),
            mapOf("amount" to "0.00"),
        )) {
            put("$path/${UUID.randomUUID()}", body + diff, 400)
        }
        val sum = "$path/summary?materialId=$material"
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=Sul")["amount"].stringValue())
        // B7: o resumo limpa o fornecedor como o histórico (Search.of): espaço e invisível sobrando não mudam o resultado.
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier= Sul\u200B ")["amount"].stringValue())
        // Volta ao 10/10, 3.10: o filtro roda no banco sem diferenciar caixa, e `%` é texto, não curinga.
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=madeiras sul")["amount"].stringValue())
        // Terceiro dia, T1-08: nem acento ("madeirás" acha "Madeiras").
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=madeirás sul")["amount"].stringValue())
        assertTrue(get("$sum&from=2026-11-27&until=2026-11-27&supplier=%25")["average"].isNull)
        get("$sum&supplier=${"x".repeat(101)}", 400)
        for (filter in listOf("from=2026-11-28", "until=2026-11-26", "supplier=Nenhum")) assertTrue(get("$sum&$filter")["average"].isNull)
        get("$sum&from=2026-11-28&until=2026-11-27", 400)
        assertEquals(1, get(path)["items"].size())
        // P5.1: os filtros do histórico rodam no banco; o estorno marca só as compras da página.
        val bought = get(path)["items"].single()
        assertEquals(key.toString(), bought["id"].stringValue())
        assertFalse(bought["reversed"].booleanValue())
        for (filter in listOf("id=$key", "materialId=$material", "supplier=sul", "supplier=súl", "from=2026-11-27", "until=2026-11-27")) {
            assertEquals(bought, get("$path?$filter")["items"].single(), filter)
        }
        for (filter in listOf(
            "id=${UUID.randomUUID()}",
            "materialId=${UUID.randomUUID()}",
            "supplier=_",
            "from=2026-11-28",
            "until=2026-11-26",
        )) {
            assertTrue(get("$path?$filter")["items"].isEmpty, filter)
        }
        get("$path?from=2026-11-28&until=2026-11-27", 400)
        get("$path?after=x", 400)
        put("$path/${UUID.randomUUID()}/reversal", status = 404)
        val planning = "/api/units/$plant/planning/replenishment?material=$material&from=2026-06-01&until=2027-05-31"
        assertTrue(get("$planning&basis=available&threshold=11")["reorder"].booleanValue())
        assertTrue(get("$planning&basis=physical&threshold=10")["reorder"].booleanValue())
        // Terceiro dia, T2-02: sem limite, 0 contra 0 é saldo suficiente, como no Resumo semanal; o limite 0 digitado repõe.
        val empty = "/api/units/$plant/planning/replenishment?material=${plate()}&from=2026-11-01&until=2026-11-07"
        assertFalse(get(empty)["reorder"].booleanValue())
        assertTrue(get("$empty&threshold=0")["reorder"].booleanValue())
        assertFalse(get("$planning&threshold=9")["reorder"].booleanValue())
        for (offset in listOf(-1081, 1081)) get("$planning&offset=$offset", 400)
        get("$planning&basis=other&threshold=1", 400)
        get("$planning&basis=physical&threshold=-1", 400)
        get(planning.replace(material.toString(), UUID.randomUUID().toString()) + "&basis=physical&threshold=0", 404)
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

    @Test fun costingReadsTheRoutingStagesAndValuesOnlyOrdersThatSupplyAnIntermediate() {
        publish()
        val costs = "/api/units/$plant/costs"
        assertEquals(listOf("Corte", "Montagem"), get("$costs/products/$product/versions/1/stages").toList().map { it.stringValue() })
        get("$costs/products/$product/versions/2/stages", 404)
        val id = UUID.randomUUID()
        put("$base/$id", command())
        val notIntermediate = "A OS não abastece um intermediário."
        assertEquals(notIntermediate, get("$costs/internal-orders/$id", 404)["error"].stringValue())
        val estimate = mapOf("unitCost" to "1.00", "source" to "Ensaio")
        assertEquals(notIntermediate, put("$costs/internal-orders/$id/estimate", estimate, 404)["error"].stringValue())
    }

    /** Sem `@ScopedProjection`, as gravações de Terceiros exigem da conta gerenciada a unidade inteira com todos os campos. */
    @Test fun managedOutsourcingWritesNeedTheWholeUnitWithEveryOutsourcingField() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(2))
        put("$base/$order/release")
        val clerk = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            clerk,
            group,
            System.getenv("OIDC_ISSUER"),
            clerk.toString(),
            "Expedição de terceiros",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, clerk)
        fun allow(key: String) =
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, clerk, key)
        allow("outsourcing.open")
        allow("outsourcing.write")
        val lot = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val dispatch = mapOf(
            "orderId" to order,
            "contractUnit" to "kit",
            "date" to "2026-11-27",
            "quantity" to 1,
            "partner" to "Pintura",
            "unitPrice" to "2.00",
        )
        put(lot, dispatch, 403, user(clerk))
        allow("outsourcing.data.costs")
        put(lot, dispatch, 403, user(clerk))
        allow("outsourcing.data.prices")
        assertEquals(1, put(lot, dispatch, actor = user(clerk))["quantity"].intValue())
    }

    @Test fun salesLedgersOnlyAcceptNewRowsWithTheCorrectionMessage() {
        val sales = "/api/units/$plant/sales"
        val id = UUID.randomUUID()
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 2))
        put("$sales/$id", saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 2, "channel" to "Loja", "unitPrice" to "1"))
        val dispatch = UUID.randomUUID()
        put("$sales/$id/dispatches/$dispatch", mapOf("date" to "2026-11-27", "quantity" to 1))
        val credit = mapOf("date" to "2026-11-27", "quantity" to 1, "reason" to "Acordo")
        put("$sales/$id/dispatches/$dispatch/adjustments/${UUID.randomUUID()}", credit)
        for (sql in listOf(
            "update product_sale set quantity=3 where request_id=?",
            "delete from product_sale where request_id=?",
            "update sale_dispatch set quantity=2 where sale_id=?",
            "delete from sale_dispatch where sale_id=?",
            "update sale_return_event set quantity=2 where sale_id=?",
            "delete from sale_return_event where sale_id=?",
        )) {
            val refused = assertThrows<DataAccessException>(sql) { db.update(sql, id) }
            assertTrue(refused.mostSpecificCause.message.orEmpty().contains("Lançamento só aceita inclusão; corrija por estorno"), sql)
        }
        // Da venda, só os totais e o cancelamento mudam.
        db.update("update product_sale set adjusted=adjusted where request_id=?", id)
    }

    /** A1-41 e R1-07: o lote antigo, que fixou um material no envio, continua devolvendo para ele, sem mexer no roteiro da OS. */
    @Test fun returnedIntermediateCreditsSixExactlyOnceAndLossCreditsNothing() {
        val material = item(Kind.MATERIAL, "RODA", category, unit)
        open(material, "10")
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command())
        put("$base/$order/release")
        val key = UUID.randomUUID()
        val shipment = "/api/units/$plant/outsourcing/$key"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "pieceIndex" to 0,
                "stepIndex" to 0,
                "quantity" to 10,
                "date" to "2026-11-27",
                "partner" to "Oficina",
                "unitPrice" to "1",
            ),
        )
        db.rewritingLedger("external_shipment") {
            val legacy = "update external_shipment set material_id=?,material_unit=?,step_index=null where plant_id=? and id=?"
            db.update(legacy, material, unit, plant, key)
        }
        val receipt = "$shipment/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 6, "lost" to 0, "note" to "Parcial")
        put(receipt, body)
        put(receipt, body)
        put("$shipment/returns/${UUID.randomUUID()}", body + mapOf("returned" to 0, "lost" to 4))
        balances(material, "16", "0", "16")
        assertEquals(2, get(stock(material))["movements"].size())
        assertEquals(listOf("400", "0", "0", "0"), stepsOf("$base/$order")[0].counts())
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
    }

    @Test fun externalShipmentRejectsExcessAndConflictingReplays() {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command(kits = 2))
        val root = "/api/units/$plant/outsourcing"
        val first = "$root/${UUID.randomUUID()}"
        val input = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 8,
            "date" to "2026-11-27",
            "partner" to "Empresa",
            "unitPrice" to "10",
        )
        put(first, input, 409)
        put("$base/$id/release")
        put(first, input - "pieceIndex", 400)
        assertEquals("Selecione a etapa feita pelo terceiro.", put(first, input - "stepIndex", 400)["error"].stringValue())
        put(first, input + ("contractUnit" to "metre"), 400)
        for (edit in listOf(
            mapOf("quantity" to 0),
            mapOf("pieceIndex" to -1),
            mapOf("pieceIndex" to 1),
            mapOf("stepIndex" to -1),
            mapOf("stepIndex" to 2),
            mapOf("quantity" to 1.5),
            mapOf("quantity" to 2147483648L),
            mapOf("partner" to ""),
            mapOf("partner" to "a".repeat(161)),
            mapOf("unitPrice" to "1.999"),
        )) {
            put(first, input + edit, 400)
        }
        // C4: peça da OS sem vínculo com o cadastro (OS antiga) não vai ao terceiro e fica fora das escolhas.
        val linked = db.queryForObject("select pieces from production_order where id=?", String::class.java, id)
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where id=?", id)
        assertEquals(
            "A peça Roda desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros.",
            put(first, input, 409)["error"].stringValue(),
        )
        fun registered() = get("$root/orders").single { it["id"].stringValue() == id.toString() }["pieces"][0]["registered"].booleanValue()
        assertFalse(registered())
        db.update("update production_order set pieces=? where id=?", linked, id)
        assertTrue(registered())
        assertTrue(get("$root/orders").single { it["id"].stringValue() == id.toString() }["kits"].booleanValue())
        put(first, input)
        for (edit in listOf(
            mapOf("quantity" to 7),
            mapOf("date" to "2026-11-28"),
            mapOf("partner" to "Diferente"),
            mapOf("unitPrice" to "9"),
            mapOf("stepIndex" to 1),
        )) {
            put(first, input + edit, 409)
        }
        // A1-42, R1-07 e T1-12: nada mais espera no Corte: as 2 kits × 4 rodas que esperavam lá já estão com o terceiro.
        assertEquals(
            "Nenhuma peça espera na etapa Corte desta OS.",
            put("$root/${UUID.randomUUID()}", input, 409)["error"].stringValue(),
        )
        val receive = "$first/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 8, "lost" to 0, "note" to "Retorno")
        put(receive, body + ("note" to ""), 400)
        put(receive, body + ("returned" to 0), 400)
        val early = put(receive, body + ("date" to "2026-11-26"), 409)["error"].stringValue()
        assertEquals("A data do retorno não pode ser anterior à data do envio.", early)
        put("$root/${UUID.randomUUID()}/returns/${UUID.randomUUID()}", body, 404)
        put(receive, body)
        put(receive, body + ("note" to "Outro"), 409)
        val lot = get(root)["items"].single()
        assertEquals("80.00", lot["serviceOnReturned"].stringValue())
        // A busca acha o lote pela OS (como a tela mostra) e pela peça, gravadas no envio.
        val number = "OS-" + get("$base/$id")["number"].longValue().toString().padStart(4, '0')
        assertEquals(lot, get("$root?q=$number")["items"].single())
        assertEquals("Roda · Corte", lot["piece"].stringValue())
        assertEquals(lot, get("$root?q=RODA")["items"].single())
        // Terceiro dia, T1-08: sem diferenciar acento.
        assertEquals(lot, get("$root?q=rodá")["items"].single())
    }

    @Test fun migratedPieceLotsRetainTheirOriginalLossAndSettlementMethod() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 2))
        put("$base/$order/release")
        val key = UUID.randomUUID()
        val lot = "/api/units/$plant/outsourcing/$key"
        val input = mapOf(
            "orderId" to order,
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 2,
            "date" to "2026-11-26",
            "partner" to "Oficina",
            "unitPrice" to "2",
        )
        put(lot, input)
        db.rewritingLedger("external_shipment") {
            db.update("update external_shipment set release_on_completion=false where plant_id=? and id=?", plant, key)
        }
        val supply = mapOf("date" to "2026-11-27", "quantity" to 1, "note" to "Reposição")
        put("$lot/supplements/${UUID.randomUUID()}", supply + ("note" to ""), 400)
        put("$lot/supplements/${UUID.randomUUID()}", supply, 409)
        val row = put(
            "$lot/returns/${UUID.randomUUID()}",
            mapOf(
                "date" to "2026-11-27",
                "returned" to 1,
                "lost" to 1,
                "note" to "Parcial com avaria",
            ),
        )
        assertEquals(0, row["pending"].intValue())
        assertEquals("2.00", row["serviceOnReturned"].stringValue())
        assertTrue(row["releasedOn"].isNull)
    }

    @Test fun costingDistinguishesMissingPurchasesFromZeroCosts() {
        val material = plate()
        publish(material to "0.5", times = mapOf("Corte" to 3.toBigDecimal()))
        val root = "/api/units/$plant/costs"
        assertEquals(1, get("$root/products").size())
        val path = "$root/products/$product/versions/1"
        assertEquals(2, get("$path/stages").size())
        val stages =
            listOf(mapOf("name" to "Montagem", "minutes" to "0", "rate" to "0"), mapOf("name" to "Corte", "minutes" to "3", "rate" to "10"))
        val body = mapOf(
            "method" to "last",
            "channel" to "Loja",
            "commission" to "3",
            "tax" to "0",
            "margin" to "10",
            "external" to "0",
            "stages" to stages,
        )
        fun simulate(data: Any, status: Int): JsonNode {
            val r = mvc.post("$path/simulation") {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(data)
            }.andReturn().response
            assertEquals(status, r.status, r.contentAsString)
            return json.readTree(r.contentAsString.ifEmpty { "null" })
        }
        assertTrue(simulate(body, 200)["direct"].isNull)
        for (change in listOf(
            mapOf("method" to "other"),
            mapOf("stages" to emptyList<Any>()),
            mapOf("channel" to ""),
            mapOf("channel" to "x".repeat(121)),
            mapOf("commission" to "-1"),
        )) {
            simulate(body + change, 400)
        }
        // A compra de valor zero é recusada (decisão de 11/12): o custo zero conhecido vem do preço digitado.
        put(
            "/api/units/$plant/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "1",
                "amount" to "0",
                "date" to "2026-11-27",
                "supplier" to "Fornecedor",
            ),
            400,
        )
        assertTrue(simulate(body, 200)["direct"].isNull)
        put("/api/units/$plant/purchases/prices/$material", mapOf("unitId" to unit, "unitPrice" to "0"))
        assertEquals("0.50", simulate(body, 200)["direct"].stringValue())
    }

    @Test fun filtersShiftPeriodsAndRejectsInvalidOnes() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        put(
            "$sales/${UUID.randomUUID()}",
            mapOf(
                "date" to "2026-11-27",
                "quantity" to 10,
                "unitPrice" to "3.20",
                "channel" to "Loja",
                "channelId" to channel,
                "productId" to product,
            ),
        )
        val dash = "/api/units/$plant/dashboard"
        assertEquals("2026-11-27", get("$dash?from=2026-11-27&until=2026-11-27&offset=-180").single()["date"].stringValue())
        assertTrue(get("$dash?from=2026-11-28&until=2026-11-28").isEmpty)
        get("$dash?from=2026-11-28&until=2026-11-27", 400)
        for (offset in listOf(-1081, 1081)) get("$dash?from=2026-11-27&until=2026-11-27&offset=$offset", 400)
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
    }

    @Test fun replenishmentCountsActualConsumptionInTheSelectedInterval() {
        val material = plate()
        open(material)
        publish(material to "0.3")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 10, material = material, used = "12"))
        db.rewritingLedger("stock_movement", "production_stage_report") {
            db.update("update stock_movement set occurred_at='2026-11-02 01:00:00' where plant_id=? and kind='consumption'", plant)
            db.update("update production_stage_report set occurred_at='2026-11-02 01:00:00' where plant_id=?", plant)
        }
        val date = java.time.LocalDate.parse("2026-11-01")
        val shift = get("/api/units/$plant/dashboard?from=$date&until=$date").single { it["kind"].stringValue() == "stage" }
        assertEquals("2026-11-01T22:00-03:00", shift["date"].stringValue())
        fun check(from: java.time.LocalDate, until: java.time.LocalDate, status: Int = 200) =
            get("/api/units/$plant/planning/replenishment?from=$from&until=$until&basis=available&material=$material&offset=-180", status)
        assertEquals("12", check(date, date)["consumed"].stringValue())
        assertFalse(check(date, date)["reorder"].booleanValue())
        val local = "/api/units/$plant/planning/replenishment?from=$date&until=$date&material=$material"
        assertEquals("12", get(local)["consumed"].stringValue())
        assertEquals("0", get("$local&offset=0")["consumed"].stringValue())
        assertEquals("0", check(date.plusDays(1), date.plusDays(2))["consumed"].stringValue())
        assertEquals("0", check(date.minusDays(2), date.minusDays(1))["consumed"].stringValue())
        assertEquals("A data final vem antes da inicial.", check(date.plusDays(1), date, 400)["error"].stringValue())
        // ADR 0016: o limite digitado no simulador tem no máximo duas casas.
        assertEquals("12", get("$local&threshold=12.5")["consumed"].stringValue())
        assertEquals("Informe no máximo 2 casas decimais.", get("$local&threshold=12.125", 400)["error"].stringValue())
    }

    @Test fun replenishmentWithoutOffsetUsesTheFactoryCalendar() {
        db.update("insert into plant_calendar(plant_id,time_zone) values(?,?)", plant, "UTC")
        val material = plate()
        open(material)
        publish(material to "0.3")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 10, material = material, used = "12"))
        db.rewritingLedger("stock_movement", "production_stage_report") {
            db.update("update stock_movement set occurred_at='2026-11-02 01:00:00' where plant_id=? and kind='consumption'", plant)
        }
        fun consumed(day: String) =
            get("/api/units/$plant/planning/replenishment?from=$day&until=$day&material=$material")["consumed"].stringValue()
        assertEquals("0", consumed("2026-11-01"))
        assertEquals("12", consumed("2026-11-02"))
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

    /** Conclui todas as etapas da OS liberada: a conferência só aceita o que a última etapa terminou (auditoria N1). */
    private fun finishRouting(order: String, reported: Int = 0) {
        val detail = get(order)
        val units = detail["quantity"].intValue()
        detail["pieces"].forEachIndexed { piece, line ->
            for (step in 0 until line["steps"].size()) {
                val first = if (piece == 0 && step == 0) reported else 0
                put("$order/reports/${UUID.randomUUID()}", work(piece, step, units * line["perKit"].intValue() - first))
            }
        }
    }

    /** O apontamento de quem não iniciou a etapa: leva quanto tempo levou (início e fim da tarefa). */
    private fun work(piece: Int = 0, step: Int = 0, quantity: Int = 1, material: UUID? = null, used: String = "1") = mapOf(
        "pieceIndex" to piece,
        "stepIndex" to step,
        "quantity" to quantity,
        "consumption" to material?.let { mapOf("materialId" to it, "quantity" to used) },
        TOOK,
    )

    @Test fun reportsOnlyAvailablePiecesInTheirPublishedRoute() {
        val secondPiece = item(Kind.PART, "Eixo")
        val sheet = Sheet(
            listOf(
                PieceLine(wheel, 4, listOf(RouteStep("Corte"), RouteStep("Montagem"))),
                PieceLine(secondPiece, 1, listOf(RouteStep("Corte"))),
            ),
            emptyList(),
        )
        val engineering = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, engineering, engineering.revision, Actor("teste", "Engenharia"))
        val order = "$base/${UUID.randomUUID()}"
        fun post(body: Any, status: Int = 200) = put("$order/reports/${UUID.randomUUID()}", body, status)
        put(order, command(kits = 2))
        assertTrue(get("$base/kanban").isEmpty)
        get("$order/execution", 409)
        post(work(), 409)
        put("$order/release")
        val before = get("$order/execution")
        assertTrue(before["reports"].isEmpty)
        assertEquals("8", before["pieces"][0]["total"].stringValue())
        assertEquals("2", before["pieces"][1]["total"].stringValue())
        assertEquals(before, get("$base/kanban").single())
        post(work(step = 1), 409)
        post(work(quantity = 9), 409)
        val partial = post(work(quantity = 3))
        assertEquals("5", partial["pieces"][0]["steps"][0]["available"].stringValue())
        assertEquals("3", partial["pieces"][0]["steps"][1]["available"].stringValue())
        post(work(step = 1, quantity = 4), 409)
        post(work(step = 1, quantity = 2))
        post(work(quantity = 5))
        post(work(step = 1, quantity = 6))
        val complete = post(work(piece = 1, quantity = 2))
        assertEquals(5, complete["reports"].size())
        assertEquals("8", complete["pieces"][0]["steps"][1]["completed"].stringValue())
        assertEquals("0", complete["pieces"][1]["steps"][0]["available"].stringValue())
        assertEquals(1, complete["reports"][0]["pieceIndex"].intValue())
        assertEquals(complete, get("$base/kanban").single())
        assertEquals("released", get(order)["status"].stringValue())
    }

    @Test fun rejectsInvalidConsumptionAndScopesStageReporting() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val order = "$base/${UUID.randomUUID()}"
        put(order, command())
        put("$order/release")
        val report = "$order/reports/${UUID.randomUUID()}"
        val before = get("$order/execution")
        for (bad in listOf(0, -1, "2", 0.5, 2147483648L)) put(report, work() + ("quantity" to bad), 400)
        for (bad in listOf(work(piece = -1), work(piece = 1), work(step = -1), work(step = 2))) put(report, bad, 400)
        for (bad in listOf(-12, "-0", "0", "-", "12,1", "1.1234567", "-1.1234567", "1000000000000")) {
            put(report, work() + ("consumption" to mapOf("materialId" to plates, "quantity" to bad)), 400)
        }
        // ADR 0016: o ajuste digitado tem no máximo duas casas, perda ou sobra.
        for (typed in listOf("1.125", "-1.125")) {
            val refused = put(report, work() + ("consumption" to mapOf("materialId" to plates, "quantity" to typed)), 400)
            assertEquals("Informe no máximo 2 casas decimais.", refused["error"].stringValue())
        }
        put(report, work(material = UUID.randomUUID()), 409)
        // Composição, 7.3: a sobra é o ajuste negativo; na OS sem baixa automática não há do que descontar.
        put(report, work(material = plates, used = "-12"), 409)
        val unknown = "$base/${UUID.randomUUID()}"
        get("$unknown/execution", 404)
        put("$unknown/reports/${UUID.randomUUID()}", work(), 404)
        val otherPlant = "other-$plant"
        db.update("insert into plant(id,group_id,name) values(?,?,?)", otherPlant, group, otherPlant)
        assertTrue(get("/api/units/$otherPlant/production-orders/kanban").isEmpty)
        get(order.replace(plant, otherPlant) + "/execution", 404)
        put(report.replace(plant, otherPlant), work(), 404)
        val reader = UUID.randomUUID()
        val role = "work-reader-$reader"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            reader,
            group,
            System.getenv("OIDC_ISSUER"),
            reader.toString(),
            "Consulta",
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into role_action values(?,'production.read')", role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, reader, role, plant)
        val viewer = user(reader)
        assertEquals(before, get("$base/kanban", actor = viewer).single())
        put(report, work(material = plates), 403, viewer)
        db.update("insert into role_action values(?,'production.report')", role)
        db.update("delete from role_action where role_id=? and action='production.read'", role)
        put(report, work(material = plates), 403, viewer)
        get("$order/execution", 403, viewer)
        get("$base/kanban", 403, viewer)
        assertEquals(before, get("$order/execution"))
        balances(plates, "100", "30", "70")
        val posted = put(report, work(material = plates, used = "12.0"))
        assertEquals(posted, put(report, work(material = plates, used = "12.000000")))
        put(report, work(material = plates, used = "11"), 409)
        put(report, work(quantity = 2, material = plates, used = "12"), 409)
        put(report, work(), 409)
        assertEquals(posted, get("$order/execution"))
        balances(plates, "88", "18", "70")
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun competingStageReportsCannotOverdrawOrDuplicate() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val order = "$base/${UUID.randomUUID()}"
        put(order, command())
        put("$order/release")
        val reports = "$order/reports"
        val retry = "$reports/${UUID.randomUUID()}"
        fun race(paths: List<String>, body: Any): List<Int> {
            val barrier = CyclicBarrier(paths.size)
            return Executors.newFixedThreadPool(paths.size).use { pool ->
                pool.invokeAll(
                    paths.map { path ->
                        Callable {
                            barrier.await(10, TimeUnit.SECONDS)
                            mvc.put(path) {
                                with(admin)
                                contentType = MediaType.APPLICATION_JSON
                                content = json.writeValueAsString(body)
                            }
                                .andReturn().response.status
                        }
                    },
                ).map { it.get(20, TimeUnit.SECONDS) }.sorted()
            }
        }
        assertEquals(listOf(200, 200), race(listOf(retry, retry), work(quantity = 300, material = plates, used = "12")))
        balances(plates, "88", "18", "70")
        val paths = List(2) { "$reports/${UUID.randomUUID()}" }
        assertEquals(listOf(200, 409), race(paths, work(quantity = 90)))
        val result = get("$order/execution")
        assertEquals("390", result["pieces"][0]["steps"][0]["completed"].stringValue())
        assertEquals(2, result["reports"].size())
    }

    /**
     * Composição, 7.2, e Economia: o que passa da reserva sai do saldo livre e, sem ele, deixa o estoque negativo. Dois
     * apontamentos de OS diferentes disputam a última placa livre, cada um baixando 31 placas com 30 reservadas. A trava da
     * conta serializa: um leva a placa, o outro deixa o estoque em -1, e nenhuma baixa se perde.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun reportsRacingForTheLastFreePlateAreSerialized() {
        val plates = plate()
        open(plates, "61")
        publish(plates to "0.30")
        val orders = List(2) { "$base/${UUID.randomUUID()}" }
        orders.forEach {
            put(it, command())
            put("$it/release")
        }
        balances(plates, "61", "60", "1")
        val reports = orders.map { "$it/reports/${UUID.randomUUID()}" to work(material = plates, used = "31") }
        assertEquals(listOf(200, 200), raced(*reports.toTypedArray()))
        balances(plates, "-1", "0", "-1")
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
     * Economia, encerramento: a OS reservou 30 placas e 5 colas e apontou 12 placas. A perda de 1 placa sai da reserva e as 17
     * que sobram voltam ao livre; a perda de 7 colas leva as 5 reservadas e deixa o estoque em -2, com alerta. A repetição não
     * baixa de novo e o fato sai uma vez.
     */
    @Test fun closureWritesOffLossesThenReturnsTheRest(events: ApplicationEvents) {
        val plates = plate()
        val glue = plate()
        open(plates)
        open(glue, "5")
        publish(plates to "0.30", glue to "0.05")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(material = plates, used = "12"))
        val loss = { material: UUID, quantity: String -> mapOf("materialId" to material, "quantity" to quantity) }
        val closure = mapOf("reason" to "Fim do lote", "materials" to listOf(loss(plates, "1"), loss(glue, "7")))
        for ((typed, message) in listOf("0.125" to "Informe no máximo 2 casas decimais.", "0" to "Informe uma perda positiva.")) {
            val refused = put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to listOf(loss(plates, typed))), 400)
            assertEquals(message, refused["error"].stringValue())
        }
        val twice = put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to List(2) { loss(plates, "1") }), 409)
        assertEquals("Material repetido no encerramento.", twice["error"].stringValue())
        put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to listOf(loss(UUID.randomUUID(), "1"))), 409)
        balances(plates, "88", "18", "70")

        assertEquals("closed", put("$path/closure", closure)["status"].stringValue())
        put("$path/closure", closure)

        balances(plates, "87", "0", "87")
        balances(glue, "-2", "0", "-2")
        assertTrue(negative.alerts(PlantId(plant)).any { it.materialId == glue })
        assertEquals("-1", get(stock(plates))["movements"].single { it["reportId"]?.asString() == id.toString() }["quantity"].stringValue())
        val stored = db.queryForList(
            "select material_id,planned,actual from production_closure_material where plant_id=? and order_id=?",
            plant,
            id,
        ).associate { row -> row["material_id"].toString() to listOf("planned", "actual").map { row[it].toString() } }
        assertEquals(mapOf(plates.toString() to listOf("0.000000", "1.000000"), glue.toString() to listOf("0.000000", "7.000000")), stored)
        assertEquals(1, events.stream(OrderClosed::class.java).filter { it.orderId == id }.count())
    }

    /** A repetição do encerramento só vale com os mesmos dados: outra perda é recusada, e o estoque fica como estava. */
    @Test fun repeatingAClosureWithOtherLossesIsRefused() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val path = releasedPath()
        fun closure(vararg lost: String) =
            mapOf("reason" to "Fim do lote", "materials" to lost.map { mapOf("materialId" to plates, "quantity" to it) })
        put("$path/closure", closure())
        val before = get(stock(plates))
        assertEquals("Esta OS já foi encerrada com outros dados.", put("$path/closure", closure("2"), 409)["error"].stringValue())
        assertEquals(before, get(stock(plates)))
        balances(plates, "100", "0", "100")
    }

    /** No intermediário, a repetição que informa outro custo total também é recusada, e o custo gravado fica. */
    @Test fun repeatingAClosureWithAnotherTotalIsRefused() {
        val plates = plate()
        open(plates)
        val path = releasedIntermediate(plates)
        val closure = mapOf("reason" to "Fim do lote", "totalCost" to "300.00")
        put("$path/closure", closure)
        val refused = put("$path/closure", closure + ("totalCost" to "299.00"), 409)
        assertEquals("Esta OS já foi encerrada com outros dados.", refused["error"].stringValue())
        assertEquals("300.00", get(costsOf(path))["finalTotal"].stringValue())
    }

    /** A repetição com o mesmo motivo, as mesmas perdas e o mesmo custo, ou sem informar o custo, devolve a OS sem gravar nada. */
    @Test fun repeatingTheSameClosureChangesNothing(events: ApplicationEvents) {
        val plates = plate()
        open(plates)
        val path = releasedIntermediate(plates)
        val lost = listOf(mapOf("materialId" to plates, "quantity" to "2"))
        val closure = mapOf("reason" to "Fim do lote", "materials" to lost, "totalCost" to "300.00")
        val closed = put("$path/closure", closure)
        val before = get(stock(plates)) to get(costsOf(path))
        assertEquals(closed, put("$path/closure", closure))
        assertEquals(closed, put("$path/closure", closure - "totalCost"))
        assertEquals(before, get(stock(plates)) to get(costsOf(path)))
        balances(plates, "98", "0", "98")
        val id = path.substringAfterLast('/')
        val audited = db.queryForObject(
            "select count(*) from access_audit where action='production.close' and target=?",
            Int::class.java,
            "$plant/$id",
        )
        assertEquals(1, audited)
        assertEquals(1, events.stream(OrderClosed::class.java).filter { it.orderId.toString() == id }.count())
    }

    private fun costsOf(order: String) = "/api/units/$plant/costs/internal-orders/${order.substringAfterLast('/')}"

    private fun releasedPath(body: Map<String, Any> = command()): String = "$base/${UUID.randomUUID()}".also {
        put(it, body)
        put("$it/release")
    }

    /** Uma OS liberada e já estimada de um produto que abastece um intermediário e leva 1 [material] por unidade. */
    private fun releasedIntermediate(material: UUID): String {
        val producer = item(Kind.PRODUCT, "Placa interna")
        val sheet = Sheet(
            listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))),
            listOf(MaterialLine(material, unit, java.math.BigDecimal.ONE)),
            StockOutput(plate(), unit),
        )
        val draft = sheets.create(GroupId(group), producer, sheet)
        sheets.publishIn(db, plant, GroupId(group), producer, draft, draft.revision, Actor("teste", "Engenharia"))
        return releasedPath(mapOf("productId" to producer, "version" to 1, "quantity" to 10)).also {
            put("${costsOf(it)}/estimate", mapOf("unitCost" to "4.00", "source" to "Ficha de custo do ensaio"))
        }
    }

    /** Sem perdas, o encerramento só devolve a reserva restante, como antes da conferência. */
    @Test fun closureWithoutMaterialsBehavesAsToday() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to emptyList<Any>()))
        balances(plates, "100", "0", "100")
        assertEquals(0, db.queryForObject("select count(*) from production_closure_material where order_id=?", Int::class.java, id))
    }

    /**
     * Economia: 1 placa além do previsto no Corte e 1 perdida no encerramento, a R$ 8, são R$ 16 de excesso. Quem não vê os
     * custos das OS recebe as quantidades sem R$; quem alcança só um setor não encontra a OS.
     */
    @Test fun consumptionSummaryShowsMoneyOnlyToWhoSeesCosts() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        put("/api/units/$plant/purchases/prices/$plates", mapOf("unitId" to unit, "unitPrice" to "8"))
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(material = plates, used = "1"))
        put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to listOf(mapOf("materialId" to plates, "quantity" to "1"))))
        val summary = get("$path/consumption")
        assertEquals(listOf("0.00", "16.00", "-16.00"), listOf("saving", "excess", "net").map { summary[it].stringValue() })
        val usage = summary["materials"].single()
        assertEquals(listOf(plates.toString(), "16.00", "false"), listOf("materialId", "amount", "uncosted").map { usage[it].asString() })
        val steps = usage["steps"].values().map { listOf(it["stage"].stringValue(), it["amount"].stringValue()) }
        assertEquals(listOf(listOf("Corte", "8.00"), listOf("Encerramento", "8.00")), steps)
        assertTrue(usage["steps"].last()["pieceIndex"].isNull)
        assertEquals("1", usage["steps"].last()["actual"].stringValue())

        val member = UUID.randomUUID()
        val operator = user(member)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            System.getenv("OIDC_ISSUER"),
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, "cut", "Corte")
        fun allow(key: String, sector: String? = null) = db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
            plant,
            member,
            key,
            sector,
        )
        get("$path/consumption", 403, operator)
        allow("orders.open", "cut")
        get("$path/consumption", 404, operator)
        allow("orders.open")
        val hidden = get("$path/consumption", actor = operator)
        assertTrue(listOf("saving", "excess", "net").all { hidden[it].isNull })
        val material = hidden["materials"].single()
        assertTrue(material["amount"].isNull && material["steps"].all { it["amount"].isNull })
        assertEquals(usage["actual"], material["actual"])
        allow("orders.data.costs")
        assertEquals("-16.00", get("$path/consumption", actor = operator)["net"].stringValue())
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

    private fun race(first: String, second: String): List<Int> {
        val barrier = CyclicBarrier(2)
        return Executors.newFixedThreadPool(2).use { pool ->
            pool.invokeAll(
                listOf(first, second).map { path ->
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put("$path/release") { with(admin) }.andReturn().response.status
                    }
                },
            ).map { it.get(20, TimeUnit.SECONDS) }.sorted()
        }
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

    @Test fun limitsOrdersToFactoryAndRequiresSeparateGrants() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        val draft = put(path, command())
        val reader = UUID.randomUUID()
        val role = "reader-$reader"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            reader,
            group,
            System.getenv("OIDC_ISSUER"),
            reader.toString(),
            "Consulta",
        )
        db.update("insert into job_role values(?,?)", role, role)
        db.update("insert into role_action values(?,'production.read')", role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, reader, role, plant)
        val viewer = user(reader)
        assertEquals(draft, get(path, actor = viewer))
        put(path, command(), 403, viewer)
        put("$path/release", status = 403, actor = viewer)
        db.update("insert into role_action values(?,'production.create')", role)
        put(path, command(), actor = viewer)
        put("$path/release", status = 403, actor = viewer)
        db.update("insert into role_action values(?,'production.release')", role)
        db.update("delete from role_action where role_id=? and action='production.read'", role)
        get(path, 403, viewer)
        get("$base/products", 403, viewer)
        get(base, 403, viewer)
        put(path, command(), 403, viewer)
        put("$path/release", status = 403, actor = viewer)
        val other = "second-$plant"
        db.update("insert into plant(id,group_id,name) values(?,?,?)", other, group, other)
        val there = "/api/units/$other/production-orders"
        assertTrue(get(there)["items"].isEmpty)
        get("$there/$id", 404)
        put("$there/$id/release", status = 404)
        put("$there/$id", command())
        put("$there/$id/release", status = 409)
        balances(plates, "100", "0", "100")
        val regional = user(UUID.fromString("00000000-0000-4000-8000-000000000006"))
        get(path, 403, regional)
        assertTrue(
            get("/api/units/birigui/production-orders/products", actor = regional).none {
                it["productId"].stringValue() ==
                    product.toString()
            },
        )
        put("/api/units/birigui/production-orders/$id", command(), 403, regional)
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
