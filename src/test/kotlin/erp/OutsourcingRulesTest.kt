package erp

import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ReturnTarget
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.UUID

/** Envio a terceiros: capacidade da OS e destino das peças devolvidas, sem banco. */
@Tag("unit")
class OutsourcingRulesTest {
    private val day = LocalDate.parse("2026-11-20")
    private val pieces = Dispatch.of(UUID.randomUUID(), ContractUnit.piece, 0, "Pintura Silva", day, 5, "1.50")
    private val kits = Dispatch.of(UUID.randomUUID(), ContractUnit.kit, null, "Montagem Lima", day, 5, "3")

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    @Test fun dispatchFitsTheReleasedOrderCapacity() {
        pieces.requireFits(released = true, producesIntermediate = false, capacity = 5)
        pieces.requireFits(released = true, producesIntermediate = true, capacity = 5)
        kits.requireFits(released = true, producesIntermediate = false, capacity = 5)
        conflict { pieces.requireFits(released = false, producesIntermediate = false, capacity = 5) }
        conflict { pieces.requireFits(released = true, producesIntermediate = false, capacity = 4) }
        conflict { kits.requireFits(released = true, producesIntermediate = true, capacity = 5) }
        assertEquals(-1, kits.pieceIndex)
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.piece, null, "Silva", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.kit, null, " ", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.kit, null, "Silva", day, 1, "1.234") }
    }

    @Test fun returnedPiecesGoToTheSingleHomonymMaterial() {
        val wheel = ReturnTarget(UUID.randomUUID(), UUID.randomUUID())
        val materials = listOf("Roda" to wheel, "Eixo" to ReturnTarget(UUID.randomUUID(), UUID.randomUUID()))
        assertEquals(wheel, ReturnTarget.forPiece("RODA", materials))
        assertNull(ReturnTarget.forPiece("Casinha", materials))
        conflict { ReturnTarget.forPiece("Roda", materials + ("roda" to ReturnTarget(UUID.randomUUID(), UUID.randomUUID()))) }
    }
}
