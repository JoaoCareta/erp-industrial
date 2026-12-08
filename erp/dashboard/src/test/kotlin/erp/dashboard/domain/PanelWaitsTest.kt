package erp.dashboard.domain

import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Volta ao 10/10, 4.10: a espera longa do painel decide no domínio quem espera, quem recebe na hora e quem é recusado. */
@Tag("unit")
class PanelWaitsTest {
    private val first = UUID.randomUUID()
    private val waits = PanelWaits<String>(first)
    private val ana = Actor("i", "ana")

    @Test fun whoIsBehindGetsTheCurrentRevisionAndWhoIsUpToDateWaitsForTheNext() {
        assertEquals(first, waits.current)
        assertEquals(first, waits.join("atrasada", null, ana))
        assertEquals(first, waits.join("outra", UUID.randomUUID(), ana))
        assertNull(waits.join("a", first, ana))
        assertNull(waits.join("b", first, Actor("i", "bia")))
        waits.leave("b")
        waits.leave("ausente")
        val next = UUID.randomUUID()
        assertEquals(listOf("a"), waits.advance(next))
        assertEquals(next, waits.current)
        assertEquals(emptyList<String>(), waits.advance(UUID.randomUUID()))
    }

    @Test fun eachPersonKeepsAtMostTenWaitsAndTheFactoryTwoHundred() {
        assertEquals(10, PanelWaits.MAX_PER_PERSON)
        assertEquals(200, PanelWaits.MAX_PER_PLANT)
        repeat(PanelWaits.MAX_PER_PERSON) { assertNull(waits.join("ana$it", first, ana)) }
        val error = assertThrows<DomainError.Conflict> { waits.join("ana", first, ana) }
        assertEquals("Painel aberto em telas demais; feche uma delas", error.message)
        waits.leave("ana0")
        assertNull(waits.join("ana", first, ana))
        repeat(PanelWaits.MAX_PER_PLANT - PanelWaits.MAX_PER_PERSON) { assertNull(waits.join("p$it", first, Actor("i", "p$it"))) }
        assertThrows<DomainError.Conflict> { waits.join("tarde", first, Actor("i", "tarde")) }
        assertEquals(first, waits.join("tarde", null, Actor("i", "tarde")))
    }
}
