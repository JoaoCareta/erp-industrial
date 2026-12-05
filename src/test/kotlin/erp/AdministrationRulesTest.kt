package erp

import erp.access.domain.AdminPerson
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.Decision
import erp.access.domain.MembershipChange
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonInput
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.access.domain.ProfileScope
import erp.access.domain.SectorInput
import erp.access.domain.TeamInput
import erp.access.domain.requireRevision
import erp.access.domain.ruleChanges
import erp.access.domain.staleRecord
import erp.access.domain.validatePermissionKey
import erp.access.domain.validateRules
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Regras da ficha de administração, sem banco: validação, repetição idempotente e trilha de auditoria. */
@Tag("unit")
class AdministrationRulesTest {
    private fun id() = UUID.randomUUID()
    private val key = PermissionCatalog.keys.first { !it.startsWith("admin.") }
    private val other = PermissionCatalog.keys.last { !it.startsWith("admin.") && it != key }
    private val sectors = setOf("corte", "pintura")
    private val team = UUID.randomUUID()

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    @Test fun personInputKeepsWhatArrivedAndScopesPrintTheirKey() {
        val id = UUID.randomUUID()
        val input = PersonInput(" Ana ", " ana ", revision = 3, id = id, temporaryPassword = "segredo-segredo")
        assertEquals(listOf(" Ana ", " ana ", "segredo-segredo"), listOf(input.name, input.login, input.temporaryPassword))
        assertEquals(3 to id, input.revision to input.id)
        assertEquals("unit", ProfileScope.UNIT.toString())
    }

    @Test fun personNameLoginAndPasswordHaveBounds() {
        PersonInput(" Ana ", " ana ").validate(sectors)
        PersonInput("A".repeat(128), "l".repeat(64), temporaryPassword = "x".repeat(12)).validate(sectors)
        PersonInput("Ana", temporaryPassword = "x".repeat(128)).validate(sectors)
        PersonInput("A", "a.b_c-1").validate(sectors)
        assertEquals("Ana", PersonInput("A\u200Bna").trimmedName)
        invalid { PersonInput("   ").validate(sectors) }
        invalid { PersonInput("\u200B").validate(sectors) }
        invalid { PersonInput("A".repeat(129)).validate(sectors) }
        invalid { PersonInput("Ana", "l".repeat(65)).validate(sectors) }
        invalid { PersonInput("Ana", "ab").validate(sectors) }
        invalid { PersonInput("Ana", "Ana").validate(sectors) }
        invalid { PersonInput("Ana", "a\u200Bdmin").validate(sectors) }
        invalid { PersonInput("Ana", "ana silva").validate(sectors) }
        invalid { PersonInput("Ana", "ana\u0007").validate(sectors) }
        invalid { PersonInput("Ana", temporaryPassword = "x".repeat(11)).validate(sectors) }
        invalid { PersonInput("Ana", temporaryPassword = "x".repeat(129)).validate(sectors) }
        invalid { PersonInput("Ana", rules = listOf(PersonRule(key, "solda", Decision.ALLOW))).validate(sectors) }
        assertEquals("", PersonInput("Ana").trimmedLogin)
    }

    @Test fun emailIsOptionalButMustLookLikeAnAddress() {
        for (email in listOf(null, "", "  ", " ana@fabrica.example ", "a@b.co", "a".repeat(243) + "@fabrica.br")) {
            PersonInput("Ana", email = email).validate(sectors)
        }
        for (email in listOf(
            "ana",
            "ana@",
            "@fabrica.example",
            "ana@fabrica",
            "ana silva@fabrica.example",
            "a".repeat(244) + "@fabrica.br",
        )) {
            invalid { PersonInput("Ana", email = email).validate(sectors) }
        }
        assertEquals("ana@fabrica.example", PersonInput("Ana", email = " ana@fabrica.example ").trimmedEmail)
    }

    @Test fun rulesAreUniqueKnownAndDecided() {
        validateRules(listOf(PersonRule(key, null, Decision.ALLOW), PersonRule(key, "corte", Decision.DENY)), sectors)
        invalid { validateRules(listOf(PersonRule(key, "corte", Decision.ALLOW), PersonRule(key, "corte", Decision.DENY)), sectors) }
        invalid { validateRules(listOf(PersonRule("inexistente.open", null, Decision.ALLOW)), sectors) }
        invalid { validatePermissionKey("admin.users") }
        assertDoesNotThrow { validatePermissionKey(key) }
    }

    @Test fun personCreationReplaysOnlyTheSameUntouchedRecord() {
        val rules = listOf(PersonRule(key, "corte", Decision.ALLOW), PersonRule(other, null, Decision.DENY))
        val person = AdminPerson(UUID.randomUUID(), "Ana", "ana", false, 1, setOf(team), rules, emptyList())
        val input = PersonInput(" Ana ", " ana ", false, setOf(team), rules.reversed())
        assertTrue(person.replays(input, hasPolicy = true))
        assertFalse(person.replays(input, hasPolicy = false))
        assertFalse(person.copy(revision = 2).replays(input, true))
        assertFalse(person.replays(PersonInput("Bia", "ana", false, setOf(team), rules), true))
        assertFalse(person.replays(PersonInput("Ana", "bia", false, setOf(team), rules), true))
        assertFalse(person.replays(PersonInput("Ana", "ana", true, setOf(team), rules), true))
        assertFalse(person.replays(PersonInput("Ana", "ana", false, emptySet(), rules), true))
        assertFalse(person.replays(PersonInput("Ana", "ana", false, setOf(team), rules.take(1)), true))
        assertFalse(person.replays(PersonInput("Ana", "ana", false, setOf(team), rules, profileId = UUID.randomUUID()), true))
        assertFalse(person.replays(PersonInput("Ana", "ana", false, setOf(team), rules, email = "ana@fabrica.example"), true))
        assertTrue(
            person.copy(
                email = "ana@fabrica.example",
            ).replays(PersonInput("Ana", "ana", false, setOf(team), rules, email = " ana@fabrica.example"), true),
        )
    }

    @Test fun profilesNeedANameAKnownScopeAndValidRights() {
        ProfileInput(" Líder ", " ", ProfileScope.UNIT.key, setOf(key)).validate()
        ProfileInput("L", "d".repeat(255), ProfileScope.SECTORS.key).validate()
        invalid { ProfileInput(" ", scope = "unit").validate() }
        invalid { ProfileInput("N".repeat(129), scope = "unit").validate() }
        invalid { ProfileInput("Líder", "d".repeat(256), "unit").validate() }
        invalid { ProfileInput("Líder", scope = "planta").validate() }
        invalid { ProfileInput("Líder", scope = "unit", rights = setOf("admin.users")).validate() }
        assertTrue(ProfileScope.accepts("unit") && ProfileScope.accepts("sectors") && !ProfileScope.accepts("UNIT"))

        val profile = AdminProfile(UUID.randomUUID(), "Líder", "Turno", "unit", setOf(key), 1)
        assertTrue(profile.replays(ProfileInput(" Líder ", " Turno ", "unit", setOf(key))))
        assertFalse(profile.copy(revision = 2).replays(ProfileInput("Líder", "Turno", "unit", setOf(key))))
        assertFalse(profile.replays(ProfileInput("Outro", "Turno", "unit", setOf(key))))
        assertFalse(profile.replays(ProfileInput("Líder", "Noite", "unit", setOf(key))))
        assertFalse(profile.replays(ProfileInput("Líder", "Turno", "sectors", setOf(key))))
        assertFalse(profile.replays(ProfileInput("Líder", "Turno", "unit", setOf(other))))
    }

    @Test fun teamsBelongToASectorOfThePlant() {
        TeamInput(" Corte A ", "corte", setOf(key)).validate(sectors)
        TeamInput("T", "corte").validate(sectors)
        TeamInput("T".repeat(128), "corte").validate(sectors)
        invalid { TeamInput(" ", "corte").validate(sectors) }
        invalid { TeamInput("T".repeat(129), "corte").validate(sectors) }
        invalid { TeamInput("Corte A", "solda").validate(sectors) }
        invalid { TeamInput("Corte A", "corte", setOf("admin.users")).validate(sectors) }

        val member = UUID.randomUUID()
        val saved = AdminTeam(team, "Corte A", "corte", setOf(key), setOf(member), 1)
        assertTrue(saved.replays(TeamInput(" Corte A ", "corte", setOf(key), setOf(member))))
        assertFalse(saved.copy(revision = 2).replays(TeamInput("Corte A", "corte", setOf(key), setOf(member))))
        assertFalse(saved.replays(TeamInput("Corte B", "corte", setOf(key), setOf(member))))
        assertFalse(saved.replays(TeamInput("Corte A", "pintura", setOf(key), setOf(member))))
        assertFalse(saved.replays(TeamInput("Corte A", "corte", setOf(other), setOf(member))))
        assertFalse(saved.replays(TeamInput("Corte A", "corte", setOf(key), emptySet())))
        assertEquals(listOf(PersonRule(key, "corte", Decision.ALLOW)), saved.asRules())
    }

    @Test fun staleRevisionsAreConflicts() {
        requireRevision(3, 3)
        assertThrows<DomainError.Conflict> { requireRevision(3, 2) }
        assertThrows<DomainError.Conflict> { requireRevision(3, null) }
        assertThrows<DomainError.Conflict> { staleRecord() }
    }

    @Test fun ruleChangesListEachScopeThatChanged() {
        val before =
            listOf(PersonRule(key, null, Decision.ALLOW), PersonRule(key, "corte", Decision.DENY), PersonRule(other, null, Decision.ALLOW))
        val after =
            listOf(
                PersonRule(key, null, Decision.DENY),
                PersonRule(other, null, Decision.ALLOW),
                PersonRule(other, "pintura", Decision.ALLOW),
            )
        assertEquals(
            listOf("$key/*" to "allow → deny", "$key/corte" to "deny → inherit", "$other/pintura" to "inherit → allow"),
            ruleChanges(before, after),
        )
        assertEquals(emptyList<Pair<String, String>>(), ruleChanges(before, before.reversed()))
    }

    @Test fun membershipChangeListsWhoLeftWhoJoinedAndWhoseRevisionAdvances() {
        val (a, b, c) = List(3) { UUID.randomUUID() }
        val change = MembershipChange.between(setOf(a, b), setOf(b, c))
        assertEquals(setOf(a), change.removed)
        assertEquals(setOf(c), change.added)
        assertEquals(setOf(a, c), change.changed)
        assertEquals(emptySet<UUID>(), MembershipChange.between(setOf(a), setOf(a)).changed)
    }

    @Test fun profileNeedsNameScopeAndKnownKeysAndReplaysOnlyAnUntouchedCopy() {
        val input = ProfileInput(" Vendas ", " Consulta ", "unit", setOf("orders.open"))
        input.validate()
        for (bad in listOf(
            input.copy(name = " "),
            input.copy(name = "x".repeat(129)),
            input.copy(description = "x".repeat(256)),
            input.copy(scope = "plant"),
            input.copy(rights = setOf("admin.open")),
        )) {
            assertThrows<DomainError> { bad.validate() }
        }
        val stored = AdminProfile(id(), "Vendas", "Consulta", "unit", setOf("orders.open"), 1)
        assertTrue(stored.replays(input))
        assertFalse(stored.copy(revision = 2).replays(input))
        assertFalse(stored.replays(input.copy(name = "Outro")))
        assertFalse(stored.replays(input.copy(description = "Outra")))
        assertFalse(stored.replays(input.copy(scope = "sectors")))
        assertFalse(stored.replays(input.copy(rights = emptySet())))
    }

    @Test fun sectorCodeComesFromTheNameWithoutAccentsOrSpaces() {
        assertEquals("corte-laser", SectorInput("  Corte Laser ").id)
        assertEquals("producao-pintura", SectorInput("Produção / Pintura").id)
        SectorInput("Pintura").validate()
        SectorInput("P").validate()
        SectorInput("p".repeat(128)).validate()
        assertThrows<DomainError> { SectorInput("p".repeat(129)).validate() }
        assertThrows<DomainError> { SectorInput(" ").validate() }
        assertThrows<DomainError> { SectorInput("***").validate() }
        assertThrows<DomainError> { SectorInput("a".repeat(129)).validate() }
    }
}
