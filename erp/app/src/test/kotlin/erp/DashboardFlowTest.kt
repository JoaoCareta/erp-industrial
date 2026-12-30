package erp

import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.*
import java.time.LocalDate
import java.util.UUID

/** Painel: o turno, as etapas, a quinzena e os números de gestão, no que cada um pode ver. */
@SpringBootTest
@AutoConfigureMockMvc
class DashboardFlowTest : OrderScenario() {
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

    /**
     * O que cada lançamento mostra no turno, na data dele: o estorno do apontamento e o da compra saem como linhas próprias, com o
     * registro que desfazem. A recontagem aplicada na hora vale desde o registro; a retida só entra quando é resolvida, na data da
     * resolução. Cada data gravada é trocada por um dia só dela, às 15h UTC.
     */
    @Test fun everyReversalAndRecountEntersTheShiftOnItsOwnDate() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(30))
        put("$base/$order/release")
        val report = UUID.randomUUID()
        put("$base/$order/reports/$report", work(quantity = 5))
        put("$base/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))
        finishRouting("$base/$order")
        fun receive(quantity: Int) = UUID.randomUUID().also { put("$base/$order/finished-receipts/$it", mapOf("quantity" to quantity)) }
        fun recount(receipt: UUID, counted: Int): Pair<String, String> {
            val path = "$base/$order/corrections/${UUID.randomUUID()}"
            val body = mapOf("receiptId" to receipt, "revision" to 0, "counted" to counted, "reason" to "Recontagem")
            return path to put(path, body)["state"].stringValue()
        }
        fun on(day: Int, table: String, column: String, rows: String = "true") = db.rewritingLedger(table) {
            db.update("update $table set $column='2026-11-$day 15:00:00' where plant_id=? and $rows", plant)
        }
        val receipt = receive(29)
        val sale = UUID.randomUUID()
        put(
            "/api/units/$plant/sales/$sale",
            saleOf("date" to "2026-11-14", "productId" to product, "quantity" to 29, "channel" to "Loja", "unitPrice" to "10"),
        )
        val purchase = UUID.randomUUID()
        val bought = mapOf("materialId" to plate(), "unitId" to unit, "quantity" to "10", "amount" to "100.00", "supplier" to "Madeireira")
        put("/api/units/$plant/purchases/$purchase", bought + ("date" to "2026-11-15"))
        put("/api/units/$plant/purchases/$purchase/reversal")
        val (held, state) = recount(receipt, 28)
        assertEquals("pending", state)
        on(10, "production_order", "created_at")
        on(12, "production_report_reversal", "occurred_at")
        on(13, "finished_kit_receipt", "received_at")
        on(16, "stock_movement", "occurred_at", "kind='reversal'")
        on(17, "kit_correction", "created_at")
        fun movements() = get("/api/units/$plant/dashboard?from=2026-11-01&until=2026-11-30").values()
            .map { event -> listOf("date", "kind", "label", "quantity", "unit", "recordId").map { event[it].stringValue() } }.toSet()
        fun noon(day: Int) = "2026-11-${day}T12:00-03:00"
        val before = setOf(
            listOf(noon(10), "order", "Carrinho de madeira", "1", "OS", "$order"),
            listOf(noon(12), "stage", "Estorno · Carrinho de madeira · Roda · Corte", "-5", "peças", "$order"),
            listOf(noon(13), "finished", "Carrinho de madeira", "29", "kits", "$order"),
            listOf("2026-11-14", "sale", "Carrinho de madeira · WhatsApp", "29", "kits", "$sale"),
            listOf("2026-11-15", "purchase", "Placa de MDF · Madeireira", "100", "R$", "$purchase"),
            listOf(noon(16), "purchase", "Estorno · Placa de MDF · Madeireira", "-100", "R$", "$purchase"),
        )
        assertEquals(before, movements())
        val late = receive(1)
        put("$held/resolution", mapOf("reason" to "Conferência complementar"))
        assertEquals("applied", recount(late, 2).second)
        on(18, "kit_correction", "resolved_at", "resolved_at is not null")
        on(19, "kit_correction", "created_at", "resolved_at is null")
        on(20, "finished_kit_receipt", "received_at", "request_id='$late'")
        val after = before + setOf(
            listOf(noon(18), "finished", "Carrinho de madeira · Recontagem", "-1", "kits", "$order"),
            listOf(noon(19), "finished", "Carrinho de madeira · Recontagem", "1", "kits", "$order"),
            listOf(noon(20), "finished", "Carrinho de madeira", "1", "kits", "$order"),
        )
        assertEquals(after, movements())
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
}
