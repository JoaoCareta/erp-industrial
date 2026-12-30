package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** O ajuste do estoque (ADR 0055): o administrador diz quanto há de verdade em cada saldo, e a diferença vira uma linha dele. */
@SpringBootTest
@AutoConfigureMockMvc
class StockAdjustmentFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
) {
    private val account = UUID.randomUUID()
    private val group = "adjust-group-$account"
    private val plant = "adjust-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    private val admin = user(account)

    private val stock = "/api/units/$plant/stock"
    private val unit by lazy { item(Kind.UNIT, "PL") }
    private val board by lazy { item(Kind.MATERIAL, "Chapa de MDF", item(Kind.CATEGORY, "Madeira"), unit) }
    private val side by lazy { item(Kind.PART, "Lateral") }
    private val kit by lazy { item(Kind.PRODUCT, "Kit Festa") }
    private val materialPath get() = "$stock/materials/$board"
    private val partPath get() = "$stock/parts/$side"
    private val productPath get() = "$stock/products/$kit"

    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            issuer,
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID {
        val code = if (kind == Kind.UNIT) name else UUID.randomUUID().toString()
        return catalog.save(GroupId(group), kind, ItemInput(code, name, "contagem", categoryId = category, unitId = unit), null).id
    }

    /** Conta gerenciada da fábrica só com as [keys]. */
    private fun person(vararg keys: String): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Pessoa")
        db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,false)", plant, id)
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, id, key)
        }
        return user(id)
    }

    private fun put(path: String, body: Any, status: Int = 200, actor: RequestPostProcessor = admin): String? {
        val response = mvc.put(path) {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andReturn().response
        assertEquals(status, response.status, response.getContentAsString(Charsets.UTF_8))
        return json.readTree(response.getContentAsString(Charsets.UTF_8).ifEmpty { "null" })["error"]?.stringValue()
    }

    private fun get(path: String, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.getContentAsString(Charsets.UTF_8))
    }

    private fun adjust(path: String, body: Any, status: Int = 204, key: UUID = UUID.randomUUID(), actor: RequestPostProcessor = admin) =
        put("$path/adjustments/$key", body, status, actor)

    private fun weighed(current: String, target: String) = mapOf("current" to current, "target" to target, "unitId" to unit)

    private fun counted(current: Int, target: Int) = mapOf("current" to current, "target" to target)

    private fun staged(stage: String?, current: Int, target: Int) = mapOf("stage" to stage, "current" to current, "target" to target)

    private fun JsonNode.values(vararg fields: String) = fields.map { this[it].asString() }

    /** O que o Histórico de acessos guarda dos ajustes da fábrica: o detalhe de cada um, na ordem. */
    private fun audited() = db.queryForList(
        "select reason from access_audit where plant_id=? and action='stock.adjust' and result='allowed' order by id",
        String::class.java,
        plant,
    )

    private fun rows(table: String) = db.one("select count(*) from $table where plant_id=?", Int::class.java, plant)

    /** O consumo de uma OS sem saldo, que deixa o físico negativo. */
    private fun consumed(quantity: String) {
        put("$materialPath/receipts/${UUID.randomUUID()}", mapOf("quantity" to "1", "unitId" to unit))
        db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,order_id,report_id,actor_issuer,actor_subject)
            values(?,?,uuid(),'consumption',?,uuid(),uuid(),'teste','ajuste')""",
            plant,
            board,
            quantity.toBigDecimal(),
        )
    }

    @Test fun theAdministratorTakesANegativeMaterialToWhatWasCounted() {
        consumed("-13")
        assertEquals(listOf("-12", "0", "-12"), get(materialPath).values("physical", "reserved", "available"))
        adjust(materialPath, weighed("-12", "30"))
        val after = get(materialPath)
        assertEquals(listOf("30", "0", "30"), after.values("physical", "reserved", "available"))
        val line = after["movements"].first()
        assertEquals(listOf("adjustment", "42", "Direção de teste"), line.values("kind", "quantity", "actorName"))
        assertEquals(listOf("Chapa de MDF: de -12 PL para 30 PL"), audited())
    }

    /** O físico guarda seis casas, por causa da ficha; quem ajusta manda de volta o que viu, inteiro. */
    @Test fun theAdjustmentAcceptsTheExactBalanceTheScreenShowed() {
        consumed("-0.003704")
        adjust(materialPath, weighed("0.996296", "2.5"))
        assertEquals("2.5", get(materialPath)["physical"].stringValue())
        assertEquals(listOf("Chapa de MDF: de 0.996296 PL para 2.5 PL"), audited())
    }

    /** Ajustar para menos do que as OS reservam vale: o disponível fica negativo e o Painel alerta como hoje. */
    @Test fun aMaterialAdjustedBelowTheReservedStaysNegative() {
        put("$materialPath/opening/${UUID.randomUUID()}", mapOf("quantity" to "30", "unitId" to unit))
        db.update("insert into stock_reservation(plant_id,material_id,order_id,quantity) values(?,?,uuid(),10)", plant, board)
        adjust(materialPath, weighed("30", "4"))
        assertEquals(listOf("4", "10", "-6"), get(materialPath).values("physical", "reserved", "available"))
        val alert = get("/api/units/$plant/dashboard/current/stock-alerts")["rows"].toList().single()
        assertEquals("-6", alert["free"].stringValue())
    }

    @Test fun anAdjustmentOverAStaleBalanceIsRefusedAndTheRepeatedOneIsNot() {
        put("$materialPath/opening/${UUID.randomUUID()}", mapOf("quantity" to "30", "unitId" to unit))
        val key = UUID.randomUUID()
        adjust(materialPath, weighed("30", "28"), key = key)
        adjust(materialPath, weighed("30", "28"), key = key)
        assertEquals("28", get(materialPath)["physical"].stringValue())
        val stale = adjust(materialPath, weighed("30", "25"), 409)
        assertEquals("O estoque atual mudou: confira o valor e ajuste de novo.", stale)
        adjust(materialPath, weighed("28", "20"), 409, key)
        assertEquals(1, audited().size)
        assertEquals(2, rows("stock_movement"))
    }

    @Test fun anAdjustmentWithBadDataIsRefused() {
        put("$materialPath/opening/${UUID.randomUUID()}", mapOf("quantity" to "30", "unitId" to unit))
        assertAll(
            { assertEquals("Informe um valor diferente do estoque atual.", adjust(materialPath, weighed("30", "30"), 400)) },
            { adjust(materialPath, weighed("30", "-1"), 400) },
            { adjust(materialPath, weighed("30", "1.005"), 400) },
            { adjust(materialPath, weighed("trinta", "1"), 400) },
            { adjust(materialPath, weighed("30", "1") + ("unitId" to UUID.randomUUID()), 400) },
            { adjust("$stock/materials/${UUID.randomUUID()}", weighed("0", "1"), 404) },
            { adjust(partPath, staged(null, 0, -1), 400) },
            { adjust(partPath, staged(null, 0, 0), 400) },
            { adjust(partPath, staged("Pintura", 0, 5), 409) },
            { adjust("$stock/parts/${UUID.randomUUID()}", staged(null, 0, 1), 404) },
            { adjust(productPath, counted(0, -1), 400) },
            { adjust(productPath, counted(0, 0), 400) },
            { adjust("$stock/products/${UUID.randomUUID()}", counted(0, 1), 404) },
        )
        assertEquals(1, rows("stock_movement"))
        assertEquals(0, rows("piece_movement"))
        assertEquals(emptyList<String>(), audited())
    }

    private fun enter(kind: String, quantity: Int, status: Int = 200) = UUID.randomUUID().also { key ->
        put("$partPath/movements/$key", mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem"), status)
    }

    @Test fun aPartIsAdjustedInTheReadyStockAndInEachStage() {
        val route = listOf(RouteStep("Corte"), RouteStep("Montagem"))
        val draft = sheets.create(GroupId(group), kit, Sheet(listOf(PieceLine(side, 2, route)), emptyList()))
        sheets.publish(GroupId(group), kit, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        enter("opening", 40)
        enter("reserve", 8)
        val key = UUID.randomUUID()
        adjust(partPath, staged(null, 40, 25), key = key)
        adjust(partPath, staged(null, 40, 25), key = key)
        assertEquals(listOf("25", "8", "17"), get(partPath).values("physical", "reserved", "free"))
        adjust(partPath, staged(null, 40, 30), 409)
        adjust(partPath, staged(null, 25, 24), 409, key)
        adjust(partPath, staged("Corte", 0, 6))
        adjust(partPath, staged(null, 25, 5))
        val detail = get(partPath)
        assertEquals(listOf("5", "8", "-3"), detail.values("physical", "reserved", "free"))
        assertEquals(listOf("Corte" to 6), detail["stages"].toList().map { it["stage"].stringValue() to it["physical"].intValue() })
        val lines = detail["history"]["items"].toList().filter { it["kind"].stringValue() == "adjust" }
        assertEquals(
            listOf(listOf("-20", "De 25 para 5"), listOf("6", "De 0 para 6"), listOf("-15", "De 40 para 25")),
            lines.map { it.values("physical", "reason") },
        )
        assertFalse(lines.any { it["reversible"].booleanValue() })
        assertEquals(
            listOf(
                "Lateral · Pronta: de 40 para 25 peças",
                "Lateral · Corte: de 0 para 6 peças",
                "Lateral · Pronta: de 25 para 5 peças",
            ),
            audited(),
        )
    }

    /** O ajuste se corrige com outro ajuste: o estorno dele é recusado, e o ajuste para mais deixa de ser um lançamento. */
    @Test fun theAdjustmentIsNotReversedAndTheOldUpwardMoveStaysReadable() {
        enter("opening", 10)
        val key = UUID.randomUUID()
        adjust(partPath, staged(null, 10, 12), key = key)
        fun undo(origin: UUID, quantity: Int, status: Int) = put(
            "$partPath/movements/${UUID.randomUUID()}",
            mapOf("kind" to "reversal", "quantity" to quantity, "reason" to "Engano", "origin" to origin),
            status,
        )
        assertEquals("O ajuste do estoque se corrige com outro ajuste.", undo(key, 2, 409))
        enter("gain", 3, 400)
        // Um ajuste para mais lançado antes: continua no histórico e se estorna.
        val old = UUID.randomUUID()
        db.update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,actor_subject,actor_issuer)
            values(?,?,?,'gain',3,3,0,'Achadas','ajuste','teste')""",
            plant,
            side,
            old,
        )
        val line = get(partPath)["history"]["items"].toList().single { it["id"].stringValue() == old.toString() }
        assertEquals(listOf("gain", "true"), line.values("kind", "reversible"))
        undo(old, 3, 200)
        assertEquals("12", get(partPath)["physical"].asString())
    }

    @Test fun aProductIsAdjustedAtAnyMomentWithoutTouchingItsOpening() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$kit/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        db.update("update finished_stock set sale_reserved=6 where plant_id=? and product_id=?", plant, kit)
        val key = UUID.randomUUID()
        adjust(productPath, counted(10, 14), key = key)
        adjust(productPath, counted(10, 14), key = key)
        assertEquals(listOf("10", "14", "6", "8"), get(productPath).values("opening", "physical", "reserved", "available"))
        adjust(productPath, counted(10, 9), 409)
        adjust(productPath, counted(14, 9), 409, key)
        adjust(productPath, counted(14, 1))
        val balance = get(productPath)
        assertEquals(listOf("10", "1", "6", "-5"), balance.values("opening", "physical", "reserved", "available"))
        assertEquals(
            listOf(listOf("14", "1", "Direção de teste"), listOf("10", "14", "Direção de teste")),
            balance["adjustments"]["items"].toList().map { it.values("previous", "target", "actorName") },
        )
        assertEquals(listOf("Kit Festa: de 10 para 14 unidades", "Kit Festa: de 14 para 1 unidade"), audited())
        // Quem não vê as pessoas do estoque vê o ajuste sem o nome.
        val hidden = get(productPath, person("stock.open"))["adjustments"]["items"].toList()
        assertEquals(listOf(false, false), hidden.map { it.has("actorName") && !it["actorName"].isNull })
        // Nenhuma venda sai do que não há, e um novo ajuste para cima devolve o disponível.
        adjust(productPath, counted(1, 20))
        assertEquals(listOf("20", "14"), get(productPath).values("physical", "available"))
    }

    /** O produto que nunca teve kit também se ajusta; depois disso, mesmo de volta a zero, não há mais inventário inicial a lançar. */
    @Test fun anAdjustedProductNoLongerTakesAnOpening() {
        val opening = "/api/units/$plant/sales/products/$kit/opening"
        assertEquals("false", get("$stock/products").single()["opened"].asString())
        adjust(productPath, counted(0, 3))
        assertEquals(listOf("3", "true"), get(productPath).values("physical", "opened"))
        assertEquals("Inventário inicial já registrado.", put("$opening/${UUID.randomUUID()}", mapOf("quantity" to 14), 409))
        adjust(productPath, counted(3, 0))
        assertEquals("true", get("$stock/products").single()["opened"].asString())
        put("$opening/${UUID.randomUUID()}", mapOf("quantity" to 14), 409)
        assertEquals("0", get(productPath)["physical"].asString())
    }

    @Test fun onlyTheAdministratorAdjusts() {
        put("$materialPath/opening/${UUID.randomUUID()}", mapOf("quantity" to "30", "unitId" to unit))
        val keeper = person("stock.open", "stock.write", "stock.data.costs", "stock.data.people", "sales.open", "sales.stock.unit")
        assertAll(
            { adjust(materialPath, weighed("30", "31"), 403, actor = keeper) },
            { adjust(partPath, staged(null, 0, 5), 403, actor = keeper) },
            { adjust(productPath, counted(0, 5), 403, actor = keeper) },
        )
        assertEquals("30", get(materialPath)["physical"].stringValue())
        assertEquals(listOf(1, 0, 0), listOf("stock_movement", "piece_movement", "finished_stock").map(::rows))
        assertEquals(emptyList<String>(), audited())
        val denied = "select sum(occurrences) from access_audit where plant_id=? and result='denied'"
        assertEquals(3, db.one(denied, Int::class.java, plant))
    }
}
