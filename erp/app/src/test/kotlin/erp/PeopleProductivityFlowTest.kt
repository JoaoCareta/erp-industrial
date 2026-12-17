package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.productivity.api.StageOutput
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.springframework.test.web.servlet.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Do apontamento ao total de cada pessoa (ADR 0024). A OS é de 1.000 kits de 1 peça, com 1,50 min de corte e 0,50 min de pintura
 * na peça, e 3 min de embalagem por kit no roteiro do produto.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PeopleProductivityFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val output: StageOutput,
) {
    private val direction = UUID.randomUUID()
    private val first = UUID.randomUUID()
    private val second = UUID.randomUUID()
    private val group = GroupId("people-group-$direction")
    private val plant = "people-plant-$direction"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val unit = "/api/units/$plant"
    private val admin = user(direction)
    private val order = UUID.randomUUID()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.now(zone)
    private val monday = today.minusDays(5)
    private val tuesday = monday.plusDays(1)

    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }

    private fun step(name: String, sector: String, minutes: String) =
        RouteStep(name, sector, listOf(StepParameter(ParameterKind.TIME, "Tempo", minutes = minutes.toBigDecimal())))

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group.value, plant)
        for (sector in listOf("laser", "pintura", "embalagem")) {
            db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, sector, "Setor $sector")
        }
        for ((id, name) in mapOf(direction to "Direção", first to "Pessoa Um", second to "Pessoa Dois")) person(id, name)
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, direction)
        val route = listOf(step("Corte", "laser", "1.50"), step("Pintura", "pintura", "0.50"))
        val sheet = Sheet(
            listOf(PieceLine(item(Kind.PART, "Chassi"), 1, route)),
            emptyList(),
            productSteps = listOf(step("Embalar", "embalagem", "3")),
        )
        val product = item(Kind.PRODUCT, "Vila")
        val draft = sheets.create(group, product, sheet)
        sheets.publishIn(db, plant, group, product, draft, draft.revision, Actor("teste", "Direção"))
        ask(HttpMethod.PUT, "$unit/production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to 1000))
        ask(HttpMethod.PUT, "$unit/production-orders/$order/release")
    }

    private fun person(id: UUID, name: String) =
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group.value, issuer, id.toString(), name)

    private fun item(kind: Kind, name: String) =
        catalog.save(group, kind, ItemInput(UUID.randomUUID().toString(), name, "contagem"), null).id

    private fun ask(method: HttpMethod, path: String, body: Any? = null, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.request(method, path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    /** O que [who] apontou em [day] às [time], hora da fábrica: a tela só grava com a hora de agora. */
    private fun report(
        who: UUID,
        day: LocalDate,
        good: Int,
        lost: Int = 0,
        stage: Pair<Int, Int> = CUT,
        time: LocalTime = LocalTime.NOON,
        worked: Int? = null,
        typed: Boolean = false,
    ) = UUID.randomUUID().also { id ->
        db.update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,lost,actor_name,
                actor_issuer,actor_subject,occurred_at,started_at,worked_minutes,worked_typed)
                values(?,?,?,?,?,?,?,(select name from account where id=?),?,?,?,?,?,?)""",
            plant,
            order,
            id,
            stage.first,
            stage.second,
            good,
            lost,
            who,
            issuer,
            who.toString(),
            day.atTime(time).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
            day.atTime(time).minusMinutes(worked?.toLong() ?: 0).takeUnless { worked == null || typed }
                ?.atZone(zone)?.withZoneSameInstant(ZoneOffset.UTC)?.toLocalDateTime(),
            worked,
            typed,
        )
    }

    /** A correção do administrador: a mais recente de cada apontamento vale. */
    private fun fix(report: UUID, minutes: Int) = db.update(
        """insert into production_report_worked_fix(plant_id,order_id,request_id,report_id,minutes,actor_name,actor_issuer,actor_subject,
            occurred_at) values(?,?,?,?,?,'Direção',?,?,utc_timestamp(6))""",
        plant,
        order,
        UUID.randomUUID(),
        report,
        minutes,
        issuer,
        direction.toString(),
    )

    private fun reverse(report: UUID) =
        ask(HttpMethod.PUT, "$unit/production-orders/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))

    /** O que a Produção entrega, por dia. */
    private fun done(from: LocalDate = monday, until: LocalDate = today) =
        output.done(PlantId(plant), from, until).sortedWith(compareBy({ it.day }, { it.good }))

    /** 23h30 de segunda e 0h10 de terça em São Paulo são o mesmo dia em UTC, e dois na fábrica. */
    @Test fun eachReportCarriesWhoMadeItAndThePlantDay() {
        report(first, monday, 10, time = LocalTime.of(23, 30))
        report(second, tuesday, 20, lost = 2, time = LocalTime.of(0, 10))
        assertEquals(
            listOf(listOf("$first", "Pessoa Um", monday, 10L, 0L), listOf("$second", "Pessoa Dois", tuesday, 20L, 2L)),
            done().map { listOf(it.person.id, it.person.name, it.day, it.good, it.lost) },
        )
        assertEquals(listOf(10L), done(until = monday).map { it.good })
    }

    /** O nome é o do apontamento mais recente, em todas as linhas da pessoa: quem muda de nome segue numa linha só. */
    @Test fun thePersonKeepsOneNameEvenAfterARename() {
        report(first, monday, 10)
        db.update("update account set name='Pessoa Um Silva' where id=?", first)
        report(first, tuesday, 20)
        db.update("update account set name='Pessoa Um Silva' where id=?", second)
        report(second, tuesday, 30)
        fun people() = done().map { it.person.id to it.person.name }
        val renamed = listOf("$first", "$first", "$second").map { it to "Pessoa Um Silva" }
        assertEquals(renamed, people())
        db.update("update account set active=false,removed_at=utc_timestamp(6) where id=?", second)
        assertEquals(renamed.dropLast(1) + ("$second" to "Pessoa Um Silva (Removido)"), people())
    }

    @Test fun aReversedReportLeavesWithItsDay() {
        report(first, monday, 20)
        reverse(report(first, tuesday, 10))
        assertEquals(listOf(monday to 20L), done().map { it.day to it.good })
    }

    /** Dá a [who] as permissões [keys] no [sector]; sem setor, na fábrica inteira. */
    private fun grant(who: UUID, vararg keys: String, sector: String? = null): RequestPostProcessor {
        db.update("insert ignore into user_policy(plant_id,account_id) values(?,?)", plant, who)
        for (key in keys) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
                plant,
                who,
                key,
                sector,
            )
        }
        return user(who)
    }

    private fun productivity(actor: RequestPostProcessor = admin) =
        ask(HttpMethod.GET, "$unit/productivity?from=$monday&until=$today", actor = actor)

    private fun JsonNode.numbers() = listOf("good", "lost", "days", "averagePerDay", "producedMinutes", "untimed").map { path(it).asInt() }

    /** A linha de cada pessoa com os setores dela: nome, números e setores. */
    private fun people(report: JsonNode) = report.path("people").values().associate { row ->
        row.path("name").asString() to (row.path("output").numbers() to row.path("sectors").values().map { it.path("sectorId").asString() })
    }

    /** O Corte e a Pintura da peça e a Embalagem, que é do roteiro do produto e conta em kits. */
    @Test fun eachPersonHasTheirTotalsWithTheSectorsOfTheStages() {
        report(first, monday, 100, 3)
        report(first, tuesday, 40, stage = PAINT)
        report(second, tuesday, 10, stage = PACK)
        reverse(report(second, today, 5, stage = PACK))
        assertEquals(
            mapOf(
                "Pessoa Um" to (listOf(140, 3, 2, 70, 170, 0) to listOf("laser", "pintura")),
                "Pessoa Dois" to (listOf(10, 0, 1, 10, 30, 0) to listOf("embalagem")),
            ),
            people(productivity()),
        )
        val ids = productivity().path("people").values().map { it.path("id").asString() }
        assertEquals(listOf("$second", "$first"), ids, "Embalagem vem antes de laser")
    }

    /** Sem a caixa dos nomes, o relatório continua como era; com ela, vêm as pessoas. */
    @Test fun whoLacksTheBoxGetsNoPeople() {
        report(first, monday, 100)
        val leader = grant(second, "productivity.open")
        val report = productivity(leader)
        assertEquals(listOf("laser"), report.path("rows").values().map { it.path("sectorId").asString() })
        assertTrue(report.has("people") && report.path("people").isNull, report.toString())
        grant(second, "productivity.data.people")
        assertEquals(setOf("Pessoa Um"), people(productivity(leader)).keys)
    }

    /** Quem vê um setor só recebe a parte dele: nem o outro setor da pessoa, nem quem só trabalhou no outro. */
    @Test fun whoSeesOneSectorGetsOnlyThatPart() {
        report(first, monday, 100)
        report(first, tuesday, 40, stage = PAINT)
        report(second, monday, 7, stage = PAINT)
        val report = productivity(grant(second, *VIEW, sector = "laser"))
        assertEquals(listOf("laser"), report.path("rows").values().map { it.path("sectorId").asString() })
        assertEquals(mapOf("Pessoa Um" to (listOf(100, 0, 1, 100, 150, 0) to listOf("laser"))), people(report))
    }

    private fun reports(
        who: UUID,
        query: String = "",
        status: Int = 200,
        actor: RequestPostProcessor = admin,
        from: LocalDate = monday,
        until: LocalDate = today,
    ) = ask(HttpMethod.GET, "$unit/productivity/people/$who/reports?from=$from&until=$until$query", status = status, actor = actor)

    private fun JsonNode.items() = path("items").values().map { item ->
        listOf("piece", "stage", "sectorId").map { item.path(it).asString() } + listOf("good", "lost").map { item.path(it).asInt() }
    }

    /** A lista é a conta da linha aberta: do mais recente ao mais antigo, sem o estornado e sem o de outra pessoa. */
    @Test fun theListMakesTheRow() {
        report(first, monday.minusDays(1), 1)
        val oldest = report(first, monday, 100, 3)
        report(first, tuesday, 40, stage = PAINT)
        report(first, today, 10, 2, stage = PACK)
        reverse(report(first, today, 5, stage = PACK))
        report(second, today, 9)
        val list = reports(first)
        val rows = listOf(
            listOf("Vila", "Embalar", "embalagem", 10, 2),
            listOf("Chassi", "Pintura", "pintura", 40, 0),
            listOf("Chassi", "Corte", "laser", 100, 3),
        )
        assertEquals(rows, list.items())
        assertTrue(list.path("next").isNull)
        val last = list.path("items").values().last()
        assertEquals(listOf("$oldest", "${monday}T15:00:00Z"), listOf("id", "occurredAt").map { last.path(it).asString() })
        val (good, lost) = people(productivity()).getValue("Pessoa Um").first
        assertEquals(listOf(good, lost), listOf(150, 5))
        assertEquals(listOf(listOf("Chassi", "Corte", "laser", 100, 3)), reports(first, until = monday).items())
    }

    /**
     * O tempo medido, a eficiência e a lista: a correção mais recente vale na soma e o apontamento corrigido conta como medido; o
     * antigo, sem tempo, fica fora; o informado é contado à parte.
     */
    @Test fun theMeasuredTimeAndTheEfficiencyCountTheFixes() {
        val measured = report(first, monday, 100, worked = 100)
        val typed = report(first, tuesday, 60, worked = 500, typed = true)
        fix(typed, 70)
        fix(typed, 60)
        report(first, tuesday, 10)
        val output = productivity().path("people").values().single().path("output")
        assertEquals(
            listOf("160", "150", "1", "1"),
            listOf("measuredMinutes", "efficiency", "typed", "unmeasured").map { output.path(it).toString() },
        )
        val items = reports(first).path("items").values()
        val fields = listOf("workedMinutes", "typed", "fixed")
        assertEquals(
            listOf(listOf("null", "false", "false"), listOf("60", "true", "true"), listOf("100", "false", "false")),
            items.map { item -> fields.map { item.path(it).toString() } },
        )
        assertEquals(listOf("null", "null", "\"${monday}T13:20:00Z\""), items.map { it.path("startedAt").toString() })
        assertEquals(listOf(measured), listOf(UUID.fromString(items.last().path("id").asString())))
    }

    @Test fun theSectorFilterNarrowsTheList() {
        report(first, monday, 100)
        report(first, tuesday, 40, stage = PAINT)
        val painted = listOf(listOf("Chassi", "Pintura", "pintura", 40, 0))
        assertEquals(painted, reports(first, "&sector=pintura").items())
        val leader = grant(second, *VIEW, sector = "pintura")
        assertEquals(painted, reports(first, actor = leader).items())
        assertEquals(emptyList<List<Any>>(), reports(first, "&sector=laser", actor = leader).items())
    }

    /** 101 apontamentos dão 100 e 1, e o que chega entre as duas leituras não repete nem esconde nenhum. */
    @Test fun theListIsPagedWithoutRepeating() {
        for (piece in 1..PAGE + 1) report(first, monday, piece)
        val newest = reports(first)
        report(first, today, 500)
        val oldest = reports(first, "&after=${newest.path("next").asString()}")
        assertEquals((PAGE + 1 downTo 2).toList(), newest.items().map { it[GOOD] })
        assertEquals(listOf(1), oldest.items().map { it[GOOD] })
        assertTrue(oldest.path("next").isNull)
    }

    /** A página é só do setor: cheia, e sem deixar ver que a pessoa tem mais apontamentos em outro. */
    @Test fun theOtherSectorNeitherFillsNorShowsInThePage() {
        for (piece in 1..PAGE + 1) report(first, monday, piece, stage = PAINT)
        repeat(PAGE + 1) { report(first, tuesday, 1) }
        val leader = grant(second, *VIEW, sector = "pintura")
        for ((query, actor) in listOf("&sector=pintura" to admin, "" to leader)) {
            val newest = reports(first, query, actor = actor)
            assertEquals((PAGE + 1 downTo 2).toList(), newest.items().map { it[GOOD] })
            val oldest = reports(first, "$query&after=${newest.path("next").asString()}", actor = actor)
            assertEquals(listOf(1), oldest.items().map { it[GOOD] })
            assertTrue(oldest.path("next").isNull)
        }
        val packer = UUID.randomUUID().also { person(it, "Pessoa Três") }
        val packed = reports(first, actor = grant(packer, *VIEW, sector = "embalagem"))
        assertTrue(packed.items().isEmpty() && packed.path("next").isNull)
    }

    /** As etapas vão ao banco em lotes, e a página junta os lotes sem perder a ordem. */
    @Test fun manyStagesComeInOnePage() {
        report(first, monday, 1)
        for (step in 1..IN_CHUNK + PAGE / 2) report(first, tuesday, step, stage = 0 to step + 1)
        val newest = output.reportsOf(PlantId(plant), first.toString(), monday, tuesday, null) { it == null }
        assertEquals((IN_CHUNK + PAGE / 2L downTo IN_CHUNK - PAGE / 2 + 1L).toList(), newest.items.map { it.good })
        val following = output.reportsOf(PlantId(plant), first.toString(), monday, tuesday, newest.next) { it == null }
        assertEquals(IN_CHUNK - PAGE / 2L, following.items.first().good)
    }

    @Test fun whoLacksTheBoxIsRefused() {
        report(first, monday, 100)
        reports(first, status = 403, actor = grant(second, "productivity.open"))
        reports(first, status = 403, actor = user(first))
        val denied = db.queryForList("select action from access_audit where plant_id=? and result='denied'", String::class.java, plant)
        assertEquals(listOf("productivity.data.people", "productivity.data.people"), denied)
    }

    @Test fun theListRefusesAWrongCursorAndDoesNotTellWhoExists() {
        for (cursor in listOf("x~y", "x")) {
            assertEquals("Página inválida.", reports(first, "&after=$cursor", status = 400).path("error").asString())
        }
        assertEquals(
            "O período máximo é de 1 ano.",
            reports(first, status = 400, from = today.minusYears(1).minusDays(1)).path("error").asString(),
        )
        assertEquals(emptyList<List<Any>>(), reports(UUID.randomUUID()).items())
    }

    private companion object {
        const val PAGE = 100
        const val GOOD = 3
        val CUT = 0 to 0
        val PAINT = 0 to 1
        val PACK = 1 to 0
        val VIEW = arrayOf("productivity.open", "productivity.data.people")
    }
}
