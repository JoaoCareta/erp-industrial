package erp

import erp.access.api.Permission
import erp.access.domain.Authority
import erp.access.domain.Decision
import erp.access.domain.PersonRule
import erp.access.domain.Sector
import erp.shared.kernel.GroupId
import erp.shared.kernel.keyed
import erp.shared.kernel.stored
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

@Tag("unit")
class AuthorityTest {
    private val base =
        Authority(
            UUID.randomUUID(),
            GroupId("group"),
            true,
            false,
            listOf(Sector("a", "A"), Sector("b", "B")),
            emptyList(),
            emptySet(),
            emptySet(),
        )
    private fun on(key: String, sector: String? = null) = PersonRule(key, sector, Decision.ALLOW)
    private fun off(key: String, sector: String? = null) = PersonRule(key, sector, Decision.DENY)

    @Test fun openingAModuleAndGrantingFieldsAreIndependentAndScopedToTheSameRecord() {
        val actor = base.copy(
            personal = listOf(
                on("board.open"),
                off("board.open", "b"),
                on("board.data.costs"),
                on("board.report", "b"),
                on("orders.data.costs"),
            ),
            inherited = setOf("board.data.people" to "a"),
        )
        val board = actor.scope("board.open")
        assertFalse(board.legacy)
        assertEquals(GroupId("group"), board.group)
        assertFalse(board.unrestricted)
        assertEquals(setOf("a"), board.sectors)
        assertTrue(board.allows("a"))
        assertFalse(board.allows("b"))
        assertFalse(board.allows("unknown"))
        assertFalse(board.allowsField(Permission.BOARD_COSTS))
        assertTrue(board.allowsField(Permission.BOARD_COSTS, "a"))
        assertTrue(board.allowsField(Permission.BOARD_PEOPLE, "a"))
        assertFalse(board.allowsField(Permission.BOARD_COSTS, "b"))
        assertFalse(board.allowsField(Permission.ORDERS_COSTS, "a"))
        assertFalse(actor.scope("board.report").allows("b"))
        assertFalse("orders.data.costs" in actor.advertised())
        assertFalse("costs.read" in actor.advertised())
        assertFalse("board.unit" in actor.advertised())
    }

    @Test fun personalOverridesBeatTheTeamAndSectorOverridesBeatTheUnitDefault() {
        val actor = base.copy(
            inherited = setOf("board.open" to "a", "board.open" to "b", "board.data.costs" to "a"),
            personal = listOf(off("board.open"), on("board.open", "a"), off("board.data.costs", "a")),
        )
        val grant = actor.scope("board.open")
        assertFalse(grant.unrestricted)
        assertEquals(setOf("a"), grant.sectors)
        assertFalse(grant.allowsField(Permission.BOARD_COSTS, "a"))
        assertEquals("A", actor.summary().single { it.moduleId == "board" }.scope)
        assertEquals(actor.personal, actor.editableRules())
    }

    @Test fun unitFlagsDoNotAdvertiseDashboardFieldsHiddenInAnySector() {
        val actor = base.copy(
            personal = listOf(
                on("dashboard.open"),
                on("dashboard.data.prices"),
                off("dashboard.data.prices", "b"),
                on("dashboard.data.management"),
                on("dashboard.data.costs"),
                on("orders.open", "a"),
                on("orders.data.costs", "a"),
            ),
        )
        val advertised = actor.advertised()
        assertTrue(
            advertised.containsAll(
                listOf("dashboard.unit", "dashboard.data.management", "dashboard.management", "dashboard.data.costs", "orders.data.costs"),
            ),
        )
        assertFalse("dashboard.data.prices" in advertised)
        assertFalse("orders.unit" in advertised)
        assertTrue(actor.scope("dashboard.open").allowsField(Permission.DASHBOARD_MANAGEMENT))
        assertFalse(actor.scope("dashboard.open").allowsField(Permission.DASHBOARD_PRICES))
    }

    @Test fun legacyAndAdministratorRulesKeepExistingAndNewPrivilegedFieldsSeparate() {
        val legacy = base.copy(managed = false, old = setOf("production.read" to null, "team.read" to "a", "stock.read" to null))
        val board = legacy.scope("board.open")
        assertTrue(board.legacy)
        assertTrue(board.unrestricted)
        assertTrue(board.allowsField(Permission.BOARD_PEOPLE))
        assertFalse(board.allowsField(Permission.BOARD_PRICES))
        assertFalse(board.allowsField(Permission.BOARD_MARGIN))
        assertTrue(legacy.scope("team.open").allows("a"))
        assertFalse(legacy.scope("team.open").allows("b"))
        assertTrue(legacy.editableRules().contains(on("team.open", "a")))
        val admin = base.copy(administrator = true)
        assertTrue(admin.scope("admin.open").unrestricted)
        assertTrue(admin.scope("board.open").allowsField(Permission.BOARD_COSTS))
        assertTrue(admin.copy(managed = false).editableRules().isEmpty())
        val operator = base.copy(personal = listOf(on("admin.open")))
        assertFalse(operator.scope("admin.open").unrestricted)
        assertFalse(admin.scope("typo").unrestricted)
    }

    @Test fun authorityKeepsTheFactsItWasBuiltFrom() {
        val legacy = base.copy(
            managed = false,
            administrator = true,
            inherited = setOf("orders.open" to "a"),
            old = setOf("stock.read" to null),
        )
        assertEquals(
            listOf(GroupId("group"), false, true, setOf("orders.open" to "a"), setOf("stock.read" to null)),
            listOf(legacy.group, legacy.managed, legacy.administrator, legacy.inherited, legacy.old),
        )
        assertEquals(true to false, base.managed to base.administrator)
        assertEquals(listOf(Sector("a", "A"), Sector("b", "B")), base.sectors)
    }

    @Test fun storedKeysResolveAndAnUnknownOneIsCorruptData() {
        assertEquals(Decision.DENY, stored<Decision>("deny"))
        assertEquals(null, keyed<Decision>("DENY"))
        assertEquals("Chave desconhecida: DENY", assertThrows<IllegalStateException> { stored<Decision>("DENY") }.message)
        assertEquals("Chave desconhecida: null", assertThrows<IllegalStateException> { stored<Decision>(null) }.message)
    }
}
