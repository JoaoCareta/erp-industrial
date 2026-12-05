package erp

import erp.engineering.domain.Draft
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.Sheet
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.Supplement
import erp.shared.kernel.DecimalText
import erp.shared.kernel.DomainError
import erp.shared.web.ClientAddress
import erp.shared.web.ErrorHandler
import erp.shared.web.currentActor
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
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO

/** Regras do núcleo compartilhado e bordas de domínio que não precisam de banco. */
@Tag("unit")
class FoundationRulesTest {
    @AfterEach fun clearSecurity() = SecurityContextHolder.clearContext()

    @Test fun positiveDecimalsRejectZero() {
        assertEquals("2.5".toBigDecimal(), DecimalText.parsePositive("2.5") { "Informe um valor positivo" })
        val error = assertThrows<DomainError.Invalid> { DecimalText.parsePositive("0") { "Informe um valor positivo" } }
        assertEquals("Informe um valor positivo", error.message)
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
        assertEquals("Diretório indisponível", response.body?.error)
    }

    @Test fun pieceContractRequiresAnExistingPiece() {
        assertThrows<DomainError.Invalid> {
            Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, -1, "Pintora", LocalDate.parse("2026-11-02"), 5, "1")
        }
    }

    @Test fun returnsAndSupplementsNeedNoteAndQuantity() {
        val day = LocalDate.parse("2026-11-02")
        val long = "x".repeat(501)
        for (invalid in listOf(
            { Delivery(UUID.randomUUID(), day, 1, 0, long) },
            { Delivery(UUID.randomUUID(), day, -1, 2, "Retorno") },
            { Delivery(UUID.randomUUID(), day, 2, -1, "Retorno") },
            { Delivery(UUID.randomUUID(), day, 0, 0, "Retorno") },
            { Supplement(UUID.randomUUID(), day, 1, long) },
            { Supplement(UUID.randomUUID(), day, 0, "Complemento") },
        )) {
            assertThrows<DomainError.Invalid> { invalid() }
        }
    }

    @Test fun staleDraftRevisionConflicts() {
        val draft = Draft(UUID.randomUUID(), 2, Sheet(emptyList(), emptyList()))
        draft.requireRevision(2)
        assertThrows<DomainError.Conflict> { draft.requireRevision(1) }
    }

    @Test fun photosAbove4MegapixelsAreRefused() {
        val image = BufferedImage(2048, 2049, BufferedImage.TYPE_BYTE_BINARY)
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val error = assertThrows<DomainError.Invalid> {
            PhotoContent.decode("data:image/png;base64," + Base64.getEncoder().encodeToString(png))
        }
        assertEquals("A foto deve ter até 4 megapixels", error.message)
    }
}
