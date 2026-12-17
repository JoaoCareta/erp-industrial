package erp

import erp.access.api.SectorHours
import erp.access.api.SectorShifts
import erp.access.api.WorkWindow
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** O horário de trabalho da equipe, em Permissões › Equipes: gravado com a ficha, com vigência, e lido por setor e dia. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TeamScheduleFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val db: JdbcTemplate,
    val hours: SectorHours,
    val shifts: SectorShifts,
) {
    private val plant = PlantId("eduk")
    private val administration = "/api/units/eduk/user-administration"
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
    private val team = UUID.randomUUID()
    private val week = listOf(1, 2, 3, 4, 5, 6, 7)

    private fun ask(method: HttpMethod, path: String, status: Int, body: Any? = null): JsonNode {
        val response = mvc.request(method, "$administration$path") {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    /** Todos os dias, das 7h às 17h com [rest] minutos de intervalo: 8h30 com os 90 da fábrica. */
    private fun schedule(since: LocalDate, rest: Int = 90, stations: Int = 1) = mapOf(
        "since" to since.toString(),
        "stations" to stations,
        "shifts" to listOf(mapOf("days" to week, "start" to "07:00", "end" to "17:00", "breakMinutes" to rest, "breakStart" to "11:30")),
    )

    private fun form(schedule: Any? = null, sector: String = "corte", revision: Int? = null) = buildMap<String, Any> {
        put("id", team)
        put("name", "Turno $team")
        put("sectorId", sector)
        revision?.let { put("revision", it) }
        schedule?.let { put("schedule", it) }
    }

    private fun create(schedule: Any? = null, status: Int = 200) = ask(HttpMethod.POST, "/teams", status, form(schedule))
    private fun save(revision: Int, schedule: Any? = null, sector: String = "corte") =
        ask(HttpMethod.PUT, "/teams/$team", 200, form(schedule, sector, revision))

    /** Os minutos do setor nos últimos [days] dias até hoje, só com as equipes deste teste. */
    private fun minutes(sector: String, days: Long) =
        hours.minutes(plant, today.minusDays(days), today)[sector]?.toSortedMap()?.values?.toList()

    @Test fun theScheduleIsSavedWithTheTeamAndStaysWhenLeftOut() {
        val created = create(schedule(today.minusDays(2)))
        val shift = """{"days":[1,2,3,4,5,6,7],"start":"07:00:00","end":"17:00:00","breakMinutes":90,"breakStart":"11:30:00"}"""
        val expected = """{"since":"${today.minusDays(2)}","stations":1,"shifts":[$shift]}"""
        assertEquals(json.readTree(expected), created["schedule"])
        assertEquals(listOf(510L, 510L, 510L), minutes("corte", 3))
        assertEquals(created["schedule"], save(1)["schedule"])
        assertEquals(created["schedule"], ask(HttpMethod.GET, "", 200)["teams"].single { it["id"].stringValue() == "$team" }["schedule"])
    }

    @Test fun aRepeatedCreationNeedsTheSameSchedule() {
        val first = create(schedule(today))
        assertEquals(first, create(schedule(today)))
        create(schedule(today, stations = 2), 409)
        create(status = 409)
    }

    @Test fun aPastDateReplacesTheScheduleFromThereOn() {
        create(schedule(today.minusDays(5)))
        save(1, schedule(today.minusDays(1), rest = 60))
        assertEquals(listOf(510L, 510L, 540L, 540L), minutes("corte", 3))
        save(2, schedule(today.minusDays(2), rest = 0, stations = 2))
        assertEquals(listOf(510L, 1200L, 1200L, 1200L), minutes("corte", 3))
        assertEquals(2, db.queryForObject("select count(*) from team_schedule where team_id=?", Int::class.java, team))
    }

    @Test fun anotherSectorKeepsThePastHoursInTheOldOne() {
        create(schedule(today.minusDays(2)))
        assertEquals("$today", save(1, sector = "pintura")["schedule"]["since"].stringValue())
        assertEquals(listOf(510L, 510L), minutes("corte", 2))
        assertEquals(listOf(510L), minutes("pintura", 2))
    }

    /** A correção que alcança os dias de antes da troca não leva as horas deles ao setor de agora. */
    @Test fun aCorrectedPastDateKeepsEachDayInItsSector() {
        create(schedule(today.minusDays(4)))
        save(1, schedule(today.minusDays(1)), sector = "pintura")
        val corrected = save(2, schedule(today.minusDays(3), rest = 60), sector = "pintura")
        assertEquals("${today.minusDays(1)}", corrected["schedule"]["since"].stringValue())
        assertEquals(listOf(510L, 540L, 540L), minutes("corte", 4))
        assertEquals(listOf(540L, 540L), minutes("pintura", 4))
    }

    @Test fun aRemovedTeamKeepsThePastHoursAndStopsToday() {
        create(schedule(today.minusDays(2)))
        ask(HttpMethod.DELETE, "/teams/$team?revision=1", 204)
        assertEquals(listOf(510L, 510L), minutes("corte", 2))
        ask(HttpMethod.POST, "/teams", 200, form() + ("id" to UUID.randomUUID()))
    }

    @Test fun aRemovedSectorLeavesTheHours() {
        val sector = ask(HttpMethod.POST, "/sectors", 200, mapOf("name" to "Lavagem $team"))["id"].stringValue()
        ask(HttpMethod.POST, "/teams", 200, form(schedule(today), sector))
        assertEquals(listOf(510L), minutes(sector, 0))
        ask(HttpMethod.DELETE, "/teams/$team?revision=1", 204)
        ask(HttpMethod.DELETE, "/sectors/$sector", 204)
        assertTrue(sector !in hours.minutes(plant, today.minusDays(3), today))
    }

    @Test fun aShiftWithoutTheBreakStartIsRefusedAndOneWithItReadsBackEqual() {
        val shift = mapOf("days" to week, "start" to "07:00", "end" to "17:00", "breakMinutes" to 90)
        val refused = create(mapOf("since" to "$today", "stations" to 1, "shifts" to listOf(shift)), 400)
        assertEquals("Informe o início do intervalo.", refused["error"].stringValue())
        create(mapOf("since" to "$today", "stations" to 1, "shifts" to listOf(shift + ("breakStart" to "16:00"))), 400)
        create(schedule(today))
        val read = ask(HttpMethod.GET, "", 200)["teams"].single { it["id"].stringValue() == "$team" }
        assertEquals("11:30:00", read["schedule"]["shifts"][0]["breakStart"].stringValue())
        val windows = shifts.windows(plant, "corte", today, today)
        val expected = listOf(WorkWindow(LocalTime.of(7, 0), LocalTime.of(11, 30)), WorkWindow(LocalTime.of(13, 0), LocalTime.of(17, 0)))
        assertEquals(expected, windows[today])
    }

    @Test fun anInvalidScheduleIsRefusedWithTheReason() {
        val refused = create(schedule(today.plusDays(1)), 400)
        assertEquals("Informe uma data entre 01/01/2000 e hoje.", refused["error"].stringValue())
        create(schedule(today, rest = 600), 400)
        create(mapOf("since" to "$today", "stations" to 1, "shifts" to listOf(mapOf("days" to listOf(1), "start" to "25:00"))), 400)
        assertEquals(0, db.queryForObject("select count(*) from team_schedule where team_id=?", Int::class.java, team))
    }

    @Test fun theHistoryRecordsTheScheduleChange() {
        create(schedule(today))
        save(1, schedule(today, stations = 2))
        val reason = db.queryForObject(
            "select reason from access_audit where action='team.update' and target=?",
            String::class.java,
            "eduk/$team",
        )
        assertEquals("schedule=$today|1|1234567 07:00 17:00 90 11:30 → $today|2|1234567 07:00 17:00 90 11:30", reason)
    }
}
