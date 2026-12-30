package erp

import erp.access.adapters.OwnInstallation
import erp.access.adapters.directory.DirectorySettings
import erp.access.adapters.persistence.JdbcTenants
import erp.shared.kernel.GroupId
import erp.shared.web.TenantAuthentication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.util.Base64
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
            "/api/units/birigui/outsourcing/partners",
            "/api/units/birigui/outsourcing/statement",
            "/api/units/birigui/productivity?from=2026-01-01&until=2026-01-02",
            "/api/units/birigui/productivity/people/$demoPerson/reports?from=2026-01-01&until=2026-01-02",
            "/api/units/birigui/productivity/machines",
            "/api/units/birigui/productivity/maintenance?from=2026-01-01&until=2026-01-02",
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
        // ADR 0020: a versão da ficha alheia não é excluída, nem pela fábrica do outro cliente nem pela própria.
        val draft = UUID.randomUUID()
        db.update("insert into draft(id,product_id,revision,body) values(?,?,1,'{}')", draft, item)
        db.update("insert into publication(product_id,version,draft_id,actor,body) values(?,1,?,'teste','{}')", item, draft)
        for ((plant, status) in listOf("eduk" to 404, "birigui" to 403)) {
            val response = mvc.delete("/api/units/$plant/parts/$item/versions/1") { with(edukAdmin) }.andReturn().response
            assertEquals(status, response.status, plant)
        }
        assertEquals(0, db.queryForList("select 1 from removed_publication where product_id=?", item).size)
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

    /** Token sem assinatura válida, só para o resolvedor ler o emissor: o emissor decide antes da assinatura. */
    private fun bearer(issuer: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun part(json: String) = encoder.encodeToString(json.toByteArray())
        return "Bearer " + part("""{"alg":"RS256"}""") + "." + part("""{"iss":"$issuer","sub":"x"}""") + ".c2ln"
    }

    @Test fun onlyIssuersOfActiveClientsAreAccepted() {
        // Login por cliente, fase 1: emissor desconhecido nem chega à assinatura.
        mvc.get("/api/me/context") { header("Authorization", bearer("https://desconhecido.example/realms/x")) }
            .andExpect { status { isUnauthorized() } }
        val issuers = TenantAuthentication { if (it == "https://a.example/realms/a") "http://127.0.0.1:1/certs" else null }
        assertSame(issuers.resolve("https://a.example/realms/a"), issuers.resolve("https://a.example/realms/a"))
        assertThrows<InvalidBearerTokenException> { issuers.resolve("https://b.example/realms/b") }
    }

    @Test fun aSuspendedClientLosesAccessAtOnceAndComesBackWhenReactivated() {
        // P6.6: suspender o cliente bloqueia o emissor e todas as contas do grupo, sem esperar o token vencer.
        val regional = token("00000000-0000-4000-8000-000000000006")
        mvc.get("/api/me/context") { with(regional) }.andExpect { status { isOk() } }
        db.update("update tenant set active=false, suspended_at=utc_timestamp(6) where group_id='grupo-demo'")
        mvc.get("/api/me/context") { with(regional) }.andExpect { status { isForbidden() } }
        mvc.get("/api/me/context") { with(edukAdmin) }.andExpect { status { isOk() } }
        db.update("update tenant set active=true, suspended_at=null where group_id='grupo-demo'")
        mvc.get("/api/me/context") { with(regional) }.andExpect { status { isOk() } }
    }

    @Test fun eachClientReceivesOnlyItsOwnFinanceAddress() {
        // ADR 0038: o administrador recebe o endereço do próprio cliente. A gerência regional administra só Birigui.
        val regional = "00000000-0000-4000-8000-000000000006"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('birigui',?,true)", regional)
        fun register(group: String, url: String?) = db.update("update tenant set finance_url=? where group_id=?", url, group)
        fun context(person: RequestPostProcessor) = mvc.get("/api/me/context") { with(person) }
        register("mundo-eduk", "https://financeiro.eduk.example")
        context(edukAdmin).andExpect { jsonPath("$.units[0].financeUrl") { value("https://financeiro.eduk.example") } }
        context(token(regional)).andExpect {
            jsonPath("$.units[0].id") { value("aracatuba") }
            jsonPath("$.units[0].financeUrl") { isEmpty() }
            jsonPath("$.units[1].financeUrl") { isEmpty() }
        }
        register("grupo-demo", "https://financeiro.demo.example")
        register("mundo-eduk", null)
        context(edukAdmin).andExpect { jsonPath("$.units[0].financeUrl") { isEmpty() } }
        context(token(regional)).andExpect {
            jsonPath("$.units[0].financeUrl") { isEmpty() }
            jsonPath("$.units[1].financeUrl") { value("https://financeiro.demo.example") }
        }
    }

    @Test fun anAccountOnlyCountsWithTheIssuerOfItsOwnGroup() {
        // A conta do grupo de demonstração com o emissor de outro cliente não é reconhecida.
        val foreign = "https://outro-cliente.example/realms/outro"
        val subject = UUID.randomUUID().toString()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,'grupo-demo',?,?,'Fora do realm')",
            UUID.randomUUID(),
            foreign,
            subject,
        )
        mvc.get("/api/me/context") { with(jwt().jwt { it.subject(subject).issuer(foreign) }) }
            .andExpect { status { isForbidden() } }
    }

    @Test fun theLoginPageFindsTheClientByItsAddressAndRevealsNoOther() {
        // Login por cliente, fase 3: o endereço escolhe a empresa e o realm, sem login.
        mvc.get("/api/tenant") { header("Host", "localhost") }.andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Mundo Eduk") }
            jsonPath("$.realm") { value("industrial") }
            jsonPath("$.clientId") { value("erp-web") }
        }
        mvc.get("/api/tenant") { header("X-Forwarded-Host", "LOCALHOST:18080, proxy.interno") }.andExpect { status { isOk() } }
        mvc.get("/api/tenant") { header("Host", "outra-empresa.example") }.andExpect {
            status { isNotFound() }
            jsonPath("$.error") { value("Empresa não encontrada.") }
        }
        // Com um cliente só, qualquer endereço leva a ele: não há outro a revelar.
        db.update("delete from tenant where group_id<>'mundo-eduk'")
        mvc.get("/api/tenant") { header("Host", "outra-empresa.example") }.andExpect { status { isOk() } }
        db.update("update tenant set active=false, suspended_at=utc_timestamp(6) where group_id='mundo-eduk'")
        mvc.get("/api/tenant") { header("Host", "localhost") }.andExpect { status { isNotFound() } }
    }

    @Test fun theInstallationIssuerUsesTheKeysAddressOfTheRunningProcess() {
        val issuer = System.getenv("OIDC_ISSUER")
        db.update("update tenant set jwks_uri='http://migracao.invalid/certs' where issuer=?", issuer)
        db.createGroup("outro-cliente")
        db.update(
            "update tenant set issuer='https://outro.example/realms/outro', jwks_uri='http://outro/certs' where group_id='outro-cliente'",
        )
        val tenants = JdbcTenants(db, OwnInstallation(issuer, "http://identity/certs"))
        assertEquals("http://identity/certs", tenants.jwks(issuer))
        assertEquals("http://outro/certs", tenants.jwks("https://outro.example/realms/outro"))
        assertEquals("http://migracao.invalid/certs", JdbcTenants(db, OwnInstallation(issuer, "")).jwks(issuer))
    }

    @Test fun onlyTokensIssuedForTheErpApiAreAccepted() {
        assertTrue(TenantAuthentication.forErp(listOf("conta", "erp-api")))
        assertFalse(TenantAuthentication.forErp(listOf("conta")))
        assertFalse(TenantAuthentication.forErp(null))
    }

    @Test fun theAddressComesFromTheProxyAndASingleClientAnswersAnyAddress() {
        mvc.get("/api/tenant") { header("X-Forwarded-Host", "LOCALHOST:18080, proxy.interno") }
            .andExpect { status { isOk() } }
        mvc.get("/api/tenant") { header("X-Forwarded-Host", "") }.andExpect { status { isOk() } }
        mvc.get("/api/tenant") { header("Host", "outro.example") }.andExpect { status { isNotFound() } }
        db.update("delete from tenant where group_id<>'mundo-eduk'")
        mvc.get("/api/tenant") { header("Host", "outro.example") }.andExpect { status { isOk() } }
    }

    @Test fun eachClientSecretComesFromItsOwnFileAndTheOriginalOneOnlyServesTheInstallationIssuer() {
        val folder = Files.createTempDirectory("segredos")
        Files.writeString(folder.resolve("acme.secret"), "segredo-acme" + System.lineSeparator())
        Files.writeString(folder.resolve("vazio.secret"), " ")
        val settings =
            DirectorySettings(OwnInstallation("https://erp/realms/industrial"), "http://kc", "erp-directory", "original", folder.toString())
        assertEquals("segredo-acme", settings.secretFor("https://acme/realms/acme", GroupId("acme")))
        assertNull(settings.secretFor("https://erp/realms/industrial", GroupId("vazio")))
        assertEquals("original", settings.secretFor("https://erp/realms/industrial", GroupId("mundo-eduk")))
        assertNull(settings.secretFor("https://outro/realms/outro", GroupId("outro")))
        val withoutFolder = DirectorySettings(OwnInstallation("https://erp/realms/industrial"), "http://kc", "erp-directory", "original")
        assertEquals("original", withoutFolder.secretFor("https://erp/realms/industrial", GroupId("acme")))
    }
}
