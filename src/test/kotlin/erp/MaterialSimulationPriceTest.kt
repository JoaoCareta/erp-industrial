package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/** A simulação de custo usa o preço digitado do material, sem compra lançada, e o preço volta preenchido. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaterialSimulationPriceTest @Autowired constructor(
    private val mvc: MockMvc,
    private val json: ObjectMapper,
    private val db: JdbcTemplate,
    private val catalog: CatalogService,
    private val sheets: SheetService,
) {
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val unit = "/api/units/eduk/costs"

    private fun read(path: String) =
        json.readTree(mvc.get(unit + path) { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray)

    private fun send(path: String, body: String, post: Boolean = false) = (
        if (post) {
            mvc.post(unit + path) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = body
            }
        } else {
            mvc.put(unit + path) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = body
            }
        }
        ).andReturn().response

    private fun audits() =
        db.queryForObject("select count(*) from access_audit where action='costs.material-price.change'", Int::class.java)!!

    @Test fun typedMaterialPriceCostsTheKitWithoutPurchases() {
        val id = UUID.randomUUID().toString().take(8)
        val group = GroupId(db.queryForObject("select group_id from plant where id='eduk'", String::class.java)!!)
        val un = catalog.save(group, Kind.UNIT, ItemInput("U-$id", "Placa", "quantidade"), null).id
        val cat = catalog.save(group, Kind.CATEGORY, ItemInput("C-$id", "Chapas"), null).id
        val mdf = catalog.save(group, Kind.MATERIAL, ItemInput("M-$id", "MDF teste", categoryId = cat, unitId = un), null).id
        val product = catalog.save(group, Kind.PRODUCT, ItemInput("P-$id", "Casinha"), null).id
        val part = catalog.save(group, Kind.PART, ItemInput("PE-$id", "Parede"), null).id
        val draft = sheets.create(
            group,
            product,
            Sheet(listOf(PieceLine(part, 1, listOf("Corte"))), listOf(MaterialLine(mdf, un, BigDecimal("0.25")))),
        )
        val version = sheets.publish(group, product, draft.id, draft.revision, "Engenharia de teste")
        val materials = "/products/$product/versions/$version/materials"

        val listed = read(materials).single()
        assertEquals(mdf.toString(), listed["id"].stringValue())
        assertEquals("0.25", listed["perKit"].stringValue())
        assertTrue(listed["price"].isNull)

        val simulation = "/products/$product/versions/$version/simulation"
        val quote = json.readTree(
            send(
                simulation,
                """{"method":"last","stages":[{"name":"Corte","rate":"0"}],"external":"1","materials":{"$mdf":"40"}}""",
                post = true,
            )
                .also { assertEquals(200, it.status, it.contentAsString) }.contentAsString,
        )
        assertEquals("11.00", quote["direct"].stringValue())
        assertEquals("10.00", quote["materials"][0]["amount"].stringValue())

        val before = audits()
        assertEquals(200, send("/material-prices", """{"$mdf":"40"}""").status)
        assertEquals("40.00", read(materials).single()["price"].stringValue())
        assertEquals(200, send("/material-prices", """{"$mdf":"40.00"}""").status)
        assertEquals(before + 1, audits())
        for (body in listOf("{}", """{"x":"1"}""", """{"$mdf":"1.234"}""")) {
            assertEquals(400, send("/material-prices", body).status, body)
        }
        assertEquals(
            400,
            send(
                simulation,
                """{"method":"last","stages":[{"name":"Corte","rate":"0"}],"external":"0","materials":{"$mdf":"-1"}}""",
                post = true,
            )
                .status,
        )
    }
}
