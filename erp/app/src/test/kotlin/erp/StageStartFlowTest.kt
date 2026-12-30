package erp

import erp.access.api.PlantAccess
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.production.application.StageReported
import erp.production.application.StageReports
import erp.production.application.StageStartCancelled
import erp.production.application.StageStarted
import erp.production.application.StageStarts
import erp.production.application.StageWorkedCorrected
import erp.production.application.WorkedFixes
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** O início, o fim e o tempo da tarefa no Kanban (ADR 0026). */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(SettableClockConfig::class)
class StageStartFlowTest @Autowired constructor(
    val stageReports: StageReports,
    val fixes: WorkedFixes,
    val stageStarts: StageStarts,
    val clock: SettableClock,
) : OrderScenario() {
    @AfterEach fun systemClock() = clock.at(null)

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
}
