package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * P7.6 (achado C9): as sondas da auditoria entre dois clientes, a cada PR. A Mundo Eduk (`eduk`) e o grupo de
 * demonstração (`birigui`, `aracatuba`) fazem o papel de dois clientes no mesmo banco.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TenantIsolationTest @Autowired constructor(private val mvc: MockMvc, private val db: JdbcTemplate) {
    private fun token(subject: String) = jwt().jwt { it.subject(subject).issuer(System.getenv("OIDC_ISSUER")) }

    /** Administrador do grupo Mundo Eduk inteiro. */
    private val edukAdmin = token("00000000-0000-4000-8000-000000000002")

    /** Pessoa do grupo de demonstração, em Birigui. */
    private val demoPerson = "00000000-0000-4000-8000-000000000004"

    @Test fun aTokenOfOneClientReachesNoPlantOfTheOther() {
        for (path in listOf(
            "/api/units/birigui/catalog/part",
            "/api/units/birigui/production-orders",
            "/api/units/birigui/stock/materials",
            "/api/units/birigui/outsourcing",
            "/api/units/birigui/dashboard?from=2026-01-01&until=2026-01-02",
            "/api/units/birigui/user-administration",
            "/api/units/birigui/user-administration/people",
        )) {
            assertEquals(403, mvc.get(path) { with(edukAdmin) }.andReturn().response.status, path)
        }
    }

    @Test fun idsOfTheOtherClientAreNotFoundThroughOwnPlants() {
        mvc.get("/api/units/eduk/user-administration/people/$demoPerson") { with(edukAdmin) }
            .andExpect { status { isNotFound() } }
        val item = UUID.randomUUID()
        db.update(
            "insert into item(id,group_id,kind,code,name,dimension,active) values(?,'grupo-demo','part',?,'Peça demo','',true)",
            item,
            "DEMO-" + item.toString().take(8),
        )
        mvc.get("/api/units/eduk/catalog/part/$item/photo") { with(edukAdmin) }.andExpect { status { isNotFound() } }
        // Sem versões do produto alheio: a mesma resposta de um produto que não existe.
        for (product in listOf(item, UUID.randomUUID())) {
            mvc.get("/api/units/eduk/products/$product/versions") { with(edukAdmin) }.andExpect { content { json("[]") } }
        }
    }

    @Test fun anAdministratorOfOneClientAdministersNothingOfTheOther() {
        val administration = "/api/units/birigui/user-administration"
        mvc.put("$administration/people/$demoPerson") {
            with(edukAdmin)
            contentType = APPLICATION_JSON
            content = """{"name":"Tomada","revision":1,"administrator":true}"""
        }.andExpect { status { isForbidden() } }
        mvc.delete("$administration/people/$demoPerson?revision=1") { with(edukAdmin) }.andExpect { status { isForbidden() } }
        mvc.post("$administration/people") {
            with(edukAdmin)
            contentType = APPLICATION_JSON
            content = """{"name":"Intrusa","login":"intrusa","temporaryPassword":"senha-de-entrada-longa"}"""
        }.andExpect { status { isForbidden() } }
        mvc.post("/api/units/birigui/catalog/part") {
            with(edukAdmin)
            contentType = APPLICATION_JSON
            content = """{"code":"INTRUSA","name":"Intrusa"}"""
        }.andExpect { status { isForbidden() } }
    }
}
