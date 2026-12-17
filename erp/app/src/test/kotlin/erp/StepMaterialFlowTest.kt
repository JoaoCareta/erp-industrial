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
 * Decisões D2 e A do merge do #44 no #45, na fábrica eduk semeada, com a OS do formato antigo (a Casa com roteiro na linha, sem
 * ficha de peça): o material da etapa sai no apontamento da etapa, uma vez só, e o resto da OS segue informado. O kit leva 2
 * Casas com 0,5 L de tinta por kit na Pintura, o roteiro do produto com 1 filme por kit na Montagem, e meia placa e 1 caixa
 * diretas. Na OS de 4 kits, tinta e filme saem sozinhos; a placa sai pelo consumo informado, e a caixa nem no fim.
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
        val (liter, box, plateUnit) = Triple(item(Kind.UNIT, "L"), item(Kind.UNIT, "CX"), item(Kind.UNIT, "PL"))
        val (paint, film) = item(Kind.MATERIAL, "Tinta", liter) to item(Kind.MATERIAL, "Filme", box)
        val (carton, plate) = item(Kind.MATERIAL, "Caixa", box) to item(Kind.MATERIAL, "Placa", plateUnit)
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
            "materials" to listOf(
                mapOf("materialId" to plate.id, "unitId" to plateUnit.id, "quantity" to 0.5),
                mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1),
            ),
            "productSteps" to listOf(mapOf("name" to "Montagem", "parameters" to listOf(uses(film, box, 1)))),
        )
        val draft = ok(send("$units/products/${product.id}/drafts", sheet, post = true))["id"].stringValue()
        ok(send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true))
        val stock = listOf(paint to liter, film to box, carton to box, plate to plateUnit)
        for ((material, unit) in stock) {
            ok(send("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to "20")))
        }
        val order = "$units/production-orders/${UUID.randomUUID()}"
        ok(send(order, mapOf("productId" to product.id, "version" to 1, "quantity" to 4)))
        ok(send("$order/release"))
        fun report(piece: Int, step: Int, done: Int, typed: Map<String, Any>? = null) = ok(
            send(
                "$order/reports/${UUID.randomUUID()}",
                mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to done, "consumption" to typed, TOOK),
            ),
        )
        fun physical() = listOf(paint, film, plate, carton).map { physical(it) }
        // O corte com 2 placas informadas: a placa sai uma vez, pelo consumo informado.
        report(0, 0, 8, mapOf("materialId" to plate.id, "quantity" to "2"))
        assertEquals(listOf("20", "20", "18", "20"), physical())
        // 3 Casas pintadas: 3 × 0,5 L ÷ 2 Casas por kit = 0,75 L.
        report(0, 1, 3)
        assertEquals(listOf("19.25", "20", "18", "20"), physical())
        report(0, 1, 5)
        report(1, 0, 4)
        // 4 kits montados: 4 filmes da etapa; a caixa direta não sai sozinha no fim, e a tinta não sai de novo.
        assertEquals(listOf("18", "16", "18", "20"), physical())
        val execution = ok(mvc.get("$order/execution") { with(admin) }.andReturn().response)["materials"].values()
        val used = execution.associate { it["name"].stringValue() to it["consumed"].stringValue() }
        assertEquals(mapOf("Tinta" to "2", "Filme" to "4", "Placa" to "2", "Caixa" to "0"), used)
        val automatic = execution.filter { it.has("automatic") }.map { it["name"].stringValue() }.toSet()
        assertEquals(setOf("Tinta", "Filme"), automatic)
    }
}
