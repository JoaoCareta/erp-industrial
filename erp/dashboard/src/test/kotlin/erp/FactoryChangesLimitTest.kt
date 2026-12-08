package erp

import erp.dashboard.adapters.web.FactoryChanges
import erp.dashboard.adapters.web.FactoryRevision
import erp.dashboard.domain.PanelWaits
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Auditoria 1.8 e 4.11: uma pessoa não prende conexões sem fim abrindo o painel ao vivo em muitas telas. */
@Tag("unit")
class FactoryChangesLimitTest {
    private val plant = PlantId("f")
    private val changes = FactoryChanges()
    private val revision = (changes.listen(plant, null, Actor("i", "x")).result as FactoryRevision).revision

    /** B12: o painel pode ficar aberto em várias telas; a que passa do limite segue atualizando a cada 30 s. */
    @Test fun eachPersonKeepsAtMostTenWaits() {
        assertEquals(10, PanelWaits.MAX_PER_PERSON)
        val ana = Actor("i", "ana")
        repeat(PanelWaits.MAX_PER_PERSON) { changes.listen(plant, revision, ana) }
        assertThrows(DomainError.Conflict::class.java) { changes.listen(plant, revision, ana) }
        changes.listen(plant, revision, Actor("i", "bia"))
        changes.changed(plant)
        val next = (changes.listen(plant, null, ana).result as FactoryRevision).revision
        changes.listen(plant, next, ana)
    }

    @Test fun theFactoryKeepsAtMostTwoHundredWaits() {
        assertEquals(200, PanelWaits.MAX_PER_PLANT)
        repeat(PanelWaits.MAX_PER_PLANT) { changes.listen(plant, revision, Actor("i", "p$it")) }
        val error = assertThrows(DomainError.Conflict::class.java) { changes.listen(plant, revision, Actor("i", "late")) }
        assertEquals("Painel aberto em telas demais; feche uma delas", error.message)
    }
}
