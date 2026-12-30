package erp

import erp.access.domain.AdminPerson
import erp.access.domain.PersonInput
import erp.access.domain.requireAnotherAdministrator
import erp.access.domain.requireRoleKept
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Quem larga o papel de administrador, e a unidade que nunca fica sem um. */
@Tag("unit")
class AdministratorRoleTest {
    private val ana = UUID(0, 1)
    private val bia = UUID(0, 2)
    private val north = PlantId("norte")
    private val south = PlantId("sul")
    private val demotion = PersonInput("Ana")
    private val lastOne = "Esta é a única pessoa administradora. Dê o acesso a outra antes"

    private fun person(administrator: Boolean) = AdminPerson(ana, "Ana", "ana", administrator, 1, emptySet(), emptyList(), emptyList())

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block).message

    @Test fun anEditThatKeepsOrGivesTheRoleAsksNothing() {
        val promotion = PersonInput("Ana", administrator = true)
        for ((prior, input) in listOf(true to promotion, false to promotion, false to demotion)) {
            person(prior).requireRoleKept(input, { error("não consulta") }) { error("não consulta") }
        }
    }

    @Test fun onlyTheHolderDropsTheRoleAndOnlyWhenAnotherStays() {
        val refusal = conflict { person(true).requireRoleKept(demotion, { false }) { error("não consulta") } }
        assertEquals("Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela", refusal)
        person(true).requireRoleKept(demotion, { true }) { mapOf(north to setOf(ana, bia)) }
        assertEquals(lastOne, conflict { person(true).requireRoleKept(demotion, { true }) { mapOf(north to setOf(ana)) } })
    }

    /** Uma unidade basta para recusar; a que outra pessoa administra sozinha não é desta mudança. */
    @Test fun noPlantIsLeftWithoutAnAdministrator() {
        requireAnotherAdministrator(ana, emptyMap())
        requireAnotherAdministrator(ana, mapOf(north to setOf(ana, bia), south to setOf(bia)))
        assertEquals(lastOne, conflict { requireAnotherAdministrator(ana, mapOf(north to setOf(ana, bia), south to setOf(ana))) })
    }
}
