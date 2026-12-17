package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Do horário da equipe em Permissões à porcentagem do setor. A OS é de 100 kits de 4 peças, com 1,50 min de corte e pintura sem
 * tempo em cada peça, e 3 min de embalagem por kit no roteiro do produto. O laser trabalha 8 h por dia, todos os dias.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProductivityFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
) {
    private val account = UUID.randomUUID()
    private val group = GroupId("productivity-group-$account")
    private val plant = "productivity-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val unit = "/api/units/$plant"
    private val admin = user(account)
    private val order = UUID.randomUUID()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.now(zone)
    private val week = listOf(1, 2, 3, 4, 5, 6, 7)

    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }

    private fun step(name: String, sector: String?, minutes: String? = null) = RouteStep(
        name,
        sector,
        listOfNotNull(minutes?.let { StepParameter(ParameterKind.TIME, "Tempo", minutes = it.toBigDecimal()) }),
    )

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group.value, plant)
        for (sector in listOf("laser", "pintura", "embalagem")) {
            db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, sector, "Setor $sector")
        }
        person(account, "Direção")
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, account)
        // A linha do formato antigo guarda o tempo por kit: 6 min para as 4 peças.
        val route = listOf(step("Corte", "laser", "6"), step("Pintura", "pintura"))
        val sheet = Sheet(
            listOf(PieceLine(item(Kind.PART, "Chassi"), 4, route)),
            emptyList(),
            productSteps = listOf(step("Embalar", "embalagem", "3")),
        )
        val product = item(Kind.PRODUCT, "Vila")
        val draft = sheets.create(group, product, sheet)
        sheets.publishIn(db, plant, group, product, draft, draft.revision, Actor("teste", "Direção"))
        ask(HttpMethod.PUT, "$unit/production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to 100))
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

    private fun team(sector: String, since: LocalDate) = UUID.randomUUID().also { id ->
        val shift = mapOf("days" to week, "start" to "07:00", "end" to "16:00", "breakMinutes" to 60, "breakStart" to "11:30")
        val schedule = mapOf("since" to since, "stations" to 1, "shifts" to listOf(shift))
        ask(
            HttpMethod.POST,
            "$unit/user-administration/teams",
            mapOf("id" to id, "name" to "Turno $id", "sectorId" to sector, "schedule" to schedule),
        )
    }

    private fun report(piece: Int, step: Int, quantity: Int, lost: Int = 0): UUID = UUID.randomUUID().also { id ->
        val body = mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to quantity, "lost" to lost, TOOK)
        ask(HttpMethod.PUT, "$unit/production-orders/$order/reports/$id", body)
    }

    /** Um apontamento de [quantity] peças cortadas no instante [at], que a tela só grava com a hora de agora. */
    private fun cutAt(at: LocalDateTime, quantity: Int) = db.update(
        """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,actor_name,actor_issuer,
            actor_subject,occurred_at) values(?,?,?,0,0,?,'Direção',?,?,?)""",
        plant,
        order,
        UUID.randomUUID(),
        quantity,
        issuer,
        account.toString(),
        at,
    )

    private fun productivity(from: LocalDate, until: LocalDate = today, actor: RequestPostProcessor = admin) =
        ask(HttpMethod.GET, "$unit/productivity?from=$from&until=$until", actor = actor)

    private fun JsonNode.row(sector: String?) = this["rows"].values().single { it["sectorId"] == json.valueToTree(sector) }

    private fun JsonNode.numbers(vararg fields: String) = fields.map { this[it].takeUnless(JsonNode::isNull)?.longValue() }

    @Test fun theTeamScheduleAndTheReportsGiveThePercentage() {
        team("laser", today)
        report(0, 0, 240, lost = 8)
        val rows = productivity(today)
        assertEquals(
            listOf(240L, 8L, 480L, 0L, 480L, 360L, 75L, 0L),
            rows.row("laser").numbers(
                "good",
                "lost",
                "teamMinutes",
                "stoppedMinutes",
                "availableMinutes",
                "producedMinutes",
                "percent",
                "untimed",
            ),
        )
        assertEquals("Setor laser", rows.row("laser")["sector"].stringValue())
        assertEquals("$today", rows["today"].stringValue())
    }

    @Test fun theOtherStagesCountTheirPiecesAndKits() {
        report(0, 0, 400)
        val painted = report(0, 1, 400)
        report(1, 0, 10)
        val rows = productivity(today)
        assertEquals(listOf(10L, 30L, null, null), rows.row("embalagem").numbers("good", "producedMinutes", "teamMinutes", "percent"))
        assertEquals(listOf(400L, 0L, 400L), rows.row("pintura").numbers("good", "producedMinutes", "untimed"))
        ask(HttpMethod.PUT, "$unit/production-orders/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to painted), 409)
    }

    @Test fun aReversedReportLeavesTheCount() {
        team("laser", today)
        val cut = report(0, 0, 240)
        ask(HttpMethod.PUT, "$unit/production-orders/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut))
        // Sem apontamento vivo, o dia de hoje não conta horas, mas não é um dia descontado: ele ainda está em andamento.
        val rows = productivity(today)
        assertEquals(listOf(0L, 0L, null), rows.row("laser").numbers("good", "teamMinutes", "percent"))
        assertTrue(rows["discountedDays"].isEmpty)
    }

    /** 2 h de máquina parada em 8 h: as mesmas 6 h produzidas passam de 75% para 100%, e o estorno devolve a conta. */
    @Test fun theStoppedMachineLeavesTheSectorHours() {
        team("laser", today)
        report(0, 0, 240)
        val machine = UUID.randomUUID()
        val done = UUID.randomUUID()
        ask(HttpMethod.PUT, "$unit/productivity/machines/$machine", mapOf("name" to "Laser 1", "sectorId" to "laser"), 204)
        val stopped = mapOf("machineId" to machine, "day" to today, "stoppedMinutes" to 120, "note" to "Cabo trocado")
        ask(HttpMethod.PUT, "$unit/productivity/maintenance/$done", stopped, 204)
        val columns = arrayOf("stoppedMinutes", "availableMinutes", "percent")
        assertEquals(listOf(120L, 360L, 100L), productivity(today).row("laser").numbers(*columns))
        ask(HttpMethod.PUT, "$unit/productivity/maintenance/$done/reversal", status = 204)
        assertEquals(listOf(0L, 480L, 75L), productivity(today).row("laser").numbers(*columns))
    }

    /** 23h30 em São Paulo já é o dia seguinte em UTC: o apontamento conta no dia da fábrica, e o dia sem nenhum fica de fora. */
    @Test fun aLateReportBelongsToThePlantDay() {
        val (first, last) = today.minusDays(3) to today.minusDays(1)
        team("laser", first)
        cutAt(first.atTime(LocalTime.of(23, 30)).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(), 160)
        cutAt(last.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(), 160)
        assertEquals(listOf(160L, 480L, 50L), productivity(first, first).row("laser").numbers("good", "teamMinutes", "percent"))
        val period = productivity(first, last)
        assertEquals(listOf(320L, 960L, 50L), period.row("laser").numbers("good", "teamMinutes", "percent"))
        assertEquals(listOf("${first.plusDays(1)}"), period["discountedDays"].values().map { it.stringValue() })
    }

    /** O horário vale só desde ontem: as peças de antes entram na conta sem horas, e o dia delas vem contado à parte. */
    @Test fun aReportBeforeTheScheduleIsFlagged() {
        val (before, yesterday) = today.minusDays(3) to today.minusDays(1)
        team("laser", yesterday)
        listOf(before, yesterday).forEach { day ->
            cutAt(day.atTime(LocalTime.NOON).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(), 160)
        }
        val row = productivity(before, yesterday).row("laser")
        assertEquals(listOf(320L, 480L, 100L, 1L), row.numbers("good", "teamMinutes", "percent", "unscheduledDays"))
    }

    /** A versão excluída da Engenharia segue na OS, e os minutos dela também (ADR 0020). */
    @Test fun anOrderOfARemovedVersionKeepsItsMinutes() {
        report(0, 0, 40)
        val product = db.queryForObject("select product_id from production_order where id=?", UUID::class.java, order)
        ask(HttpMethod.DELETE, "$unit/products/$product/versions/1", status = 204)
        assertEquals(listOf(40L, 60L), productivity(today).row("laser").numbers("good", "producedMinutes"))
    }

    /** Setor excluído: o que ele produziu vai à linha sem setor, que só aparece para quem vê a fábrica inteira. */
    @Test fun whoSeesOneSectorGetsOnlyItsRowAndItsDays() {
        val yesterday = today.minusDays(1)
        team("laser", today)
        team("embalagem", yesterday)
        report(0, 0, 400)
        report(0, 1, 400)
        db.update("delete from sector where plant_id=? and id='pintura'", plant)
        val whole = productivity(yesterday)
        assertEquals(
            listOf("embalagem", "laser", null),
            whole["rows"].values().map {
                it["sectorId"].takeUnless(JsonNode::isNull)?.stringValue()
            },
        )
        assertEquals(listOf(400L, null), whole.row(null).numbers("good", "percent"))
        assertEquals(listOf("$yesterday"), whole["discountedDays"].values().map { it.stringValue() })

        val cutter = UUID.randomUUID()
        person(cutter, "Corte")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, cutter)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'productivity.open','laser','allow')",
            plant,
            cutter,
        )
        val own = productivity(yesterday, actor = user(cutter))
        assertEquals(listOf("laser"), own["rows"].values().map { it["sectorId"].stringValue() })
        assertTrue(own["discountedDays"].isEmpty)
        val stranger = UUID.randomUUID()
        person(stranger, "Visita")
        ask(HttpMethod.GET, "$unit/productivity?from=$today&until=$today", status = 403, actor = user(stranger))
    }

    @Test fun thePeriodHasOrderAndLimit() {
        fun refusal(from: LocalDate, until: LocalDate) =
            ask(HttpMethod.GET, "$unit/productivity?from=$from&until=$until", status = 400)["error"].stringValue()
        assertEquals("A data inicial não pode ser posterior à data final.", refusal(today, today.minusDays(1)))
        assertEquals("O período máximo é de 1 ano.", refusal(today.minusYears(1).minusDays(1), today))
    }
}
