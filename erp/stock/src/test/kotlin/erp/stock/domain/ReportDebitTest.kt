package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.stock.api.production.OrderDebit
import erp.stock.api.production.ReservationLine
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
        // Na ordem das linhas do apontamento, como a faixa "Faltam materiais".
        val expected = mapOf(plate to "4 PL de Placa branca pintada", box to "1,5 CX de Caixa")
        assertEquals("Faltam ${lines.joinToString(" e ") { expected.getValue(it.materialId) }} para apontar", refused.message)
        val one = assertThrows<DomainError.Conflict> { consumable(listOf(line(box, "1", "Caixa", "CX")), emptyMap(), emptyMap()) }
        assertEquals("Falta 1 CX de Caixa para apontar", one.message)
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
        val order = UUID.randomUUID()
        val other = UUID.randomUUID()
        fun returned(left: Map<UUID, Map<UUID, BigDecimal>>, asked: Map<UUID, List<ReservationLine>> = mapOf(order to lines)) =
            partSavings(asked, left, setOf(plate, box)).map { Triple(it.orderId, it.materialId, it.returned.toPlainString()) }
        val left = mapOf(plate to BigDecimal("1"), box to BigDecimal("2"))
        assertEquals(listOf(Triple(order, plate, "0.75"), Triple(order, box, "2")), returned(mapOf(order to left)))
        val half = mapOf(order to mapOf(plate to BigDecimal("0.5")))
        assertEquals(listOf(Triple(order, plate, "0.5"), Triple(order, box, "0")), returned(half))
        val negative = mapOf(order to mapOf(plate to BigDecimal("-1"), box to BigDecimal.ZERO))
        assertEquals(listOf(Triple(order, plate, "0"), Triple(order, box, "0")), returned(negative))
        val each = returned(mapOf(order to left), mapOf(order to lines, other to lines))
        assertEquals(
            listOf(Triple(order, plate, "0.75"), Triple(order, box, "2"), Triple(other, plate, "0"), Triple(other, box, "0")),
            each,
        )
    }

    /**
     * O que as peças poupam além do que resta da reserva (a falta da liberação, a baixa além da reserva) nunca foi reservado:
     * entra reservado e devolvido, como na liberação, para a falta não voltar a pedir o que as peças cobrem. A OS-0016 do
     * manual reservou 1 de 2 placas e recebeu as peças das duas.
     */
    @Test fun whatTheReservationLacksIsSparedNotAskedAgain() {
        val order = UUID.randomUUID()
        fun saved(asked: List<ReservationLine>, left: Map<UUID, String>) =
            partSavings(mapOf(order to asked), mapOf(order to left.mapValues { BigDecimal(it.value) }), setOf(plate)).map {
                listOf(it.materialId, it.returned.toPlainString(), it.spared.toPlainString())
            }
        assertEquals(listOf(listOf(plate, "1", "1")), saved(listOf(line(plate, "2")), mapOf(plate to "1")))
        assertEquals(listOf(listOf(plate, "2", "0")), saved(listOf(line(plate, "2")), mapOf(plate to "3")))
        assertEquals(listOf(listOf(plate, "0", "2")), saved(listOf(line(plate, "2")), emptyMap()))
        assertEquals(listOf(listOf(plate, "0", "2")), saved(listOf(line(plate, "2")), mapOf(plate to "-1")))
        assertEquals(listOf(listOf(plate, "1", "0.5")), saved(listOf(line(plate, "1"), line(plate, "0.5")), mapOf(plate to "1")))
        assertEquals(emptyList<Any>(), saved(listOf(line(plate, "0")), mapOf(plate to "1")))
        assertEquals(emptyList<Any>(), saved(emptyList(), mapOf(plate to "1")))
        assertEquals(emptyList<Any>(), saved(listOf(line(box, "2", "Caixa", "CX")), emptyMap()))
    }

    /** Duas OS na mesma baixa: o livre que a primeira toma some para a segunda, como se cada uma travasse as contas de novo. */
    @Test fun aBatchSharesTheFreeBalanceInOrder() {
        val first = OrderDebit(UUID.randomUUID(), UUID.randomUUID(), listOf(line(box, "3")))
        val second = OrderDebit(UUID.randomUUID(), UUID.randomUUID(), listOf(line(box, "4")))
        val left = mapOf(first.orderId to mapOf(box to BigDecimal("1")))
        val drawn = consumableInTurn(listOf(first, second), free(box to "5"), left).map { (debit, lines) ->
            val draw = lines.single().draw
            "${debit.orderId} ${draw.fromReserve} ${draw.fromFree} ${draw.beyondFree}"
        }
        assertEquals(listOf("${first.orderId} 1 2 0", "${second.orderId} 0 3 1"), drawn)
    }

    /** A entrada interna gasta numa baixa encolhe para a seguinte; a gasta até o fim sai. */
    @Test fun usedLotsShrinkForTheNextDebit() {
        val spent = InternalLot(UUID.randomUUID(), Quantity.of(BigDecimal("2")))
        val kept = InternalLot(UUID.randomUUID(), Quantity.of(BigDecimal("5")))
        val uses = allocateLots(listOf(spent, kept), Quantity.of(BigDecimal("3")))
        assertEquals(listOf(kept.copy(remainder = Quantity.of(BigDecimal("4")))), afterUse(listOf(spent, kept), uses))
    }
}
