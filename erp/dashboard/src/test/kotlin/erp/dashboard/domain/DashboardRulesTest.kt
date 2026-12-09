package erp.dashboard.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.StageCard
import erp.production.api.StageSectors
import erp.production.api.StageTotal
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import erp.shared.kernel.stored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Período do painel e métricas de Gestão, sem banco. */
@Tag("unit")
class DashboardRulesTest {
    private val day = LocalDate.parse("2026-11-02")

    private fun scope(unrestricted: Boolean, vararg sectors: String, prices: Boolean = false) =
        RecordScope(GroupId("g"), unrestricted, sectors.toSet(), false) { field, _ -> prices && field == Permission.DASHBOARD_PRICES.key }

    /** Volta ao 10/10, 1.6: os tipos de evento do turno seguem os escopos do Painel, do Kanban e dos módulos de origem. */
    @Test fun shiftKindsFollowTheDashboardTheBoardAndTheSourceScopes() {
        val whole = scope(true)
        val none = scope(false)
        val cut = scope(false, "corte")
        assertEquals(ShiftEventKind.entries.toSet(), visibleKinds(scope(true, prices = true), whole, whole, whole, whole))
        assertEquals(setOf(ShiftEventKind.STAGE), visibleKinds(cut, cut, whole, whole, whole))
        assertEquals(emptySet<ShiftEventKind>(), visibleKinds(whole, none, none, none, whole))
        assertEquals(setOf(ShiftEventKind.ORDER, ShiftEventKind.FINISHED), visibleKinds(whole, none, whole, cut, whole))
        assertEquals(setOf(ShiftEventKind.SALE), visibleKinds(whole, none, cut, whole, none))
        assertEquals(setOf(ShiftEventKind.PURCHASE), visibleKinds(scope(true, prices = true), none, cut, cut, whole))
        assertEquals(emptySet<ShiftEventKind>(), visibleKinds(scope(true, prices = true), none, cut, cut, cut))
    }

    /** Volta ao 10/10, 1.6: o apontamento de etapa e a coluna do Kanban só aparecem no setor que os dois escopos alcançam. */
    @Test fun stagesShowOnlyWhereTheDashboardAndTheBoardReach() {
        val whole = scope(true)
        val none = scope(false)
        val cut = scope(false, "corte")
        assertTrue(reachesWholePlant(whole, whole))
        assertFalse(reachesWholePlant(whole, cut))
        assertFalse(reachesWholePlant(cut, whole))
        assertTrue(ShiftEventKind.SALE.shownAt(null, cut, none))
        assertTrue(ShiftEventKind.STAGE.shownAt("corte", cut, whole))
        assertFalse(ShiftEventKind.STAGE.shownAt("pintura", cut, whole))
        assertFalse(ShiftEventKind.STAGE.shownAt("corte", whole, none))
        assertTrue(ShiftEventKind.STAGE.shownAt(null, whole, whole))
        assertFalse(ShiftEventKind.STAGE.shownAt(null, cut, whole))
        val sectors = StageSectors(listOf("corte" to "Corte"))
        fun shows(stage: String?, panel: RecordScope, source: RecordScope) =
            sectors.visibleColumn(StageTotal(stage, emptyList()), panel, source) != null
        assertTrue(shows("Corte", cut, cut))
        assertFalse(shows("Corte", cut, none))
        assertFalse(shows("Corte", none, cut))
        assertFalse(shows("Pintura", whole, cut))
        assertTrue(shows("Pintura", whole, whole))
        assertFalse(shows(null, whole, whole))
    }

    /** Etapas 6: a coluna aparece com os cartões cujo setor gravado está nos dois escopos, mesmo com outro nome de etapa. */
    @Test fun columnsShowOnlyCardsOfPermittedSectors() {
        val sectors = StageSectors(listOf("corte" to "Corte", "usinagem" to "Usinagem"))
        fun card(sector: String?) = StageCard(UUID.randomUUID(), 1, 0, "Roda", 0, Quantity.of(BigDecimal.ONE), sectorId = sector)
        val drilling = StageTotal("Furação", listOf(card("usinagem"), card("corte"), card(null), card("apagado")))
        val machining = scope(false, "usinagem")
        assertEquals(drilling.copy(cards = drilling.cards.take(1)), sectors.visibleColumn(drilling, machining, machining))
        assertEquals(drilling.copy(cards = drilling.cards.take(1)), sectors.visibleColumn(drilling, scope(true), machining))
        assertNull(sectors.visibleColumn(drilling, machining, scope(false, "corte")))
        assertNull(sectors.visibleColumn(drilling, scope(false, "pintura"), scope(true)))
        assertEquals(drilling, sectors.visibleColumn(drilling, scope(true), scope(true)))
        val cutting = StageTotal("Corte", listOf(card("usinagem"), card(null), card("apagado")))
        val cut = scope(false, "corte")
        assertEquals(cutting.copy(cards = cutting.cards.drop(1)), sectors.visibleColumn(cutting, cut, cut))
        assertNull(sectors.visibleColumn(StageTotal(null, listOf(card("corte"))), scope(true), scope(true)))
    }

    @Test fun shiftPeriodUsesThePlantCalendarOrALegacyOffset() {
        val saoPaulo = ShiftPeriod.of(day, day, null) { ZoneId.of("America/Sao_Paulo") }
        assertEquals(LocalDateTime.parse("2026-11-02T03:00"), saoPaulo.start)
        assertEquals(LocalDateTime.parse("2026-11-03T03:00"), saoPaulo.end)
        assertEquals("2026-11-02T00:30-03:00", saoPaulo.local(LocalDateTime.parse("2026-11-02T03:30")))
        assertEquals(LocalDateTime.parse("2026-11-02T01:00"), ShiftPeriod.of(day, day, -60) { error("calendário não usado") }.start)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, 1081) { ZoneId.of("UTC") } }
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, -1081) { ZoneId.of("UTC") } }
        for (limit in listOf(1080, -1080)) assertEquals(day, ShiftPeriod.of(day, day, limit) { error("calendário não usado") }.from)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.minusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals(Permission.SALES_OPEN, ManagementMetric.parse("sales").readAction)
        assertEquals(listOf(Permission.DASHBOARD_PRICES, Permission.DASHBOARD_COSTS), ManagementMetric.entries.map { it.dashboardField })
        assertEquals("Métrica gerencial desconhecida", assertThrows<DomainError.Invalid> { ManagementMetric.parse("stock") }.message)
        assertEquals(listOf("sales", "outsourcing"), ManagementMetric.entries.map { it.toString() })
        assertEquals(listOf("order", "stage", "finished", "sale", "purchase"), ShiftEventKind.entries.map { it.toString() })
        assertEquals(ShiftEventKind.STAGE, stored<ShiftEventKind>(ShiftEventKind.STAGE.key))
    }

    /** Caracterização (Fase 0): o servidor recusa o período do painel acima de 1 ano, como a tela. */
    @Test fun shiftPeriodLastsAtMostOneYear() {
        assertEquals(day.plusYears(1), ShiftPeriod.of(day, day.plusYears(1), null) { ZoneId.of("UTC") }.until)
        val error = assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.plusYears(1).plusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals("O período máximo é de 1 ano", error.message)
    }

    /** Volta ao 10/10, 4.8: a métrica gerencial exige o campo financeiro do Painel só da conta com política gerenciada. */
    @Test fun onlyAManagedAccountNeedsTheDashboardField() {
        assertEquals(Permission.DASHBOARD_PRICES, ManagementMetric.SALES.requiredField(managed = true))
        assertEquals(Permission.DASHBOARD_COSTS, ManagementMetric.OUTSOURCING.requiredField(managed = true))
        assertNull(ManagementMetric.SALES.requiredField(managed = false))
    }
}
