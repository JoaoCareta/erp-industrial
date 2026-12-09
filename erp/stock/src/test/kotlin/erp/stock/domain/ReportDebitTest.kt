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
 * Composição, 7.2, e Economia: a baixa do apontamento sai primeiro da reserva da OS, depois do saldo livre, e o que passar dos
 * dois deixa o estoque negativo. Só o material sem conta na fábrica é recusado, com o que falta.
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
            listOf(it.materialId, it.quantity.toPlainString(), it.draw.fromReserve.toPlainString(), it.draw.beyondFree.toPlainString())
        }

    @Test fun theReservationGoesFirstAndTheFreeBalanceTakesWhatPassesIt() {
        assertEquals(listOf(listOf(plate, "4", "4", "0")), debits(listOf(line(plate, "4")), free(plate to "0"), mapOf(plate to "10")))
        assertEquals(listOf(listOf(plate, "4", "2", "0")), debits(listOf(line(plate, "4")), free(plate to "2"), mapOf(plate to "2")))
        assertEquals(listOf(listOf(plate, "4", "0", "0")), debits(listOf(line(plate, "4")), free(plate to "5"), emptyMap()))
        assertEquals(listOf(listOf(plate, "4", "2", "1")), debits(listOf(line(plate, "4")), free(plate to "1"), mapOf(plate to "2")))
    }

    /** O material sem conta na fábrica não tem saldo que possa ficar negativo: a recusa diz o que falta, e nada sai. */
    @Test fun aMaterialWithoutAccountIsRefusedWithWhatIsMissing() {
        val lines = listOf(line(plate, "4"), line(box, "1.5", "Caixa", "CX")).sortedByDescending { it.materialId }
        val refused = assertThrows<DomainError.Conflict> { consumable(lines, emptyMap(), emptyMap()) }
        val expected = listOf(plate to "4 PL de Placa branca pintada", box to "1,5 CX de Caixa").sortedBy { it.first }.map { it.second }
        assertEquals("Faltam ${expected.joinToString(" e ")} para apontar", refused.message)
        assertEquals(listOf(plate), consumable(listOf(line(plate, "4")), free(plate to "-3"), emptyMap()).map { it.materialId })
        val wrongUnit = assertThrows<DomainError.Conflict> {
            consumable(listOf(line(plate, "1")), mapOf(plate to ReservableAccount(UUID.randomUUID(), BigDecimal.TEN)), emptyMap())
        }
        assertEquals("A unidade de medida da ficha difere da unidade do estoque", wrongUnit.message)
        assertThrows<DomainError.Conflict> { consumable(listOf(line(plate, "0.0000001")), free(plate to "1"), emptyMap()) }
    }

    /** A OS que recebeu peças do estoque devolve no máximo o que resta da reserva (Decisão 9); o resto zerado ou negativo, nada. */
    @Test fun aReductionNeverGoesBelowWhatIsLeft() {
        val lines = listOf(line(plate, "0.5"), line(box, "3"), line(plate, "0.25"))
        val left = mapOf(plate to BigDecimal("1"), box to BigDecimal("2"))
        assertEquals(mapOf(plate to "0.75", box to "2"), relinquishable(lines, left).mapValues { it.value.toPlainString() })
        assertEquals(mapOf(plate to "0.5"), relinquishable(lines, mapOf(plate to BigDecimal("0.5"))).mapValues { it.value.toPlainString() })
        assertEquals(emptyMap<UUID, Any>(), relinquishable(lines, mapOf(plate to BigDecimal("-1"), box to BigDecimal.ZERO)))
        val order = UUID.randomUUID()
        val other = UUID.randomUUID()
        val each = relinquishable(mapOf(order to lines, other to lines), mapOf(order to left)).map {
            Triple(it.first, it.second, it.third.toPlainString())
        }
        assertEquals(listOf(Triple(order, plate, "0.75"), Triple(order, box, "2")), each)
    }
}
