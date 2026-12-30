package erp

import erp.costs.application.StageRatesChanged
import erp.shared.adapters.persistence.one
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** O R$/hora gravado pela gestão volta preenchido na próxima simulação do produto. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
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

    private fun save(body: String, actor: RequestPostProcessor = admin) = mvc.put(path) {
        with(actor)
        contentType = MediaType.APPLICATION_JSON
        content = body
    }.andReturn().response.status

    private fun audits() = db.one("select count(*) from access_audit where action='costs.stage-rate.change'", Int::class.java)

    @Test fun savesOnlyChangedRatesAndKeepsTheOthers(events: ApplicationEvents) {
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
        // Revalidação da V12: o motivo traz a etapa e a taxa, sem o mapa do Kotlin.
        val reason = "select reason from access_audit where action='costs.stage-rate.change' order by id desc limit 1"
        assertEquals("Limpeza: 0.00", db.one(reason, String::class.java))
        for (body in listOf("{}", """{"Corte Laser":"10.555"}""", """{"Corte Laser":"-1"}""")) {
            assertEquals(400, save(body), body)
        }
        // Revalidação R3B: acima do teto, o motivo diz o teto, como a tela.
        val above = mvc.put(path) {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"Corte Laser":"99999999999999"}"""
        }.andReturn().response
        assertEquals(400, above.status)
        val refusal = json.readTree(above.contentAsString)["error"].stringValue()
        assertEquals("Informe o R$/hora de Corte Laser de até R$ 1.000.000.000,00.", refusal)
        assertEquals(mapOf("Corte Laser" to "10.50", "Limpeza" to "0.00"), read())
        // O fato sai só quando alguma taxa muda e traz só as etapas alteradas (C9).
        val eduk = PlantId("eduk")
        assertEquals(
            listOf(StageRatesChanged(eduk, setOf("Corte Laser", "Limpeza")), StageRatesChanged(eduk, setOf("Limpeza"))),
            events.stream(StageRatesChanged::class.java).toList(),
        )
    }

    /** C5: a taxa por hora é configuração da gestão; quem só simula, mesmo vendo os custos, não altera nada. */
    @Test fun onlyWhoWritesCostsSavesTheRates() {
        val id = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values (?,'mundo-eduk',?,?,'Orçamentista')",
            id,
            System.getenv("OIDC_ISSUER"),
            id.toString(),
        )
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", id)
        fun allow(key: String) =
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values ('eduk',?,?,'allow')", id, key)
        listOf("costs.open", "costs.simulate", "costs.data.costs", "costs.data.prices", "costs.data.margin").forEach(::allow)
        val person = jwt().jwt { it.subject(id.toString()).issuer(System.getenv("OIDC_ISSUER")) }
        val before = audits()
        assertEquals(403, save("""{"Corte":"10"}""", person))
        assertEquals(emptyMap<String, String>(), read())
        assertEquals(before, audits())
        allow("costs.write")
        assertEquals(200, save("""{"Corte":"10"}""", person))
        assertEquals(mapOf("Corte" to "10.00"), read())
    }
}
