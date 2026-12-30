package erp

import erp.access.api.Permission
import erp.access.domain.Authority
import erp.access.domain.Decision
import erp.access.domain.EffectiveModule
import erp.access.domain.JoiningMember
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonRule
import erp.access.domain.PlantUnit
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.access.domain.WorkUnit
import erp.plant.api.Sector
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.util.UUID

/** Catálogo de permissões, ações anunciadas à interface, resumo da ficha e revisão do acesso, sem banco. */
@Tag("unit")
class PermissionRulesTest {
    private val managed = Authority(
        UUID.fromString("00000000-0000-0000-0000-000000000001"),
        GroupId("grupo"),
        true,
        false,
        listOf(Sector("a", "A"), Sector("b", "B")),
        emptyList(),
        emptySet(),
        emptySet(),
    )

    private fun on(key: String, sector: String? = null) = PersonRule(key, sector, Decision.ALLOW)

    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    @Test fun oldActionsTranslateToTheCatalogAndBack() {
        val canonical = mapOf(
            "orders.release" to "orders.release",
            "access.operations" to "admin.open",
            "dashboard.management" to "dashboard.data.management",
            "production.read" to "orders.open",
            "production.release" to "orders.release",
            "production.report" to "board.report",
            "stock.read" to "stock.open",
            "outro" to "outro",
        )
        canonical.forEach { (old, key) -> assertEquals(key, PermissionCatalog.canonical(old), old) }
        val legacy = mapOf(
            "admin.open" to "access.operations", "dashboard.data.management" to "dashboard.management",
            "orders.data.costs" to "costs.read",
            "board.data.prices" to "costs.read", "board.data.margin" to "costs.read", "orders.data.people" to "production.read",
            "sales.data.margin" to "sales.read", "board.report" to "production.report", "board.open" to "production.read",
            "costs.simulate" to "costs.read", "stock.open" to "stock.read", "stock.write" to "stock.write",
            // Dia na fábrica, A1-10: a conta legada estornava com a correção da produção.
            "board.reverse" to "production.correct",
        )
        legacy.forEach { (key, old) -> assertEquals(old, PermissionCatalog.legacy(key), key) }
    }

    /** Só fica no catálogo a chave que alguém confere: o administrador alcança tudo, então a administração é uma chave só. */
    @Test fun theCatalogOnlyListsKeysThatSomethingChecks() {
        val administration = PermissionCatalog.modules.single { it.id == "admin" }
        assertEquals(listOf("admin.open"), administration.actions.map { it.key.key })
        val orders = PermissionCatalog.modules.single { it.id == "orders" }
        assertFalse("orders.report" in orders.actions.map { it.key.key }, "o apontamento só existe no Kanban")
        val gone = listOf("admin.teams", "admin.grants", "admin.delegate", "orders.report") +
            listOf("planning.data.people", "outsourcing.data.people", "purchases.data.people")
        for (removed in gone) {
            assertFalse(removed in PermissionCatalog.keys, removed)
        }
    }

    /**
     * Compras e Terceiros não mostram autor, então "ver pessoas" saiu desses módulos (C3). Gravar na unidade inteira exige
     * os campos que restam: preços em Compras; custos e preços em Terceiros.
     */
    @Test fun writingPurchasesAndOutsourcingNeedsOnlyTheRemainingFields() {
        val buyer = managed.copy(unitWide = setOf("purchases.open", "purchases.write", "purchases.data.prices"))
        assertTrue("purchases.write.unit" in buyer.advertised())
        assertFalse("purchases.write.unit" in buyer.copy(unitWide = buyer.unitWide - "purchases.data.prices").advertised())
        assertEquals(listOf("purchases.data.prices"), PermissionCatalog.modules.single { it.id == "purchases" }.fields.map { it.key.key })
        assertEquals(
            listOf("outsourcing.data.costs", "outsourcing.data.prices"),
            PermissionCatalog.modules.single { it.id == "outsourcing" }.fields.map { it.key.key },
        )
        assertEquals(emptyList<Any>(), PermissionCatalog.modules.single { it.id == "planning" }.fields)
    }

    /**
     * As rotas de correção não têm projeção por registro: exigem Ordens na unidade inteira, com todos os campos, e a correção
     * na unidade inteira. `orders.correct.unit` anuncia exatamente isso (B3).
     */
    @Test fun ordersCorrectUnitFollowsTheCorrectionRoutes() {
        val corrector = managed.copy(unitWide = setOf("orders.open", "orders.correct", "orders.data.costs", "orders.data.people"))
        assertTrue("orders.correct.unit" in corrector.advertised())
        assertFalse("orders.correct.unit" in corrector.copy(unitWide = corrector.unitWide - "orders.data.people").advertised())
        val sectorOnly = corrector.copy(unitWide = corrector.unitWide - "orders.correct", personal = listOf(on("orders.correct", "a")))
        // Revalidação R3AN01: a correção só vale na unidade inteira; num setor ela não é anunciada.
        assertFalse("orders.correct" in sectorOnly.advertised())
        assertFalse("orders.correct.unit" in sectorOnly.advertised())
    }

    /** Os formulários de Terceiros usam `outsourcing.write.unit`, a mesma régua das gravações sem projeção (A4). */
    @Test fun outsourcingWriteUnitNeedsTheWholeUnitAndEveryOutsourcingField() {
        val shipper = managed.copy(
            unitWide = setOf("outsourcing.open", "outsourcing.write", "outsourcing.data.costs", "outsourcing.data.prices"),
        )
        assertTrue("outsourcing.write.unit" in shipper.advertised())
        for (field in listOf("outsourcing.data.costs", "outsourcing.data.prices")) {
            val missing = shipper.copy(unitWide = shipper.unitWide - field).advertised()
            assertTrue("outsourcing.write" in missing && "outsourcing.unit" in missing, field)
            assertFalse("outsourcing.write.unit" in missing, field)
        }
        val sectorWriter = shipper.copy(personal = listOf(PersonRule("outsourcing.write", "b", Decision.DENY)))
        assertFalse("outsourcing.write.unit" in sectorWriter.advertised())
    }

    @Test fun unitSuffixesNeedTheWholeUnitAndEveryFieldOfFullRecordModules() {
        val seller = managed.copy(
            unitWide = setOf(
                "sales.open", "sales.write", "sales.data.prices", "sales.data.margin", "sales.data.people", "stock.open", "stock.write",
                "costs.open", "costs.simulate", "dashboard.open", "dashboard.data.prices",
            ),
        )
        val advertised = seller.advertised()
        for (key in listOf("sales.unit", "sales.write.unit", "sales.stock.unit", "stock.unit", "costs.unit", "costs.simulate.unit")) {
            assertTrue(key in advertised, key)
        }
        for (key in listOf("stock.write.unit", "costs.write.unit", "dashboard.data.costs", "dashboard.data.management")) {
            assertFalse(key in advertised, key)
        }
        assertTrue("dashboard.data.prices" in advertised)
        assertEquals(advertised.sorted(), advertised)

        val partial = seller.copy(unitWide = seller.unitWide - "sales.data.people" - "costs.simulate").advertised()
        assertTrue("sales.unit" in partial)
        assertFalse("sales.write.unit" in partial || "sales.stock.unit" in partial || "costs.simulate.unit" in partial)
        assertFalse("sales.stock.unit" in seller.copy(unitWide = seller.unitWide - "stock.write").advertised())

        val local = seller.copy(
            personal = listOf(PersonRule("sales.open", "b", Decision.DENY), PersonRule("dashboard.open", "b", Decision.DENY)),
        )
        assertFalse("sales.unit" in local.advertised() || "dashboard.data.prices" in local.advertised())
        assertEquals(setOf("a"), local.scope("sales.open").sectors)
    }

    /** Só os módulos de registro completo anunciam `.write.unit`; o Planejamento, mesmo com tudo, não. */
    @Test fun writeUnitIsOnlyForFullRecordModules() {
        val planner = managed.copy(unitWide = setOf("planning.open", "planning.write"))
        assertTrue("planning.unit" in planner.advertised())
        assertFalse("planning.write.unit" in planner.advertised())
        assertEquals(
            listOf(
                "people.write", "people.delete", "people.preview", "people.delegate", "teams.write", "teams.delete",
                "profiles.write", "profiles.delete", "sectors.write",
            ),
            PermissionCatalog.capabilities.map { it.key },
        )
    }

    @Test fun summaryListsGrantedActionsAndWhereTheyHold() {
        val seller = listOf("sales.open", "sales.write", "sales.data.prices", "sales.data.margin", "sales.data.people").map { on(it) }
        val actor = managed.copy(
            personal = seller + on("orders.open", "a"),
            inherited = setOf("orders.open" to "b"),
        )
        val summary = actor.summary().associateBy { it.moduleId }
        assertEquals(EffectiveModule("sales", Shown.Granted(listOf("Consultar", "Registrar vendas")), Shown.Reach(null)), summary["sales"])
        assertEquals(EffectiveModule("orders", Shown.Granted(listOf("Consultar")), Shown.Reach(listOf("A", "B"))), summary["orders"])
        assertEquals(EffectiveModule("stock", Shown.Granted(emptyList()), Shown.Reach(emptyList())), summary["stock"])
        assertEquals(PermissionCatalog.modules.map { it.id }, actor.summary().map { it.moduleId })
    }

    /**
     * Dia na fábrica A1-14: cada ação diz onde vale, e a negação num setor aparece. O Rafael (equipes A e B) teve o
     * apontamento negado em A: a ficha diz "Consultar · A, B" e "Apontar produção · B", não as duas ações nos dois setores.
     */
    @Test fun summaryShowsWhereEachActionHoldsIncludingASectorDenial() {
        val team = setOf("board.open" to "a", "board.open" to "b", "board.report" to "a", "board.report" to "b")
        val denied = managed.copy(inherited = team, personal = listOf(PersonRule("board.report", "a", Decision.DENY)))
        assertEquals(
            listOf(
                EffectiveModule("board", Shown.Granted(listOf("Consultar")), Shown.Reach(listOf("A", "B"))),
                EffectiveModule("board", Shown.Granted(listOf("Apontar produção")), Shown.Reach(listOf("B"))),
            ),
            denied.summary().filter { it.moduleId == "board" },
        )
        assertEquals(
            listOf(EffectiveModule("board", Shown.Granted(listOf("Consultar", "Apontar produção")), Shown.Reach(listOf("A", "B")))),
            managed.copy(inherited = team).summary().filter { it.moduleId == "board" },
        )
    }

    /**
     * Varredura V06: Planejamento, Terceiros, Estoque e os demais módulos de registro só abrem na unidade inteira (o menu
     * exige `<módulo>.unit`); concedidos só num setor, a ficha mostra "Sem acesso". Ordens, Kanban, Pessoas do setor e Painel abrem
     * por setor, como a Produtividade, e mostram onde valem.
     */
    @Test fun summaryShowsSectorGrantsOnlyForModulesThatOpenBySector() {
        val sectorOnly = listOf("planning", "outsourcing", "stock", "costs", "purchases", "sales", "engineering")
        val bySector = listOf("orders", "board", "team", "dashboard", "productivity")
        val actor = managed.copy(inherited = (sectorOnly + bySector).map { "$it.open" to "a" }.toSet() + ("stock.write" to "a"))
        val summary = actor.summary().associateBy { it.moduleId }
        for (module in sectorOnly) {
            assertEquals(EffectiveModule(module, Shown.Granted(emptyList()), Shown.Reach(emptyList())), summary[module], module)
        }
        for (module in bySector) {
            assertEquals(Shown.Reach(listOf("A")), summary.getValue(module).scope, module)
            assertTrue(summary.getValue(module).access.actions.isNotEmpty(), module)
        }
        val keeper = listOf("stock.open", "stock.write", "stock.data.costs", "stock.data.people").map { on(it) }
        val unitWide = managed.copy(personal = keeper).summary().single { it.moduleId == "stock" }
        assertEquals(EffectiveModule("stock", Shown.Granted(listOf("Consultar", "Lançar estoque")), Shown.Reach(null)), unitWide)
    }

    /** Revalidação R2AN03: o catálogo diz à tela quais módulos abrem por setor, para que "Editar usuário" só os mostre num setor. */
    @Test fun theCatalogTellsWhichModulesOpenBySector() {
        val bySector = listOf("orders", "board", "team", "dashboard", "productivity")
        assertEquals(bySector, PermissionCatalog.modules.filter { it.bySector }.map { it.id })
    }

    /**
     * Revalidação R3AN01: num setor só valem a consulta e os campos dos módulos por setor e o apontamento e o estorno do
     * apontamento no Kanban (dia na fábrica, A1-10); criar, liberar, conferir, corrigir e encerrar OS e os campos do Painel
     * exigem a unidade inteira. Na Produtividade valem num setor também a manutenção e o cadastro das máquinas (ADR 0021) e os
     * nomes de quem apontou (ADR 0024).
     */
    @Test fun onlySomePermissionsHoldInASector() {
        val bySector = PermissionCatalog.modules.flatMap { it.actions + it.fields }.filter { it.bySector }.map { it.key.key }
        assertEquals(
            listOf(
                "orders.open", "orders.data.costs", "orders.data.people", "board.open", "board.report", "board.reverse",
                "board.data.costs", "board.data.prices", "board.data.margin", "board.data.people", "team.open", "team.data.people",
                "dashboard.open", "productivity.open", "productivity.maintain", "productivity.machines", "productivity.data.people",
            ),
            bySector,
        )
        val actor = managed.copy(personal = listOf("orders.open", "orders.create", "orders.release", "orders.close").map { on(it, "a") })
        val orders = actor.summary().single { it.moduleId == "orders" }
        assertEquals(EffectiveModule("orders", Shown.Granted(listOf("Consultar")), Shown.Reach(listOf("A"))), orders)
        val announced = actor.advertised().filter { it.startsWith("orders") || it.startsWith("production") }
        assertEquals(listOf("orders.open", "production.read"), announced)
    }

    /**
     * Dia na fábrica, A1-10: "Estornar apontamento" é caixa própria do Kanban, vale num setor e é anunciada a quem a tem num
     * setor; "Corrigir conferência" não estorna mais.
     */
    @Test fun reversingAReportIsItsOwnSectorPermission() {
        val board = PermissionCatalog.modules.single { it.id == "board" }
        assertEquals(listOf("Consultar", "Apontar produção", "Estornar apontamento"), board.actions.map { it.label })
        val leader = managed.copy(personal = listOf(on("board.open", "a"), on("board.reverse", "a")))
        assertTrue("board.reverse" in leader.advertised())
        val corrector = managed.copy(unitWide = setOf("orders.open", "orders.correct", "orders.data.costs", "orders.data.people"))
        assertFalse("board.reverse" in corrector.advertised())
    }

    /** ADR 0024: consultar a Produtividade não mostra quem produziu; a caixa dos nomes é outra, vale num setor e exige a consulta. */
    @Test fun theNamesInProductivityNeedTheirOwnBox() {
        fun names(vararg rules: PersonRule) = managed.copy(personal = rules.toList()).scope(Permission.PRODUCTIVITY_PEOPLE)
        assertFalse(names(on("productivity.open", "a")).granted)
        assertFalse(names(on("productivity.data.people", "a")).granted)
        val one = names(on("productivity.open", "a"), on("productivity.data.people", "a"))
        assertEquals(listOf(true, false, false), listOf("a", "b", null).map(one::reaches))
        assertTrue(managed.copy(administrator = true).scope(Permission.PRODUCTIVITY_PEOPLE).unrestricted)
        assertEquals(
            listOf("Produtividade por funcionário"),
            PermissionCatalog.modules.single {
                it.id == "productivity"
            }.fields.map { it.label },
        )
    }

    @Test fun summaryNamesEachModuleAndItsGrantedActions() {
        assertEquals("Planejamento", PermissionCatalog.modules.single { it.id == "planning" }.name)
        val seller = listOf("sales.open", "sales.write", "sales.data.prices", "sales.data.margin", "sales.data.people")
        val actor = managed.copy(personal = seller.map { on(it) })
        assertEquals(Shown.Granted(listOf("Consultar", "Registrar vendas")), actor.summary().single { it.moduleId == "sales" }.access)
    }

    /**
     * Terceiro dia, T1-06: cada caixa diz o que exige para valer. A ação e o campo exigem o Consultar do módulo (R1-02); as
     * ações das rotas sem projeção (corrigir conferência e gravar em Custos, Terceiros, Compras, Vendas e Estoque) exigem
     * também todos os campos do módulo, a mesma régua que anuncia `<ação>.unit` à tela.
     */
    @Test fun eachOptionSaysWhatItNeedsToHold() {
        val options = PermissionCatalog.modules.flatMap { it.actions + it.fields }
        val requires = options.associate { option -> option.key.key to option.requires.map { it.key } }
        assertEquals(emptyList<String>(), requires["stock.open"])
        assertEquals(listOf("stock.open"), requires["stock.data.costs"])
        assertEquals(listOf("orders.open"), requires["orders.receive"])
        assertEquals(listOf("planning.open"), requires["planning.write"])
        assertEquals(listOf("stock.open", "stock.data.costs", "stock.data.people"), requires["stock.write"])
        assertEquals(
            listOf("orders.correct", "costs.write", "outsourcing.write", "purchases.write", "sales.write", "stock.write"),
            requires.filterValues { it.size > 1 }.keys.toList(),
        )
        for (action in options.filter { it.requires.size > 1 }) {
            val all = action.requires.map { it.key }.toSet() + action.key.key
            assertTrue(action.key.key + ".unit" in managed.copy(unitWide = all).advertised(), action.key.key)
            for (missing in action.requires) {
                assertFalse(action.key.key + ".unit" in managed.copy(unitWide = all - missing.key).advertised(), missing.key)
            }
        }
    }

    /**
     * Terceiro dia, T1-06: a ficha só promete a ação que a tela dá. "Lançar estoque" sem "Nomes dos responsáveis" não grava
     * nada no Estoque (a tela pede `stock.write.unit`), então a ficha diz só "Consultar".
     */
    @Test fun theSummaryPromisesOnlyWhatTheScreenGives() {
        val keeper = managed.copy(unitWide = setOf("stock.open", "stock.write", "stock.data.costs"))
        assertEquals(Shown.Granted(listOf("Consultar")), keeper.summary().single { it.moduleId == "stock" }.access)
        val whole = keeper.copy(unitWide = keeper.unitWide + "stock.data.people")
        assertEquals(Shown.Granted(listOf("Consultar", "Lançar estoque")), whole.summary().single { it.moduleId == "stock" }.access)
        val reporter = managed.copy(inherited = setOf("board.open" to "a", "board.report" to "a"))
        assertEquals(Shown.Granted(listOf("Consultar", "Apontar produção")), reporter.summary().single { it.moduleId == "board" }.access)
    }

    @Test fun workContextTravelsWithEachUnitItsMenuAndItsRevision() {
        val account = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val unit = WorkUnit(
            PlantId("p1"),
            "Fábrica 1",
            "Grupo",
            listOf("orders.open", null),
            listOf(Sector("a", "A")),
            "America/Sao_Paulo",
            true,
            "r1",
            "https://financeiro.example",
        )
        assertEquals(
            """{"accountId":"$account","units":[{"id":"p1","name":"Fábrica 1","groupName":"Grupo","actions":["orders.open",null],""" +
                """"sectors":[{"id":"a","name":"A","productionStep":true}],""" +
                """"timeZone":"America/Sao_Paulo","managed":true,"accessRevision":"r1","financeUrl":"https://financeiro.example"},""" +
                """{"id":"p1","name":"Fábrica 1","groupName":"Grupo","actions":["orders.open",null],""" +
                """"sectors":[{"id":"a","name":"A","productionStep":true}],""" +
                """"timeZone":"America/Sao_Paulo","managed":false,"accessRevision":"r1","financeUrl":null}]}""",
            json.writeValueAsString(WorkContext(account, listOf(unit, unit.copy(managed = false, financeUrl = null)))),
        )
        assertEquals(
            """{"id":"p2","name":"Fábrica 2","groupName":"Grupo","timeZone":"America/Manaus","financeUrl":null}""",
            json.writeValueAsString(PlantUnit(PlantId("p2"), "Fábrica 2", "Grupo", "America/Manaus", null)),
        )
        assertEquals("""{"id":"$account","name":"Ana","role":"Líder"}""", json.writeValueAsString(TeamMember(account, "Ana", "Líder")))
    }

    @Test fun legacyRulesAreMaterializedForTheFirstEdit() {
        val rules = listOf(on("sales.open"))
        assertEquals(rules, managed.copy(personal = rules).editableRules())
        val old = setOf("stock.read" to null, "production.report" to "a", "access.operations" to null)
        assertEquals(emptyList<PersonRule>(), managed.copy(managed = false, administrator = true, old = old).editableRules())
        assertEquals(
            listOf(on("board.report", "a"), on("stock.open"), on("stock.data.people")),
            managed.copy(managed = false, old = old).editableRules(),
        )
    }

    /** Volta ao 10/10, 3.4: quem entra numa equipe sem política leva as regras que a ficha legada mostraria. */
    @Test fun aJoiningMemberKeepsTheRulesItsLegacyRecordShows() {
        val old = setOf("stock.read" to null, "production.report" to "a")
        assertEquals(managed.copy(managed = false, old = old).editableRules(), JoiningMember(false, false, 3, old).rules)
        assertEquals(emptyList<PersonRule>(), JoiningMember(false, true, 3, old).rules)
    }

    @Test fun revisionHashesACanonicalTextOfEverythingThatDefinesTheAuthority() {
        val actor = managed.copy(
            sectors = listOf(Sector("a", "A\"q")),
            personal = listOf(PersonRule("k", null, Decision.ALLOW)),
            old = setOf("b" to "s", "a" to "z", "a" to null),
        )
        val memberships = listOf("t\\1", null, 3)
        val revision = actor.revision(PlantId("p"), memberships)
        assertEquals("95a28a41c8d12bb7064a37706da96fc51ed816de126fcdf513dbf75d8778cd20", revision)
        assertNotEquals(revision, actor.revision(PlantId("q"), memberships))
        assertNotEquals(revision, actor.copy(administrator = true).revision(PlantId("p"), memberships))
    }

    /**
     * Varredura V01: a lista de setores é da unidade, não da pessoa. Um setor novo ou excluído (só sai o que nada usa) não
     * muda o que ela alcança, então não remonta a tela de ninguém; regra, equipe e perfil continuam na revisão.
     */
    @Test fun revisionIgnoresTheSectorListOfTheUnit() {
        val actor = managed.copy(personal = listOf(on("stock.open"), on("board.open", "a")))
        val memberships = listOf("equipe", "a", 1, "board.report")
        val revision = actor.revision(PlantId("p"), memberships)
        assertEquals(revision, actor.copy(sectors = managed.sectors + Sector("c", "C")).revision(PlantId("p"), memberships))
        assertEquals(revision, actor.copy(sectors = listOf(Sector("a", "A"))).revision(PlantId("p"), memberships))
        assertNotEquals(revision, actor.copy(personal = listOf(on("stock.open"))).revision(PlantId("p"), memberships))
        assertNotEquals(revision, actor.revision(PlantId("p"), listOf("equipe", "b", 1, "board.report")))
    }
}
