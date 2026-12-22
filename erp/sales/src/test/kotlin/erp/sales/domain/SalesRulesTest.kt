package erp.sales.domain

import erp.sales.application.SaleChannelRates
import erp.sales.application.SaleChannelTerms
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Vendas, expedição e devoluções, sem banco. */
@Tag("unit")
class SalesRulesTest {
    private val day = LocalDate.parse("2026-11-20")
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    @Test fun theStatusComesFromWhatWasRecorded() {
        assertEquals(SaleStatus.LEGACY, Sale.status(legacy = true, cancelled = true, shipped = 10, quantity = 10))
        assertEquals(SaleStatus.CANCELLED, Sale.status(legacy = false, cancelled = true, shipped = 10, quantity = 10))
        assertEquals(SaleStatus.SHIPPED, Sale.status(legacy = false, cancelled = false, shipped = 10, quantity = 10))
        assertEquals(SaleStatus.CONFIRMED, Sale.status(legacy = false, cancelled = false, shipped = 9, quantity = 10))
        assertEquals(SaleStatus.CONFIRMED, Sale.status(legacy = false, cancelled = false, shipped = 0, quantity = 10))
    }

    @Test fun saleNormalizesPricesAndKeepsTheChannelSnapshot() {
        val product = UUID.randomUUID()
        val sale = Sale.confirm(UUID.randomUUID(), product, day, " Loja ", 10, "12.5", "ml")
        assertEquals("Loja", sale.channel)
        assertEquals("12.50", sale.unitPrice.toString())
        assertNull(sale.referencePrice)
        assertEquals(Money.of("125".toBigDecimal()), sale.total)
        assertNull(sale.withoutPrices().total)
        assertNull(sale.withoutPrices().referencePrice)
        invalid { Sale.confirm(sale.id, product, day, " ", 1, "1", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "C".repeat(121), 1, "1", "ml") }
        assertEquals(
            "Informe um preço com até duas casas decimais, até R$ 1 bilhão",
            invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "1.234", "ml") }.message,
        )
        invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "-1", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "1000000000.01", "ml") }
        Sale.confirm(sale.id, product, day, "Loja", 1, "1000000000", "ml")

        // Auditoria 1.7: a referência vem de Custos pelo canal; a repetição conserva a referência gravada.
        val viaChannel = Sale.confirm(sale.id, product, day, "-", 1, "1", channelId = "ml")
        val fresh = viaChannel.ofChannel(null, { mapOf("ml" to "Mercado Livre").getValue(it) }) { Money.of("15".toBigDecimal()) }
        assertEquals("Mercado Livre", fresh.channel)
        assertEquals("15.00", fresh.referencePrice.toString())
        assertNull(viaChannel.ofChannel(null, { "ML" }) { null }.referencePrice)
        val replay = viaChannel.ofChannel(viaChannel.copy(channel = "ML antigo"), { error("não consulta") }) { error("não consulta") }
        assertEquals("ML antigo", replay.channel)
        assertNull(replay.referencePrice)
    }

    @Test fun salesAndReturnsTravelWithTheirShipmentProgress() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val sale = Sale(key, key, day, "Loja", 10, Money.of("12.5".toBigDecimal()), SaleStatus.SHIPPED, 10, 2, 3, "ml", null)
        assertEquals(
            """{"id":"$key","productId":"$key","date":"2026-11-20","channel":"Loja","quantity":10,"unitPrice":"12.50",""" +
                """"status":"shipped","shipped":10,"adjusted":2,"inspected":3,"channelId":"ml","referencePrice":null,"actorName":null,"total":"125.00"}""",
            json.writeValueAsString(sale),
        )
        assertEquals(
            """{"kind":"inspection","date":"2026-11-20","quantity":4,"damaged":1,"reason":"Avaria","good":3}""",
            json.writeValueAsString(ReturnRecord.inspection(day, 3, 1, " Avaria ")),
        )
        assertEquals("shipped" to "adjustment", SaleStatus.SHIPPED.toString() to ReturnKind.ADJUSTMENT.toString())
        // Dia na fábrica, A1-40: a remessa leva o instante do registro; a gravada antes dele fica sem.
        val at = Instant.parse("2026-11-20T17:56:00Z")
        assertEquals(
            """{"id":"$key","date":"2026-11-20","quantity":3,"adjusted":0,"inspected":0,"recordedAt":"2026-11-20T17:56:00Z",""" +
                """"inspections":[{"id":"$key","date":"2026-11-20","good":1,"damaged":0,"reason":"Ok","reversedOn":"2026-11-21"}]}""",
            json.writeValueAsString(SaleDispatch(key, day, 3, 0, 0, at, listOf(Inspection(key, day, 1, 0, "Ok", day.plusDays(1))))),
        )
        assertNull(SaleDispatch(key, day, 3, 0, 0).recordedAt)
    }

    @Test fun aSaleAlwaysComesFromARegisteredChannel() {
        for (missing in listOf(null, "", " ")) {
            val error = invalid { Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 1, "1", missing) }
            assertEquals("Escolha um canal de venda cadastrado", error.message, missing.toString())
        }
        assertEquals("ml", Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 1, "1", "ml").channelId)
    }

    @Test fun saleKeyRepeatsOnlyWithTheSameConfirmation() {
        val sale = Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 10, "12.50", "ml")
        sale.copy(status = SaleStatus.SHIPPED, shipped = 10, adjusted = 1, inspected = 1).requireSameAs(sale)
        sale.requireSameAs(Sale.confirm(sale.id, sale.productId, day, "Loja", 10, "12.5", "ml"))
        conflict { sale.requireSameAs(sale.copy(quantity = 9)) }
        conflict { sale.requireSameAs(sale.copy(unitPrice = Money.of("12.51".toBigDecimal()))) }
    }

    @Test fun dispatchAndCancellationFollowTheSaleState() {
        val sale = Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 10, "1", "ml").copy(shipped = 4)
        sale.requireDispatchable(day, 6)
        // Dia na fábrica, A1-37: cada recusa diz o motivo e o número que falta, não "Confira a data, a quantidade e a situação".
        assertEquals("A expedição cabe até 6 unidades: 10 vendidas, 4 já expedidas", conflict { sale.requireDispatchable(day, 7) }.message)
        assertEquals(
            "A expedição cabe até 1 unidade: 10 vendidas, 9 já expedidas",
            conflict { sale.copy(shipped = 9).requireDispatchable(day, 2) }.message,
        )
        assertEquals(
            "A data da expedição não pode ser anterior à data da venda",
            conflict { sale.requireDispatchable(day.minusDays(1), 1) }.message,
        )
        assertEquals(
            "Só a venda confirmada pode ser expedida",
            conflict { sale.copy(status = SaleStatus.CANCELLED).requireDispatchable(day, 1) }.message,
        )

        val open = sale.copy(shipped = 0)
        assertTrue(open.cancels(day, null))
        assertEquals(
            "A data do cancelamento não pode ser anterior à data da venda",
            conflict { open.cancels(day.minusDays(1), null) }.message,
        )
        assertEquals("A venda já tem expedição: reconheça um estorno em vez de cancelar", conflict { sale.cancels(day, null) }.message)
        val cancelled = open.copy(status = SaleStatus.CANCELLED)
        assertFalse(cancelled.cancels(day.plusDays(1), day.plusDays(1)))
        assertEquals("A venda já foi cancelada em outra data", conflict { cancelled.cancels(day.plusDays(2), day.plusDays(1)) }.message)

        val shipment = SaleDispatch(UUID.randomUUID(), day, 5, 0, 0)
        requireSameDispatch(shipment, day, 5)
        assertEquals("Chave já utilizada em outra expedição", conflict { requireSameDispatch(shipment, day, 4) }.message)
        conflict { requireSameDispatch(shipment, day.plusDays(1), 5) }
    }

    /** Volta ao 10/10, 1.6: a devolução aponta uma expedição desta venda; outra chave é ausente. */
    @Test fun aReturnPointsToAShipmentOfThisSale() {
        val shipment = SaleDispatch(UUID.randomUUID(), day, 5, 0, 0)
        val other = SaleDispatch(UUID.randomUUID(), day, 1, 0, 0)
        assertEquals(shipment, listOf(other, shipment).shipment(shipment.id))
        val error = assertThrows<DomainError.NotFound> { listOf(other).shipment(shipment.id) }
        assertEquals("Expedição ausente nesta venda", error.message)
    }

    @Test fun returnsStayWithinWhatEachShipmentDelivered() {
        val shipment = SaleDispatch(UUID.randomUUID(), day, 5, adjusted = 2, inspected = 1)
        val adjustment = ReturnRecord(ReturnKind.ADJUSTMENT, day, 3, 0, "Desconto")
        for (size in listOf(1, 500)) assertEquals(size, adjustment.copy(reason = "m".repeat(size)).reason.length)
        for (size in listOf(0, 501)) invalid { adjustment.copy(reason = "m".repeat(size)) }
        assertTrue(adjustment.accepts(shipment, null))
        assertEquals(
            "O estorno cabe até 3 unidades: 5 expedidas, 2 já estornadas",
            conflict {
                adjustment.copy(quantity = 4).accepts(shipment, null)
            }.message,
        )
        assertEquals(
            "A data não pode ser anterior à data da expedição",
            conflict { adjustment.copy(date = day.minusDays(1)).accepts(shipment, null) }.message,
        )
        assertFalse(adjustment.accepts(shipment, adjustment))
        assertEquals(
            "Chave já utilizada em outro lançamento",
            conflict {
                adjustment.accepts(shipment, adjustment.copy(reason = "Outro"))
            }.message,
        )

        // Dia na fábrica, A1-36: a inspeção física cabe só nos kits estornados da remessa que ainda não foram inspecionados.
        val inspection = ReturnRecord(ReturnKind.INSPECTION, day, 1, 1, "Quebrado")
        assertTrue(inspection.accepts(shipment, null))
        assertEquals(
            "A inspeção cabe até 1 unidade: 2 estornadas nesta expedição, 1 já inspecionada",
            conflict { inspection.copy(quantity = 2, damaged = 0).accepts(shipment, null) }.message,
        )
        assertEquals(
            "Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física",
            conflict { inspection.accepts(shipment.copy(adjusted = 0, inspected = 0), null) }.message,
        )
        assertEquals(
            "O estorno cabe até 1 unidade: 5 expedidas, 4 já estornadas",
            conflict { adjustment.copy(quantity = 2).accepts(shipment.copy(adjusted = 4), null) }.message,
        )
        assertEquals(0, inspection.good)
        assertEquals(2, ReturnRecord(ReturnKind.INSPECTION, day, 3, 1, "Ok").good)
        invalid { ReturnRecord(ReturnKind.ADJUSTMENT, day, 1, 0, "") }
        invalid { ReturnRecord(ReturnKind.ADJUSTMENT, day, 1, 0, "m".repeat(501)) }
    }

    /**
     * Dia na fábrica, A1-36: a inspeção lançada errada é estornada uma vez; a repetição da mesma chave não grava, a data não
     * fica antes da inspeção e os kits aproveitáveis precisam estar no disponível de acabados.
     */
    @Test fun anInspectionIsReversedOnceWhileItsGoodKitsAreAvailable() {
        val inspection = Inspection(UUID.randomUUID(), day, good = 3, damaged = 1, reason = "Conferência")
        val key = UUID.randomUUID()
        val reversal = InspectionReversal.of(day.plusDays(1), " Lançada sem devolução ")
        assertEquals("Lançada sem devolução", reversal.reason)
        assertTrue(reversal.reverses(inspection, key, null, available = 3))
        assertEquals(
            "O estorno tira 3 unidades aproveitáveis do estoque de acabados; disponível: 2 unidades",
            conflict { reversal.reverses(inspection, key, null, available = 2) }.message,
        )
        assertTrue(reversal.reverses(inspection.copy(good = 0, damaged = 2), key, null, available = 0))
        assertEquals(
            "A data do estorno não pode ser anterior à data da inspeção",
            conflict { reversal.copy(date = day.minusDays(1)).reverses(inspection, key, null, 3) }.message,
        )
        val stored = StoredReversal(key, reversal)
        assertFalse(reversal.reverses(inspection, key, stored, available = 0))
        assertEquals("Esta inspeção já foi estornada", conflict { reversal.reverses(inspection, UUID.randomUUID(), stored, 3) }.message)
        assertEquals(
            "Chave já utilizada em outro lançamento",
            conflict { reversal.copy(reason = "Outro").reverses(inspection, key, stored, 3) }.message,
        )
        assertEquals("Informe o motivo", invalid { InspectionReversal.of(day, "  ") }.message)
        invalid { InspectionReversal.of(day, "m".repeat(501)) }
        assertEquals(500, InspectionReversal.of(day, "m".repeat(500)).reason.length)
        assertEquals(inspection, listOf(inspection).inspection(inspection.id))
        val missing = assertThrows<DomainError.NotFound> { listOf(inspection).inspection(UUID.randomUUID()) }
        assertEquals("Inspeção ausente nesta expedição", missing.message)
        InspectionReversal.recorded(true)
        assertEquals("A inspeção já saiu do inspecionado da venda", conflict { InspectionReversal.recorded(false) }.message)
    }

    /** Bons e avariados somam em Long: a soma que passa de Int.MAX_VALUE é recusada em vez de virar negativa. */
    @Test fun inspectionRejectsTotalsOutsideTheIntRange() {
        assertEquals(Int.MAX_VALUE, ReturnRecord.inspection(day, Int.MAX_VALUE - 1, 1, "Teto").quantity)
        invalid { ReturnRecord.inspection(day, Int.MAX_VALUE, 1, "Estouro") }
        assertEquals("Informe ao menos 1 unidade aproveitável ou avariada", invalid { ReturnRecord.inspection(day, 0, 0, "Vazia") }.message)
        assertEquals(1, ReturnRecord.inspection(day, 0, 1, "Avaria").quantity)
    }

    /** Volta ao 10/10, 5.2: as taxas viajam como pontos-base com nome, e a tela segue recebendo números. */
    @Test fun channelRatesTravelAsBasisPointsAndReachTheScreenAsNumbers() {
        val rates = SaleChannelRates(BasisPoints(1500), 250, null, BasisPoints(600))
        assertEquals(
            """{"id":"ml","name":"Mercado Livre","price":"53.00","rates":{"commission":1500,"fixed":250,"payment":null,"tax":600}}""",
            json.writeValueAsString(SaleChannelTerms("ml", "Mercado Livre", Money.of("53".toBigDecimal()), rates)),
        )
    }
}
