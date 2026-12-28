package erp

import erp.shared.adapters.persistence.one
import jakarta.servlet.RequestDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.core.env.Environment
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.sql.Connection

/** Caracterização (Fase 0) do que a plataforma faz e não tinha teste: erro não tratado, configuração do servidor e do pool. */
@SpringBootTest
@AutoConfigureMockMvc
class PlatformCharacterizationTest @Autowired constructor(val mvc: MockMvc, val db: JdbcTemplate, val environment: Environment) {
    @Test fun unhandledErrorsAnswerWithTheirStatusAndWithoutTheExceptionMessage() {
        assertEquals("never", environment.getProperty("spring.web.error.include-message"))
        mvc.get("/error") {
            accept = MediaType.APPLICATION_JSON
            requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
            requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/qualquer")
            requestAttr(RequestDispatcher.ERROR_EXCEPTION, IllegalStateException("segredo interno"))
        }.andExpect { status { isUnauthorized() } }
        val body = mvc.get("/error") {
            with(jwt())
            accept = MediaType.APPLICATION_JSON
            requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
            requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/qualquer")
            requestAttr(RequestDispatcher.ERROR_EXCEPTION, IllegalStateException("segredo interno"))
        }.andExpect {
            status { isInternalServerError() }
            jsonPath("$.status") { value(500) }
            jsonPath("$.message") { doesNotExist() }
        }.andReturn().response.contentAsString
        assertFalse("segredo" in body, body)
    }

    @Test fun theServerSwallowsAtMostOneMegabyteAndTrustsTheLocalProxyHeaders() {
        assertEquals("1MB", environment.getProperty("server.tomcat.max-swallow-size"))
        assertEquals("native", environment.getProperty("server.forward-headers-strategy"))
    }

    /** Sem token, nada sobre como a API se autentica: o Spring Security publicaria aqui o endereço interno dela. */
    @Test fun theProtectedResourceMetadataStaysClosed() {
        for (path in listOf("/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/api/ready")) {
            val response = mvc.get(path).andExpect { status { isUnauthorized() } }.andReturn().response
            assertEquals("Bearer", response.getHeader(HttpHeaders.WWW_AUTHENTICATE))
            assertEquals("", response.contentAsString)
        }
    }

    @Test fun datesInTheUrlAreIsoWhateverTheBrowserLanguage() {
        val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
        fun purchases(from: String) = mvc.get("/api/units/eduk/purchases") {
            param("from", from)
            header(HttpHeaders.ACCEPT_LANGUAGE, "pt-BR")
            with(admin)
        }.andReturn().response.status
        assertEquals(200, purchases("2026-02-01"))
        assertEquals(400, purchases("01/02/2026"))
    }

    @Test fun everyPooledConnectionReadsCommittedData() {
        assertEquals(Connection.TRANSACTION_READ_COMMITTED, db.execute(ConnectionCallback { it.transactionIsolation }))
    }

    @Test fun oneDemandsExactlyOneValueOrRow() {
        assertEquals(1, db.one("select 1", Int::class.javaObjectType))
        assertEquals(
            "Consulta sem valor: select null",
            assertThrows<IllegalStateException> { db.one("select null", String::class.java) }.message,
        )
        assertEquals("a", db.one("select 'a'", { row, _ -> row.getString(1) }))
        assertThrows<NoSuchElementException> { db.one("select 'a' from dual where false", { row, _ -> row.getString(1) }) }
        assertThrows<IllegalArgumentException> { db.one("select 'a' union all select 'b'", { row, _ -> row.getString(1) }) }
    }
}
