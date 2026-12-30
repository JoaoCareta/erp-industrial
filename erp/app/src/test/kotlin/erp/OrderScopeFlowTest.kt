package erp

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
import java.util.UUID

/** Quem vê e mexe na OS: a fábrica, o setor da etapa e cada permissão. */
@SpringBootTest
@AutoConfigureMockMvc
class OrderScopeFlowTest : OrderScenario() {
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
}
