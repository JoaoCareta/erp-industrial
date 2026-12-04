package erp

import erp.shared.adapters.persistence.one
import org.junit.jupiter.api.Assertions.assertEquals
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
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

/** O R$/hora digitado na simulação volta preenchido na próxima abertura do produto. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StageRateSettingsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val json: ObjectMapper,
    private val db: JdbcTemplate,
) {
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val path = "/api/units/eduk/costs/stage-rates"

    private fun read(): Map<String, String> {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString).properties().associate { it.key to it.value.stringValue() }
    }

    private fun save(body: String) = mvc.put(path) {
        with(admin)
        contentType = MediaType.APPLICATION_JSON
        content = body
    }.andReturn().response.status

    private fun audits() = db.one("select count(*) from access_audit where action='costs.stage-rate.change'", Int::class.java)

    @Test fun savesOnlyChangedRatesAndKeepsTheOthers() {
        assertEquals(emptyMap<String, String>(), read())
        val before = audits()
        assertEquals(200, save("""{"Corte Laser":"10.5","Limpeza":"20"}"""))
        assertEquals(mapOf("Corte Laser" to "10.50", "Limpeza" to "20.00"), read())
        assertEquals(before + 1, audits())
        assertEquals(200, save("""{"Corte Laser":"10.50","Limpeza":"20.00"}"""))
        assertEquals(before + 1, audits())
        assertEquals(200, save("""{"Limpeza":"0"}"""))
        assertEquals(mapOf("Corte Laser" to "10.50", "Limpeza" to "0.00"), read())
        assertEquals(before + 2, audits())
        for (body in listOf("{}", """{"Corte Laser":"10.555"}""", """{"Corte Laser":"-1"}""")) {
            assertEquals(400, save(body), body)
        }
        assertEquals(mapOf("Corte Laser" to "10.50", "Limpeza" to "0.00"), read())
    }
}
