package erp

import erp.harness.Command
import erp.harness.Races
import erp.harness.race
import erp.productivity.application.MachineChanged
import erp.productivity.application.MaintenanceRecorded
import erp.productivity.application.MaintenanceReversed
import erp.shared.adapters.persistence.one
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** O cadastro das máquinas e preventivas e o registro das manutenções, para quem vê a fábrica e para quem vê um setor. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class MachineMaintenanceFlowTest @Autowired constructor(val mvc: MockMvc, val db: JdbcTemplate, val json: ObjectMapper) {
    private val account = UUID.randomUUID()
    private val cutter = UUID.randomUUID()
    private val group = "machine-group-$account"
    private val plant = "machine-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val root = "/api/units/$plant/productivity"
    private val admin = user(account)
    private val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
    private val laser = UUID.randomUUID()
    private val booth = UUID.randomUUID()
    private val lenses = UUID.randomUUID()

    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }

    /** O Laser 1 no corte, com a limpeza das lentes a cada 7 dias feita há 14, e a Cabine na pintura. */
    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        for ((id, name) in mapOf("corte" to "Corte a Laser", "pintura" to "Pintura")) {
            db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, id, name)
        }
        for ((id, name) in mapOf(account to "Direção", cutter to "Corte")) {
            db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), name)
        }
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
        machine(laser, "Laser 1", "corte")
        machine(booth, "Cabine", "pintura")
        preventive(lenses, laser, "Limpeza das lentes")
    }

    private fun ask(method: HttpMethod, path: String, body: Any? = null, status: Int = 204, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.request(method, root + path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    /** Cadastra a máquina ou, com a [revision] lida, a altera. */
    private fun machine(
        id: UUID,
        name: String,
        sector: String,
        status: Int = 204,
        actor: RequestPostProcessor = admin,
        revision: Int? = null,
    ) = ask(HttpMethod.PUT, "/machines/$id", mapOf("name" to name, "sectorId" to sector, "revision" to revision), status, actor)

    private fun preventive(
        id: UUID,
        machine: UUID,
        service: String,
        status: Int = 204,
        actor: RequestPostProcessor = admin,
        revision: Int? = null,
    ) = ask(
        HttpMethod.PUT,
        "/machines/$machine/preventives/$id",
        mapOf("service" to service, "everyDays" to 7, "lastDone" to today.minusDays(14), "revision" to revision),
        status,
        actor,
    )

    private fun done(machine: UUID = laser, preventive: UUID? = lenses, day: LocalDate = today, minutes: Int = 90) =
        mapOf("machineId" to machine, "preventiveId" to preventive, "day" to day, "stoppedMinutes" to minutes, "note" to "Feito")

    private fun record(body: Map<String, Any?> = done(), status: Int = 204, actor: RequestPostProcessor = admin): UUID =
        UUID.randomUUID().also { ask(HttpMethod.PUT, "/maintenance/$it", body, status, actor) }

    private fun board(actor: RequestPostProcessor = admin) = ask(HttpMethod.GET, "/machines", status = 200, actor = actor)

    private fun JsonNode.machine(id: UUID) = this["machines"].values().single { it["id"].stringValue() == "$id" }

    private fun lastDone() = board().machine(laser)["preventives"].values().single()["lastDone"].stringValue()

    private fun history(from: LocalDate = today.minusDays(30), actor: RequestPostProcessor = admin, after: String = "") =
        ask(HttpMethod.GET, "/maintenance?from=$from&until=$today$after", status = 200, actor = actor)

    /** Concede [keys] da Produtividade só no corte. */
    private fun grantInCutting(vararg keys: String) {
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, cutter)
        for (key in keys) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,'corte','allow')",
                plant,
                cutter,
                "productivity.$key",
            )
        }
    }

    /** Achado 18 do manual: quem registrou cada manutenção, para quem vê a produtividade por funcionário no setor dela. */
    @Test fun theHistoryNamesWhoRecordedForWhoSeesPeople() {
        record()
        fun names(actor: RequestPostProcessor) = history(actor = actor)["items"].values().map { it["actorName"] }
        assertEquals(listOf("Direção"), names(admin).map { it.stringValue() })
        grantInCutting("open")
        assertTrue(names(user(cutter)).single().isNull)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,'productivity.data.people','corte','allow')",
            plant,
            cutter,
        )
        assertEquals(listOf("Direção"), names(user(cutter)).map { it.stringValue() })
    }

    @Test fun theMaintenanceMovesTheNextDateAndItsReversalBringsItBack() {
        val before = board().machine(laser)["preventives"].values().single()
        assertEquals(listOf("${today.minusDays(7)}", -7), listOf(before["next"].stringValue(), before["dueIn"].intValue()))
        record(done(day = today.minusDays(5)))
        val newest = record(done(day = today.minusDays(1)))
        assertEquals("${today.minusDays(1)}", lastDone())
        ask(HttpMethod.PUT, "/maintenance/$newest/reversal")
        assertEquals("${today.minusDays(5)}", lastDone())
        // O conserto não conta como a preventiva, e o estorno repetido responde igual, com uma auditoria só.
        record(done(preventive = null))
        ask(HttpMethod.PUT, "/maintenance/$newest/reversal")
        assertEquals("${today.minusDays(5)}", lastDone())
        val audited = db.queryForList(
            "select reason from access_audit where plant_id=? and action='productivity.maintenance.reverse'",
            String::class.java,
            plant,
        )
        assertEquals(listOf("Manutenção de ${today.minusDays(1)}, 90 min parada"), audited)
        ask(HttpMethod.PUT, "/maintenance/${UUID.randomUUID()}/reversal", status = 404)
    }

    /** A mais recente primeiro, com a estornada marcada; a máquina e a preventiva excluídas continuam com o nome. */
    @Test fun theHistoryKeepsWhatWasDoneEvenAfterTheMachineLeaves() {
        record(done(day = today.minusDays(2)))
        val fixed = record(done(preventive = null, day = today.minusDays(2)))
        record(done(machine = booth, preventive = null, day = today.minusDays(40)))
        ask(HttpMethod.PUT, "/maintenance/$fixed/reversal")
        ask(HttpMethod.DELETE, "/machines/$laser/preventives/$lenses")
        ask(HttpMethod.DELETE, "/machines/$laser")
        ask(HttpMethod.DELETE, "/machines/$laser")
        val rows = history()["items"].values()
        assertEquals(listOf(null, "Limpeza das lentes"), rows.map { it["service"].takeUnless(JsonNode::isNull)?.stringValue() })
        assertEquals(listOf("Laser 1", "Laser 1"), rows.map { it["machine"].stringValue() })
        assertEquals(listOf(true to false, false to true), rows.map { it["reversed"].booleanValue() to it["canReverse"].booleanValue() })
        assertEquals(listOf("$booth"), board()["machines"].values().map { it["id"].stringValue() })
        // A chave do cadastro excluído não volta, e a máquina excluída não recebe manutenção nem preventiva.
        machine(laser, "Laser 1", "corte", status = 404)
        preventive(lenses, laser, "Limpeza das lentes", status = 404)
        record(status = 404)
    }

    /** Cada mudança publica o fato dela; repetir a mesma ação responde igual e não publica outro. */
    @Test fun eachChangePublishesItsFactOnce(events: ApplicationEvents) {
        events.clear()
        val id = UUID.randomUUID()
        repeat(2) { machine(laser, "Laser 2", "corte", revision = 1) }
        repeat(2) { preventive(lenses, laser, "Limpeza", revision = 1) }
        repeat(2) { ask(HttpMethod.PUT, "/maintenance/$id", done()) }
        repeat(2) { ask(HttpMethod.PUT, "/maintenance/$id/reversal") }
        repeat(2) { ask(HttpMethod.DELETE, "/machines/$laser/preventives/$lenses") }
        repeat(2) { ask(HttpMethod.DELETE, "/machines/$laser") }
        val here = PlantId(plant)
        val changed = MachineChanged(here, laser)
        val facts = listOf(changed, changed, MaintenanceRecorded(here, id, laser), MaintenanceReversed(here, id, laser), changed, changed)
        assertEquals(facts, events.stream(PlantEvent::class.java).toList())
    }

    @Test fun theHistoryIsPaged() {
        db.update(
            """insert into machine_maintenance(plant_id,id,machine_id,sector_id,event_date,stopped_minutes,note,actor_subject,actor_issuer)
                select ?,uuid(),?,'corte',date_sub(?,interval seq div 10 day),seq,'Feito','s','i' from seq_1_to_103""",
            plant,
            laser,
            today,
        )
        val first = history()
        val second = history(after = "&after=${first["next"].stringValue()}")
        assertEquals(listOf(100, 3), listOf(first, second).map { it["items"].size() })
        assertEquals((1..103).toSet(), (first["items"] + second["items"]).map { it["stoppedMinutes"].intValue() }.toSet())
        assertTrue(second["next"].isNull)
    }

    /** Quem tem só o corte vê, registra, estorna e cadastra no corte; a pintura não aparece nem aceita nada dele. */
    @Test fun whoHasOneSectorWorksOnlyInIt() {
        val painting = record(done(machine = booth, preventive = null))
        val cutting = record(done(preventive = null))
        grantInCutting("open", "maintain", "machines")
        val own = user(cutter)
        val seen = board(own)
        assertEquals(listOf("Laser 1"), seen["machines"].values().map { it["name"].stringValue() })
        assertEquals(listOf("corte"), seen["sectors"].values().map { it["id"].stringValue() })
        assertTrue(seen.machine(laser).let { it["canMaintain"].booleanValue() && it["canEdit"].booleanValue() })
        assertEquals(listOf("$cutting"), history(actor = own)["items"].values().map { it["id"].stringValue() })
        record(actor = own)
        ask(HttpMethod.PUT, "/maintenance/$cutting/reversal", actor = own)
        machine(UUID.randomUUID(), "Laser 2", "corte", actor = own)
        record(done(machine = booth, preventive = null), status = 403, actor = own)
        ask(HttpMethod.PUT, "/maintenance/$painting/reversal", status = 403, actor = own)
        machine(laser, "Laser 1", "pintura", status = 403, actor = own)
        machine(booth, "Cabine", "corte", status = 403, actor = own)
        preventive(UUID.randomUUID(), booth, "Filtro", status = 403, actor = own)
        ask(HttpMethod.DELETE, "/machines/$booth", status = 403, actor = own)
        val denied = db.queryForList(
            "select distinct action from access_audit where plant_id=? and result='denied' and target=? order by action",
            String::class.java,
            plant,
            "$plant/pintura",
        )
        assertEquals(listOf("productivity.machines", "productivity.maintain"), denied)
    }

    @Test fun whoOnlyConsultsChangesNothing() {
        val id = record()
        grantInCutting("open")
        val reader = user(cutter)
        assertEquals(
            listOf(false, false),
            board(reader).machine(laser).let { m ->
                listOf("canMaintain", "canEdit").map { m[it].booleanValue() }
            },
        )
        assertEquals(listOf(false), history(actor = reader)["items"].values().map { it["canReverse"].booleanValue() })
        assertTrue(board(reader)["sectors"].isEmpty)
        record(status = 403, actor = reader)
        ask(HttpMethod.PUT, "/maintenance/$id/reversal", status = 403, actor = reader)
        machine(laser, "Laser", "corte", status = 403, actor = reader)
    }

    /** A máquina muda de setor, e o que já foi registrado continua no setor antigo; o setor excluído a deixa sem setor. */
    @Test fun theRecordStaysInTheSectorTheMachineHad() {
        record(done(preventive = null))
        machine(laser, "Laser 1", "pintura", revision = 1)
        grantInCutting("open")
        assertEquals(1, history(actor = user(cutter))["items"].size())
        assertTrue(board(user(cutter))["machines"].isEmpty)
        db.update("delete from sector where plant_id=? and id='pintura'", plant)
        val orphan = board().machine(laser)
        assertTrue(orphan["sectorId"].isNull && orphan["sector"].isNull && orphan["canEdit"].booleanValue())
        machine(laser, "Laser 1", "corte", revision = 2)
        assertEquals("Corte a Laser", board().machine(laser)["sector"].stringValue())
    }

    @Test fun repeatedNamesAndKeysAreRefused() {
        machine(laser, "Laser 1", "corte")
        assertEquals(
            "O setor já tem uma máquina com este nome.",
            machine(UUID.randomUUID(), "laser 1", "corte", status = 409)["error"].stringValue(),
        )
        preventive(lenses, laser, "Limpeza das lentes")
        preventive(UUID.randomUUID(), laser, "limpeza das lentes", status = 409)
        // A preventiva de outra máquina não se altera nem se faz por esta.
        preventive(lenses, booth, "Limpeza", status = 404)
        record(done(machine = booth), status = 409)
        val id = record()
        ask(HttpMethod.PUT, "/maintenance/$id", done())
        ask(HttpMethod.PUT, "/maintenance/$id", done(minutes = 91), status = 409)
        assertEquals(1, history()["items"].size())
        record(done(day = today.plusDays(1)), status = 400)
    }

    private fun putting(path: String, body: Any? = null) = Command(HttpMethod.PUT, root + path, body?.let(json::writeValueAsString))

    private fun count(sql: String) = db.one(sql, Long::class.javaObjectType, plant)

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/productivity/machines/{id}",
        "PUT /api/units/{plant}/productivity/machines/{id}/preventives/{preventive}",
    )
    fun twoEqualNamesAtTheSameTimeLeaveOne() {
        fun cutter() = putting("/machines/${UUID.randomUUID()}", mapOf("name" to "Laser 2", "sectorId" to "corte"))
        assertEquals(listOf(204, 409), mvc.race(admin, cutter(), cutter()))
        val filter = mapOf("service" to "Troca do filtro", "everyDays" to 90, "lastDone" to today)
        fun change() = putting("/machines/$laser/preventives/${UUID.randomUUID()}", filter)
        assertEquals(listOf(204, 409), mvc.race(admin, change(), change()))
    }

    /** Duas pessoas com o mesmo cadastro aberto: a segunda a salvar é avisada; repetir o que já está gravado não é conflito. */
    @Test fun theSecondEditOfTheSameRevisionIsRefused() {
        fun refused(path: String, body: Map<String, Any>) {
            for (stale in listOf(body + ("revision" to 1), body)) {
                assertEquals(
                    "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.",
                    ask(HttpMethod.PUT, path, stale, status = 409)["error"].stringValue(),
                )
            }
        }
        val renamed = mapOf("name" to "Laser grande", "sectorId" to "corte")
        repeat(2) { ask(HttpMethod.PUT, "/machines/$laser", renamed + ("revision" to 1)) }
        refused("/machines/$laser", renamed + ("name" to "Laser velho"))
        val cleaning = mapOf("service" to "Limpeza das lentes", "everyDays" to 15, "lastDone" to today)
        repeat(2) { ask(HttpMethod.PUT, "/machines/$laser/preventives/$lenses", cleaning + ("revision" to 1)) }
        refused("/machines/$laser/preventives/$lenses", cleaning + ("everyDays" to 30))
        val saved = board().machine(laser)
        val kept = saved["preventives"].values().single()
        assertEquals("Laser grande" to 2, saved["name"].stringValue() to saved["revision"].intValue())
        assertEquals(15 to 2, kept["everyDays"].intValue() to kept["revision"].intValue())
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/productivity/machines/{id}",
        "PUT /api/units/{plant}/productivity/machines/{id}/preventives/{preventive}",
    )
    fun rivalEditsOfTheSameRevisionHaveOneWinner() {
        val names = listOf("Laser grande", "Laser velho").map { mapOf("name" to it, "sectorId" to "corte", "revision" to 1) }
        assertEquals(listOf(204, 409), mvc.race(admin, *names.map { putting("/machines/$laser", it) }.toTypedArray()))
        val cleaning = mapOf("service" to "Limpeza das lentes", "lastDone" to today, "revision" to 1)
        val rivals = listOf(15, 30).map { putting("/machines/$laser/preventives/$lenses", cleaning + ("everyDays" to it)) }
        assertEquals(listOf(204, 409), mvc.race(admin, *rivals.toTypedArray()))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/productivity/maintenance/{id}",
        "PUT /api/units/{plant}/productivity/maintenance/{id}/reversal",
    )
    fun theSameMaintenanceIsRecordedAndReversedOnce() {
        val id = UUID.randomUUID()
        val recording = putting("/maintenance/$id", done())
        assertEquals(listOf(204, 204), mvc.race(admin, recording, recording))
        assertEquals(1, count("select count(*) from machine_maintenance where plant_id=?"))
        val reversal = putting("/maintenance/$id/reversal")
        assertEquals(listOf(204, 204), mvc.race(admin, reversal, reversal))
        assertEquals(1, count("select count(*) from access_audit where plant_id=? and action='productivity.maintenance.reverse'"))
    }

    /** A manutenção entra antes da exclusão ou é recusada: nunca fica uma feita numa preventiva ou máquina já excluída. */
    @Test
    @Tag("concurrency")
    @Races(
        "DELETE /api/units/{plant}/productivity/machines/{id}",
        "DELETE /api/units/{plant}/productivity/machines/{id}/preventives/{preventive}",
    )
    fun theExclusionAndTheMaintenanceDoNotCross() {
        fun race(path: String): Pair<List<Int>, Int> {
            val before = history()["items"].size()
            val statuses = mvc.race(
                admin,
                Command(HttpMethod.DELETE, root + path),
                putting("/maintenance/${UUID.randomUUID()}", done()),
            )
            return statuses to history()["items"].size() - before
        }
        val preventive = race("/machines/$laser/preventives/$lenses")
        assertTrue(preventive in listOf(listOf(204, 204) to 1, listOf(204, 409) to 0), "$preventive")
        preventive(UUID.randomUUID(), laser, "Troca do filtro")
        val machine = mvc.race(
            admin,
            Command(HttpMethod.DELETE, "$root/machines/$laser"),
            putting("/maintenance/${UUID.randomUUID()}", done(preventive = null)),
        )
        assertTrue(machine in listOf(listOf(204, 204), listOf(204, 404)), "$machine")
        assertTrue(board()["machines"].values().none { it["id"].stringValue() == "$laser" })
    }
}
