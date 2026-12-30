package erp

import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Races
import erp.production.application.OrderReleased
import erp.production.application.StageReported
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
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

/** O apontamento da etapa: o que ela tem, o consumo, a perda e o histórico. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class StageReportFlowTest : OrderScenario() {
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
}
