package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Decisão D2 do merge do #44 no #45, na fábrica eduk semeada: o material da etapa da ficha do produto sai no apontamento da
 * etapa, uma vez só. O kit leva 2 Casas (linha com roteiro) com 0,5 L de tinta por kit na Pintura, o roteiro do produto com 1
 * caixa por kit na Montagem e 1 caixa direta; a OS de 4 kits reserva 2 L de tinta e 8 caixas e consome isso, nem mais.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StepMaterialFlowTest @Autowired constructor(val mvc: MockMvc, val json: ObjectMapper, val catalog: CatalogService) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, if (unit == null) "contagem" else "", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, input, null)
    }

    private fun send(path: String, body: Any? = null, post: Boolean = false): MockHttpServletResponse {
        val request: MockHttpServletRequestDsl.() -> Unit = {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }
        return (if (post) mvc.post(path, dsl = request) else mvc.put(path, dsl = request)).andReturn().response
    }

    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun physical(material: Item) = ok(
        mvc.get("$units/stock/materials/${material.id}") {
            with(admin)
        }.andReturn().response,
    )["physical"]
        .stringValue()

    @Test fun theStepMaterialLeavesAtItsReportOnceAndNotAgainAtTheEnd() {
        val (liter, box) = item(Kind.UNIT, "L") to item(Kind.UNIT, "CX")
        val (paint, carton) = item(Kind.MATERIAL, "Tinta", liter) to item(Kind.MATERIAL, "Caixa", box)
        val (house, product) = item(Kind.PART, "Casa") to item(Kind.PRODUCT, "Kit")
        fun uses(material: Item, unit: Item, perKit: Number) = mapOf(
            "kind" to "material",
            "name" to material.value.name,
            "materialId" to material.id,
            "unitId" to unit.id,
            "quantity" to perKit,
        )
        val painting = mapOf("name" to "Pintura", "parameters" to listOf(uses(paint, liter, 0.5)))
        val sheet = mapOf(
            "pieces" to listOf(mapOf("partId" to house.id, "quantity" to 2, "steps" to listOf("Corte", painting))),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
            "productSteps" to listOf(mapOf("name" to "Montagem", "parameters" to listOf(uses(carton, box, 1)))),
        )
        val draft = ok(send("$units/products/${product.id}/drafts", sheet, post = true))["id"].stringValue()
        ok(send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true))
        for ((material, unit) in listOf(paint to liter, carton to box)) {
            ok(send("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to "20")))
        }
        val order = "$units/production-orders/${UUID.randomUUID()}"
        ok(send(order, mapOf("productId" to product.id, "version" to 1, "quantity" to 4)))
        ok(send("$order/release"))
        fun report(piece: Int, step: Int, done: Int) =
            ok(send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to done)))
        report(0, 0, 8)
        report(0, 1, 3)
        // 3 Casas pintadas: 3 × 0,5 L ÷ 2 Casas por kit = 0,75 L; nenhuma caixa antes do roteiro do produto.
        assertEquals(listOf("19.25", "20"), listOf(physical(paint), physical(carton)))
        report(0, 1, 5)
        report(1, 0, 4)
        // 4 kits montados: 4 caixas da etapa e 4 diretas; a tinta não sai de novo no fim.
        assertEquals(listOf("18", "12"), listOf(physical(paint), physical(carton)))
        val used = ok(mvc.get("$order/execution") { with(admin) }.andReturn().response)["materials"].values()
            .associate { it["name"].stringValue() to it["consumed"].stringValue() }
        assertEquals(mapOf("Tinta" to "2", "Caixa" to "8"), used)
    }
}
