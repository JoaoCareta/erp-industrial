package erp

import erp.shared.kernel.DecimalText
import erp.shared.kernel.DomainError
import erp.shared.kernel.TYPED_DECIMALS_REFUSAL
import erp.shared.web.ClientAddress
import erp.shared.web.ErrorHandler
import erp.shared.web.currentActor
import erp.shared.web.listOrSingle
import erp.shared.web.materialItem
import erp.shared.web.nonZeroDecimal
import erp.shared.web.typedDecimal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.time.ZoneOffset

/** Regras do núcleo compartilhado e da borda web que não precisam de banco. */
@Tag("unit")
class FoundationRulesTest {
    @AfterEach fun clearSecurity() = SecurityContextHolder.clearContext()

    @Test fun positiveDecimalsRejectZero() {
        assertEquals("2.5".toBigDecimal(), DecimalText.parsePositive("2.5") { "Informe um valor positivo" })
        val error = assertThrows<DomainError.Invalid> { DecimalText.parsePositive("0") { "Informe um valor positivo" } }
        assertEquals("Informe um valor positivo", error.message)
    }

    /** Composição, 7.3: o ajuste de material tem sinal (a sobra é negativa) e nunca é zero. */
    @Test fun signedDecimalsKeepTheSignAndRejectZero() {
        val json = tools.jackson.databind.ObjectMapper()
        fun read(text: Any) = json.valueToTree<tools.jackson.databind.JsonNode>(text).nonZeroDecimal("formato", "zero")
        assertEquals(listOf("-1.5", "2", "0.25"), listOf("-1.5", "2", "0.25").map { read(it).toPlainString() })
        for ((bad, message) in listOf(
            "0" to "zero",
            "-0.000" to "zero",
            "--1" to "formato",
            "-" to "formato",
            "1.125" to "Informe no máximo 2 casas decimais",
            "-1.1234567" to "Informe no máximo 2 casas decimais",
            -1 to "formato",
        )) {
            assertEquals(message, assertThrows<DomainError.Invalid> { read(bad) }.message, bad.toString())
        }
    }

    /** Economia: o campo que virou lista aceita o objeto único da versão anterior; o item de material e o decimal digitado. */
    @Test fun listsStillAcceptTheLegacySingleObject() {
        val json = tools.jackson.databind.ObjectMapper()
        fun tree(text: String) = json.readTree(text)
        val id = java.util.UUID.randomUUID()
        val item = """{"materialId":"$id","quantity":"1.5"}"""
        assertEquals(listOf(id) to null, tree("[$item]").listOrSingle({ it.materialItem("m").first }, { it }))
        assertEquals(emptyList<Any>() to id, tree(item).listOrSingle({ it }, { it.materialItem("m").first }))
        assertEquals(emptyList<Any>() to null, tree("null").listOrSingle({ it }, { it }))
        assertEquals(emptyList<Any>() to null, null.listOrSingle({ it }, { it }))
        for (bad in listOf(
            """{"quantity":"1"}""",
            """{"materialId":"x","quantity":"1"}""",
            """{"materialId":"$id"}""",
            """{"materialId":1}""",
        )) {
            assertEquals("m", assertThrows<DomainError.Invalid> { tree(bad).materialItem("m") }.message, bad)
        }
        assertEquals(listOf("0", "1.25"), listOf("\"0\"", "\"1.25\"").map { tree(it).typedDecimal("f").toPlainString() })
        for ((bad, message) in listOf("\"-1\"" to "f", "1" to "f", "\"1.234\"" to TYPED_DECIMALS_REFUSAL)) {
            assertEquals(message, assertThrows<DomainError.Invalid> { tree(bad).typedDecimal("f") }.message, bad)
        }
    }

    @Test fun requestsWithoutTokenAreForbidden() {
        assertThrows<DomainError.Forbidden> { currentActor() }
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("pessoa", "")
        assertThrows<DomainError.Forbidden> { currentActor() }
    }

    /** Caracterização (Fase 0): o relógio da aplicação é o do sistema, em UTC. */
    @Test fun applicationClockIsUtc() {
        assertEquals(ZoneOffset.UTC, Application().clock().zone)
    }

    /** Caracterização (Fase 0): a auditoria grava o endereço do pedido em curso, com até 45 caracteres, e nada fora de um pedido. */
    @Test fun clientAddressIsTheCurrentRequestAddressUpTo45Characters() {
        assertNull(ClientAddress.current())
        val request = MockHttpServletRequest()
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
        try {
            request.remoteAddr = "203.0.113.7"
            assertEquals("203.0.113.7", ClientAddress.current())
            request.remoteAddr = "2001:db8:".padEnd(60, '1')
            assertEquals("2001:db8:".padEnd(45, '1'), ClientAddress.current())
        } finally {
            RequestContextHolder.resetRequestAttributes()
        }
    }

    @Test fun unavailableDependencyAnswers503WithMessage() {
        val response = ErrorHandler().domain(DomainError.Unavailable("Diretório indisponível"))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode)
        assertEquals("Diretório indisponível.", response.body?.error)
    }
}
