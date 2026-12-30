package erp

import erp.access.api.Permission
import erp.access.api.UnitModule
import erp.access.domain.Authority
import erp.access.domain.Decision
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonRule
import erp.access.domain.Sector
import erp.access.domain.WorkUnit
import erp.access.domain.financeAddress
import erp.access.domain.groupWideOnly
import erp.access.domain.opensUnprojected
import erp.access.domain.visibleActions
import erp.access.domain.wholeRecordsDenial
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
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

    /**
     * Dia na fábrica, A2-21: o campo vale "no setor" só pela concessão do próprio setor (regra pessoal dele, equipe ou perfil
     * do setor); o administrador, o perfil da unidade inteira e a regra sem setor valem na fábrica inteira, não no setor.
     */
    @Test fun aSectorGrantIsTheRuleOfThatSectorNotTheWholeFactory() {
        fun bySector(actor: Authority, sector: String) = actor.scope("board.open").grantsFieldIn(Permission.BOARD_PRICES, sector)
        val open = on("board.open")
        assertFalse(bySector(base.copy(administrator = true), "a"))
        val unitRule = base.copy(personal = listOf(open, on("board.data.prices")))
        assertTrue(unitRule.scope("board.open").allowsField(Permission.BOARD_PRICES, "a"))
        assertFalse(bySector(unitRule, "a"))
        assertFalse(bySector(base.copy(personal = listOf(open), unitWide = setOf("board.data.prices")), "a"))
        val sectorRule = base.copy(personal = listOf(open, on("board.data.prices", "a")))
        assertTrue(bySector(sectorRule, "a"))
        assertFalse(bySector(sectorRule, "b"))
        val team = base.copy(personal = listOf(open), inherited = setOf("board.data.prices" to "a"), unitWide = setOf("board.data.prices"))
        assertTrue(bySector(team, "a"))
        assertFalse(bySector(team.copy(personal = listOf(open, off("board.data.prices", "a"))), "a"))
        assertFalse(bySector(team.copy(personal = listOf(open, on("board.data.prices"))), "a"))
        // A conta legada: o preço do quadro vem de "costs.read", no setor ou na fábrica inteira.
        assertTrue(bySector(base.copy(managed = false, old = setOf("costs.read" to "a", "production.read" to null)), "a"))
        assertFalse(bySector(base.copy(managed = false, old = setOf("costs.read" to null, "production.read" to null)), "a"))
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
        assertEquals(Shown.Reach(listOf("A")), actor.summary().single { it.moduleId == "board" }.scope)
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

    @Test fun theWorkstationShowsAdvertisedActionsOrTheLegacyOnesWithAdministration() {
        val managed = base.copy(personal = listOf(on("board.open")))
        assertEquals(managed.advertised(), managed.visibleActions(listOf("pcp")))
        val administrator = base.copy(administrator = true)
        assertEquals(administrator.advertised(), administrator.visibleActions(listOf("pcp")))
        val legacy = base.copy(managed = false)
        assertEquals(listOf("pcp"), legacy.visibleActions(listOf("pcp")))
        assertEquals(
            listOf("pcp", OPERATIONS_ADMINISTRATION, Permission.ADMIN_OPEN.key),
            legacy.copy(administrator = true).visibleActions(listOf("pcp")),
        )
    }

    @Test fun aRouteWithoutProjectionNeedsTheWholeModuleWithEveryField() {
        assertTrue(base.copy(managed = false).opensUnprojected("board"))
        assertTrue(base.copy(administrator = true).opensUnprojected("unknown"))
        assertFalse(base.copy(personal = listOf(on("board.open"))).opensUnprojected("unknown"))
        assertTrue(base.copy(personal = listOf(on("planning.open"))).opensUnprojected("planning"))
        assertFalse(base.copy(personal = listOf(on("planning.open", "a"))).opensUnprojected("planning"))
        val fields = PermissionCatalog.modules.single { it.id == "board" }.fields.map { on(it.key.key) }
        assertFalse(base.copy(personal = listOf(on("board.open")) + fields.drop(1)).opensUnprojected("board"))
        assertTrue(base.copy(personal = listOf(on("board.open")) + fields).opensUnprojected("board"))
    }

    @Test fun withoutASectorTheGrantMustReachTheWholePlant() {
        val some = base.copy(personal = listOf(on("board.open", "a"))).scope(Permission.BOARD_OPEN)
        assertFalse(some.reaches(null))
        assertTrue(some.reaches("a"))
        assertFalse(some.reaches("b"))
        val whole = base.copy(personal = listOf(on("board.open"))).scope(Permission.BOARD_OPEN)
        assertTrue(whole.reaches(null))
        assertTrue(whole.reaches("b"))
    }

    /** ADR 0038: o endereço do Financeiro só sai para quem o abre na fábrica inteira ou administra, em conta nova ou antiga. */
    @Test fun theFinanceAddressIsOnlyForWhoOpensItInTheWholePlant() {
        val url = "https://financeiro.example"
        assertNull(base.financeAddress(url))
        assertNull(base.copy(personal = listOf(on("finance.open", "a"), on("finance.open", "b"))).financeAddress(url))
        val whole = base.copy(personal = listOf(on("finance.open")))
        assertEquals(url, whole.financeAddress(url))
        assertNull(whole.financeAddress(null))
        assertNull(whole.copy(personal = whole.personal + off("finance.open", "b")).financeAddress(url))
        assertEquals(url, base.copy(unitWide = setOf("finance.open")).financeAddress(url))
        assertEquals(url, base.copy(administrator = true).financeAddress(url))
        assertEquals(url, base.copy(managed = false, administrator = true).financeAddress(url))
        assertNull(base.copy(managed = false).financeAddress(url))
        assertEquals(listOf("finance.open", "finance.read", "finance.unit"), whole.advertised())
    }

    @Test fun catalogEditingShowsOnlyWhereTheWholeGroupMayEdit() {
        fun plants(vararg ids: String) = ids.map(::PlantId)
        fun unit(id: String, vararg actions: String) =
            WorkUnit(PlantId(id), id, "Grupo", actions.toList(), emptyList(), "UTC", true, "1", null)
        val edit = Permission.ENGINEERING_EDIT.key
        val publish = Permission.ENGINEERING_PUBLISH.key
        val everywhere = listOf(unit("a", edit, publish, "board.open"), unit("b", edit, publish))
        assertEquals(everywhere, groupWideOnly(everywhere, plants("a", "b")))
        assertEquals(
            listOf(listOf("board.open"), emptyList()),
            groupWideOnly(everywhere, plants("a", "b", "c")).map { it.actions },
        )
        assertEquals(
            listOf(listOf<String?>(publish, "board.open"), listOf(publish)),
            groupWideOnly(listOf(unit("a", edit, publish, "board.open"), unit("b", publish)), plants("a", "b")).map { it.actions },
        )
        assertEquals(emptyList<WorkUnit>(), groupWideOnly(emptyList(), plants("a")))
    }

    /** Volta ao 10/10, 4.10: o que barra uma rota de unidade que devolve registros completos. */
    @Test fun aWholeRecordRouteNeedsTheModuleOrTheAdministrator() {
        val legacy = base.copy(managed = false)
        assertEquals(null, legacy.wholeRecordsDenial(null))
        assertThrows<DomainError.Forbidden> { base.wholeRecordsDenial(null) }
        assertEquals(Permission.ADMIN_OPEN.key, base.wholeRecordsDenial(UnitModule.ADMINISTRATION))
        assertEquals(Permission.ADMIN_OPEN.key, legacy.wholeRecordsDenial(UnitModule.ADMINISTRATION))
        assertEquals(null, base.copy(administrator = true).wholeRecordsDenial(UnitModule.ADMINISTRATION))
        assertEquals("planning", base.wholeRecordsDenial(UnitModule.PLANNING))
        assertEquals(null, base.copy(personal = listOf(on("planning.open"))).wholeRecordsDenial(UnitModule.PLANNING))
        assertEquals(null, legacy.wholeRecordsDenial(UnitModule.PLANNING))
    }
}
