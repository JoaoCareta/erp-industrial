package erp

import erp.costs.application.InternalCostEstimated
import erp.engineering.api.ProductionCatalog
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import java.util.UUID

/** A OS de intermediário: a conferência do lote, a origem física e o custo dela. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class IntermediateLotFlowTest @Autowired constructor(val production: ProductionCatalog) : OrderScenario() {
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
}
