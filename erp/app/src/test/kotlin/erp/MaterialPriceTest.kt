package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID

/** O preço por unidade da matéria-prima em Compras: a cópia do custo do inventário inicial (V7). */
@SpringBootTest
@AutoConfigureMockMvc
class MaterialPriceTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
) {
    private val account = UUID.randomUUID()
    private val group = "price-group-$account"
    private val plant = "price-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(issuer) }
    private val units = "/api/units/$plant"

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

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = category, unitId = unit),
        null,
    ).id
    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private fun material() = item(Kind.MATERIAL, "Placa de MDF", item(Kind.CATEGORY, "Madeira"), unit)

    private fun put(path: String, body: Any? = null, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.put(path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun purchase(material: UUID, date: String, amount: String = "100") = put(
        "$units/purchases/${UUID.randomUUID()}",
        mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to amount,
            "date" to date,
            "supplier" to "Madeireira",
        ),
    )

    private fun <T : Any> stored(material: UUID, column: String, type: Class<T>): T =
        db.one("select $column from material_price where plant_id=? and material_id=?", type, plant, material)

    /**
     * Composição, 1.2: a V7 copia o custo do inventário inicial como preço digitado, com o `set_at` na véspera da primeira
     * compra do material (a compra continua vencendo) ou, sem compra, no instante da cópia; rodar de novo não copia nada.
     */
    @Test fun theOpeningCostBecomesATypedPriceOlderThanEveryPurchase() {
        val (bought, opened) = List(2) { material() }
        for (material in listOf(bought, opened)) {
            put("$units/stock/materials/$material/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "10"))
        }
        purchase(bought, "2026-11-05")
        purchase(bought, "2026-11-03")
        db.update("update stock_account set opening_cost=35.90 where plant_id=? and material_id in (?,?)", plant, bought, opened)
        val expected = db.one(
            """select count(*) from stock_account a where opening_cost is not null
            and not exists (select 1 from material_price m where m.plant_id=a.plant_id and m.material_id=a.material_id)""",
            Int::class.java,
        )
        val copy = checkNotNull(javaClass.getResource("/db/erp/V7__purchasing_copy_opening_cost.sql")) { "V7 ausente" }.readText()
        assertEquals(expected, db.update(copy))
        assertEquals(0, db.update(copy))
        for (material in listOf(bought, opened)) {
            assertEquals(0, BigDecimal("35.90").compareTo(stored(material, "unit_price", BigDecimal::class.java)))
        }
        assertEquals(LocalDateTime.parse("2026-11-02T00:00"), stored(bought, "set_at", LocalDateTime::class.java))
        assertTrue(stored(opened, "set_at", LocalDateTime::class.java) > LocalDateTime.parse("2026-11-05T00:00"))
    }
}
