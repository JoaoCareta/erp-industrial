package erp

import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.PartnerMovement
import erp.outsourcing.domain.PartnerStatement
import erp.outsourcing.domain.Partners
import erp.outsourcing.domain.PeriodOf
import erp.outsourcing.domain.Spelling
import erp.outsourcing.domain.UnitMovement
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate

/** Resumo por terceiro: o período, as grafias do mesmo nome e os totais de peças, kits e valor, sem banco. */
@Tag("unit")
class PartnerStatementTest {
    private val first = LocalDate.parse("2026-12-01")
    private val last = LocalDate.parse("2026-12-15")
    private val none = UnitMovement(0, 0, 0, 0, 0)

    private fun money(text: String) = Money.of(text.toBigDecimal())

    private fun movement(partner: String, unit: ContractUnit, moved: UnitMovement, payable: String = "0", openLots: Long = 0) =
        PartnerMovement(partner, unit, openLots, moved, money(payable))

    private val partners =
        Partners(listOf(Spelling("DOBRA FACIL", 3), Spelling("Solda Norte", 4), Spelling("Dobra Fácil", 9), Spelling("Ágil", 5)))

    @Test fun thePeriodTakesTwoDatesOneOrNone() {
        assertEquals(LotPeriod(PeriodOf.RELEASE, first, last), LotPeriod.of("release", first, last))
        assertEquals(LotPeriod(PeriodOf.DISPATCH, first, BusinessDate.LAST_QUERY), LotPeriod.of("dispatch", first, null))
        assertEquals(LotPeriod(PeriodOf.DISPATCH, BusinessDate.FIRST, last), LotPeriod.of("dispatch", null, last))
        assertEquals(LotPeriod(PeriodOf.RELEASE, BusinessDate.FIRST, BusinessDate.LAST_QUERY), LotPeriod.of("release", null, null))
        assertEquals(LotPeriod(PeriodOf.RELEASE, first, first), LotPeriod.of("release", first, first))
    }

    @Test fun thePeriodRefusesInvertedDatesAndAnUnknownDay() {
        val inverted = assertThrows<DomainError.Invalid> { LotPeriod.of("release", last, first) }
        assertEquals("A data inicial não pode ser posterior à data final", inverted.message)
        val unknown = assertThrows<DomainError.Invalid> { LotPeriod.of("payment", first, last) }
        assertEquals("Escolha o período pela liberação ou pelo envio", unknown.message)
        assertEquals("dispatch", PeriodOf.DISPATCH.toString())
    }

    @Test fun namesThatDifferOnlyInCaseAndAccentAreOnePartnerWithTheLatestSpelling() {
        assertEquals(listOf("Ágil", "Dobra Fácil", "Solda Norte"), partners.names)
        assertEquals("Dobra Fácil", partners.shown(" dobra facil "))
        assertEquals(setOf("DOBRA FACIL", "Dobra Fácil"), partners.spellings("dobra fácil").toSet())
        // O nome que nenhuma remessa usou fica como veio e não acha lote nenhum.
        assertEquals("Oficina Nova", partners.shown("Oficina Nova"))
        assertEquals(listOf("Oficina Nova"), partners.spellings("Oficina Nova"))
    }

    @Test fun eachPartnerHasOneRowWithPiecesAndKitsApart() {
        val statement = PartnerStatement.of(
            partners,
            listOf(
                movement("Dobra Fácil", ContractUnit.PIECE, UnitMovement(1, 800, 796, 4, 60), "398.00", openLots = 1),
                movement("DOBRA FACIL", ContractUnit.PIECE, UnitMovement(2, 10, 9, 1, 0), "4.50"),
                movement("Dobra Fácil", ContractUnit.KIT, UnitMovement(1, 40, 40, 0, 0), "114.00"),
                movement("Solda Norte", ContractUnit.PIECE, none.copy(open = 120), openLots = 2),
            ),
        )
        assertEquals(listOf("Dobra Fácil", "Solda Norte"), statement.partners.map { it.partner })
        val (bent, welded) = statement.partners.map { it.totals }
        assertEquals(4, bent.lots)
        assertEquals(1, bent.openLots)
        assertEquals(UnitMovement(3, 810, 805, 5, 60), bent.pieces)
        assertEquals(UnitMovement(1, 40, 40, 0, 0), bent.kits)
        assertEquals(money("516.50"), bent.payable)
        // Só com serviço em aberto: aparece, com zero lotes no período e nada a pagar.
        assertEquals(0, welded.lots)
        assertEquals(2, welded.openLots)
        assertEquals(120, welded.pieces?.open)
        assertNull(welded.kits)
        assertEquals(Money.ZERO, welded.payable)

        assertEquals(4, statement.total.lots)
        assertEquals(3, statement.total.openLots)
        assertEquals(UnitMovement(3, 810, 805, 5, 180), statement.total.pieces)
        assertEquals(UnitMovement(1, 40, 40, 0, 0), statement.total.kits)
        assertEquals(money("516.50"), statement.total.payable)
    }

    @Test fun withoutMovementTheStatementIsEmpty() {
        val empty = PartnerStatement.of(partners, emptyList())
        assertTrue(empty.partners.isEmpty())
        assertEquals(0, empty.total.lots)
        assertNull(empty.total.pieces)
        assertNull(empty.total.kits)
        assertEquals(Money.ZERO, empty.total.payable)
    }

    @Test fun withoutPricesNoAmountRemains() {
        val kits = movement("Solda Norte", ContractUnit.KIT, UnitMovement(1, 5, 5, 0, 0), "15.00")
        val statement = PartnerStatement.of(partners, listOf(kits))
        val hidden = statement.withoutPrices()
        assertNull(hidden.total.payable)
        assertNull(hidden.partners.single().totals.payable)
        assertEquals(statement.total.kits, hidden.total.kits)
        assertEquals(1, hidden.partners.single().totals.lots)
    }
}
