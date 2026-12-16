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
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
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
    ) = UUID.randomUUID().also { id ->
        db.update(
            """insert into production_stage_report(plant_id,order_id,request_id,piece_index,step_index,quantity,lost,actor_name,
                actor_issuer,actor_subject,occurred_at) values(?,?,?,?,?,?,?,(select name from account where id=?),?,?,?)""",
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
        )
    }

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

    private companion object {
        val CUT = 0 to 0
    }
}
