package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.stock.api.ReservationLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

/**
 * Composição, 7.2 (decisão 1): a baixa do apontamento sai primeiro da reserva da OS e, no que passar dela, do saldo livre; sem
 * os dois, a recusa diz o que falta de cada material.
 */
@Tag("unit")
class ReportDebitTest {
    private val unit = UUID.randomUUID()
    private val plate = UUID.randomUUID()
    private val box = UUID.randomUUID()

    private fun line(material: UUID, quantity: String, name: String = "Placa branca pintada", unitCode: String = "PL") =
        ReservationLine(material, unit, Quantity.of(BigDecimal(quantity)), name, unitCode)

    private fun free(vararg balances: Pair<UUID, String>) = balances.associate { (material, free) ->
        material to
            ReservableAccount(unit, BigDecimal(free))
    }

    private fun debits(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>, left: Map<UUID, String>) =
        consumable(lines, accounts, left.mapValues { BigDecimal(it.value) }).map {
            Triple(it.materialId, it.quantity.toPlainString(), it.fromFree.toPlainString())
        }

    @Test fun theReservationGoesFirstAndTheFreeBalanceTakesWhatPassesIt() {
        assertEquals(listOf(Triple(plate, "4", "0")), debits(listOf(line(plate, "4")), free(plate to "0"), mapOf(plate to "10")))
        assertEquals(listOf(Triple(plate, "4", "2")), debits(listOf(line(plate, "4")), free(plate to "2"), mapOf(plate to "2")))
        assertEquals(listOf(Triple(plate, "4", "4")), debits(listOf(line(plate, "4")), free(plate to "5"), emptyMap()))
    }

    /** Sem reserva nem livre bastante, nada sai: a recusa diz o que falta, e o material sem conta na fábrica falta inteiro. */
    @Test fun withoutReservationNorFreeBalanceTheReportIsRefusedWithWhatIsMissing() {
        val lines = listOf(line(plate, "4"), line(box, "1.5", "Caixa", "CX")).sortedByDescending { it.materialId }
        val refused = assertThrows<DomainError.Conflict> { consumable(lines, free(plate to "1"), mapOf(plate to BigDecimal("2"))) }
        val expected = listOf(plate to "1 PL de Placa branca pintada", box to "1,5 CX de Caixa").sortedBy { it.first }.map { it.second }
        assertEquals("Faltam ${expected.joinToString(" e ")} para apontar", refused.message)
        val wrongUnit = assertThrows<DomainError.Conflict> {
            consumable(listOf(line(plate, "1")), mapOf(plate to ReservableAccount(UUID.randomUUID(), BigDecimal.TEN)), emptyMap())
        }
        assertEquals("A unidade de medida da ficha difere da unidade do estoque", wrongUnit.message)
        assertThrows<DomainError.Conflict> { consumable(listOf(line(plate, "0.0000001")), free(plate to "1"), emptyMap()) }
    }
}
