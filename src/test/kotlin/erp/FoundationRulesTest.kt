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
import erp.shared.web.ErrorHandler
import erp.shared.web.currentActor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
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

    @Test fun unavailableDependencyAnswers503WithMessage() {
        val response = ErrorHandler().domain(DomainError.Unavailable("Diretório indisponível"))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode)
        assertEquals("Diretório indisponível", response.body?.error)
    }

    @Test fun pieceContractRequiresAnExistingPiece() {
        assertThrows<DomainError.Invalid> {
            Dispatch.of(UUID.randomUUID(), ContractUnit.piece, -1, "Pintora", LocalDate.parse("2026-11-02"), 5, "1")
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

    @Test fun photosAbove16MegapixelsAreRefused() {
        val image = BufferedImage(4001, 4001, BufferedImage.TYPE_BYTE_BINARY)
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val error = assertThrows<DomainError.Invalid> {
            PhotoContent.decode("data:image/png;base64," + Base64.getEncoder().encodeToString(png))
        }
        assertEquals("A foto deve ter até 16 megapixels", error.message)
    }
}
