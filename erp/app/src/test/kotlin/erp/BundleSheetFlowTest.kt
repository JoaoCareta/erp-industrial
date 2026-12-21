package erp

import erp.engineering.application.CatalogService
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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

/** Kit de produtos (ADR 0028): o kit é um produto marcado, com ficha de produtos acabados, matérias-primas e etapas. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BundleSheetFlowTest @Autowired constructor(val mvc: MockMvc, val json: ObjectMapper, val catalog: CatalogService) {
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)

    private fun send(request: MockHttpServletRequestDsl, body: Any) {
        request.with(admin)
        request.contentType = MediaType.APPLICATION_JSON
        request.content = json.writeValueAsString(body)
    }
    private fun post(path: String, body: Any) = mvc.post(path) { send(this, body) }.andReturn().response
    private fun put(path: String, body: Any) = mvc.put(path) { send(this, body) }.andReturn().response
    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }
    private fun refused(response: MockHttpServletResponse, status: Int, message: String) {
        assertEquals(status, response.status, response.contentAsString)
        assertEquals(Text.sentence(message), json.readTree(response.contentAsString)["error"].stringValue())
    }
    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    /** Decisão 1 do plano: o kit é cadastrado como produto marcado; editar sem a marca a mantém, e só produto vira kit. */
    @Test fun aBundleIsAProductMarkedAsKit() {
        val created = ok(post("$units/catalog/product", mapOf("code" to "KIT-$code", "name" to "Kit Ninja", "isBundle" to true)))
        assertTrue(created["value"]["isBundle"].booleanValue())
        val path = "$units/catalog/product/${created["id"].stringValue()}"
        assertTrue(ok(put(path, mapOf("code" to "KIT-$code", "name" to "Kit Ninja 2")))["value"]["isBundle"].booleanValue())
        val listed = read("$units/catalog/product").single { it["id"] == created["id"] }
        assertEquals("Kit Ninja 2", listed["value"]["name"].stringValue())
        assertTrue(listed["value"]["isBundle"].booleanValue())
        assertFalse(ok(put(path, mapOf("code" to "KIT-$code", "name" to "Kit Ninja 2", "isBundle" to false)))["value"]["isBundle"].booleanValue())
        refused(post("$units/catalog/part", mapOf("code" to "P-$code", "name" to "Peça", "isBundle" to true)), 400, "Somente produtos podem ser kits")
        val part = ok(post("$units/catalog/part", mapOf("code" to "P-$code", "name" to "Peça")))
        assertFalse(part["value"].has("isBundle"))
    }
}
