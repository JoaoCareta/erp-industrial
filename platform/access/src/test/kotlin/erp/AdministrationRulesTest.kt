package erp

import erp.access.api.PlantSector
import erp.access.api.auditSegment
import erp.access.domain.AdminPerson
import erp.access.domain.AdminProfile
import erp.access.domain.AdminSector
import erp.access.domain.AdminTeam
import erp.access.domain.AuditAction
import erp.access.domain.AuditEntry
import erp.access.domain.AuditFilter
import erp.access.domain.AuditPage
import erp.access.domain.Capability
import erp.access.domain.Decision
import erp.access.domain.DirectoryView
import erp.access.domain.EffectiveModule
import erp.access.domain.IdentityChange
import erp.access.domain.MembershipChange
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonEntry
import erp.access.domain.PersonInput
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.access.domain.ProfileScope
import erp.access.domain.Sector
import erp.access.domain.SectorChange
import erp.access.domain.SectorInput
import erp.access.domain.SectorUsage
import erp.access.domain.TeamInput
import erp.access.domain.changed
import erp.access.domain.citedIds
import erp.access.domain.citedSectors
import erp.access.domain.emailInUse
import erp.access.domain.identityInUse
import erp.access.domain.identityRefused
import erp.access.domain.inheritedRight
import erp.access.domain.loginInUse
import erp.access.domain.personChanges
import erp.access.domain.profileRules
import erp.access.domain.replayedCreation
import erp.access.domain.requireFreeLogin
import erp.access.domain.requireRevision
import erp.access.domain.requireSectorUnused
import erp.access.domain.ruleChanges
import erp.access.domain.staleRecord
import erp.access.domain.teamChanges
import erp.access.domain.validatePermissionKey
import erp.access.domain.validateRuleRequirements
import erp.access.domain.validateRules
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.SectorParameter
import erp.shared.kernel.Shown
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Regras da ficha de administração, sem banco: validação, repetição idempotente e trilha de auditoria. */
@Tag("unit")
class AdministrationRulesTest {
    private fun id() = UUID.randomUUID()
    private val key = PermissionCatalog.keys.first { !it.startsWith("admin.") }
    private val other = PermissionCatalog.keys.last { !it.startsWith("admin.") && it != key }
    private val sectors = setOf("corte", "pintura")
    private val team = UUID.randomUUID()

    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private fun uuid(n: Int) = UUID.fromString("00000000-0000-0000-0000-%012d".format(n))

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    @Test fun personInputKeepsWhatArrivedAndScopesPrintTheirKey() {
        val id = UUID.randomUUID()
        val input = PersonInput(" Ana ", " ana ", revision = 3, id = id, temporaryPassword = "segredo-segredo")
        assertEquals(listOf(" Ana ", " ana ", "segredo-segredo"), listOf(input.name, input.login, input.temporaryPassword))
        assertEquals(3 to id, input.revision to input.id)
        assertEquals(" ana@fabrica.example ", PersonInput("Ana", email = " ana@fabrica.example ").email)
        assertEquals("unit", ProfileScope.UNIT.toString())
    }

    @Test fun thePersonInputDoesNotShowTheTemporaryPassword() {
        assertFalse("segredo-segredo" in PersonInput("Ana", temporaryPassword = "segredo-segredo").toString())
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
        // Revalidação R3AN01: a ação que só vale na unidade inteira não tem regra por setor.
        validateRules(listOf(PersonRule("orders.create", null, Decision.ALLOW)), sectors)
        val inSector = listOf(PersonRule("orders.create", "corte", Decision.ALLOW))
        val unitOnly = assertThrows<DomainError.Invalid> { validateRules(inSector, sectors) }
        assertEquals("Criar OS vale só em todos os setores da unidade", unitOnly.message)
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
        ProfileInput("L", "d".repeat(255), ProfileScope.SECTORS.key, setOf("board.open")).validate()
        invalid { ProfileInput(" ", scope = "unit").validate() }
        // Dia na fábrica, A1-11: perfil sem nenhum acesso não serve a ninguém.
        val empty = assertThrows<DomainError.Invalid> { ProfileInput("Vazio", scope = "unit").validate() }
        assertEquals("Marque ao menos um acesso", empty.message)
        // Dia na fábrica, A1-09: num perfil por setor só entra o que vale num setor; na unidade inteira, tudo.
        ProfileInput("Encarregado", scope = "sectors", rights = setOf("board.open", "board.reverse")).validate()
        ProfileInput("Supervisor", scope = "unit", rights = setOf("orders.open", "orders.receive")).validate()
        val unitOnly = assertThrows<DomainError.Invalid> {
            ProfileInput("Encarregado", scope = "sectors", rights = setOf("orders.open", "orders.receive")).validate()
        }
        assertEquals("Conferir produtos vale só em todos os setores da unidade", unitOnly.message)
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

    /** Dia na fábrica, R1-02: no perfil e na equipe, toda ação e todo campo vêm com a consulta do módulo; sem ela, nada abre. */
    @Test fun actionsAndFieldsComeWithTheConsultationOfTheirModule() {
        val profile = assertThrows<DomainError.Invalid> {
            ProfileInput("Troca de alcance", scope = "sectors", rights = setOf("dashboard.open", "board.report")).validate()
        }
        assertEquals("Marque Consultar em Kanban para Apontar produção", profile.message)
        ProfileInput("Troca de alcance", scope = "sectors", rights = setOf("dashboard.open", "board.open", "board.report")).validate()
        val named = assertThrows<DomainError.Invalid> {
            ProfileInput("Remessas", scope = "unit", rights = setOf("outsourcing.write")).validate()
        }
        assertEquals(
            "Marque Consultar remessas, Custos de produção e materiais e Preços e valores comerciais em Terceiros para Movimentar remessas",
            named.message,
        )
        val team = assertThrows<DomainError.Invalid> { TeamInput("Montagem", "corte", setOf("board.reverse")).validate(sectors) }
        assertEquals("Marque Consultar em Kanban para Estornar apontamento", team.message)
        TeamInput("Montagem", "corte", setOf("board.open", "board.reverse", "board.data.costs")).validate(sectors)
        val field = assertThrows<DomainError.Invalid> {
            ProfileInput("Custos", scope = "unit", rights = setOf("stock.data.costs")).validate()
        }
        assertEquals("Marque Consultar em Estoque para Custos de produção e materiais", field.message)
        val teamField = assertThrows<DomainError.Invalid> { TeamInput("Montagem", "corte", setOf("board.data.people")).validate(sectors) }
        assertEquals("Marque Consultar em Kanban para Nomes dos responsáveis", teamField.message)
    }

    /**
     * Terceiro dia, Q2-08: "Consultar integrantes" devolve a lista vazia sem "Nomes dos responsáveis"; o perfil e a equipe só
     * valem com o par, e a recusa diz o que falta.
     */
    @Test fun consultingTheTeamComesWithTheNamesField() {
        val profile = assertThrows<DomainError.Invalid> {
            ProfileInput("Supervisor", scope = "unit", rights = setOf("team.open")).validate()
        }
        assertEquals("Marque Nomes dos responsáveis em Equipe para Consultar integrantes", profile.message)
        val team = assertThrows<DomainError.Invalid> { TeamInput("Montagem", "corte", setOf("team.open")).validate(sectors) }
        assertEquals("Marque Nomes dos responsáveis em Equipe para Consultar integrantes", team.message)
        ProfileInput("Supervisor", scope = "unit", rights = setOf("team.open", "team.data.people")).validate()
        TeamInput("Montagem", "corte", setOf("team.open", "team.data.people")).validate(sectors)
        val field = assertThrows<DomainError.Invalid> { TeamInput("Montagem", "corte", setOf("team.data.people")).validate(sectors) }
        assertEquals("Marque Consultar integrantes em Equipe para Nomes dos responsáveis", field.message)
    }

    /**
     * Terceiro dia, T1-06: na unidade inteira, a ação que grava registros completos só vale com todos os campos do módulo
     * (a tela pede `<ação>.unit`); o perfil sem eles é recusado com o nome do que falta.
     */
    @Test fun aWholeRecordActionComesWithEveryFieldOfItsModule() {
        val stock = setOf("stock.open", "stock.write", "stock.data.costs")
        val keeper = assertThrows<DomainError.Invalid> { ProfileInput("Compras e estoque", scope = "unit", rights = stock).validate() }
        assertEquals("Marque Nomes dos responsáveis em Estoque para Lançar estoque", keeper.message)
        ProfileInput("Compras e estoque", scope = "unit", rights = stock + "stock.data.people").validate()
        val corrector = assertThrows<DomainError.Invalid> {
            ProfileInput("Supervisor", scope = "unit", rights = setOf("orders.open", "orders.correct")).validate()
        }
        assertEquals(
            "Marque Custos de produção e materiais e Nomes dos responsáveis em Ordens de produção para Corrigir conferência",
            corrector.message,
        )
    }

    /**
     * Terceiro dia, T1-01: na ficha da pessoa, a regra que deixa uma ação ou um campo valendo sem o que ele exige, no mesmo
     * alcance, é recusada como no perfil; o que já faltava antes da gravação (um perfil antigo, a ficha legada) não a impede.
     */
    @Test fun personalRulesComeWithWhatTheyRequireInTheirScope() {
        val nothing = { _: String, _: String? -> false }
        fun allow(key: String, sector: String? = null) = PersonRule(key, sector, Decision.ALLOW)
        fun deny(key: String, sector: String? = null) = PersonRule(key, sector, Decision.DENY)
        fun refusal(rules: List<PersonRule>, inherited: (String, String?) -> Boolean = nothing, prior: List<PersonRule> = emptyList()) =
            assertThrows<DomainError.Invalid> { validateRuleRequirements(rules, prior, inherited) }.message
        // O Sérgio: Conferir produtos na unidade inteira sem o Consultar de Ordens.
        assertEquals("Marque Consultar em Ordens de produção para Conferir produtos", refusal(listOf(allow("orders.receive"))))
        validateRuleRequirements(listOf(allow("orders.open"), allow("orders.receive")), emptyList(), nothing)
        val supervisor = AdminProfile(id(), "Supervisor", "", "unit", setOf("orders.open"), 1)
        validateRuleRequirements(listOf(allow("orders.receive")), emptyList(), inheritedRight(supervisor, emptyList()))
        // Negar o que uma ação herdada exige a deixaria sem valer; negar as duas, não.
        val stock = setOf("stock.open", "stock.write", "stock.data.costs", "stock.data.people")
        val keeper = inheritedRight(AdminProfile(id(), "Estoque", "", "unit", stock, 1), emptyList())
        assertEquals("Marque Nomes dos responsáveis em Estoque para Lançar estoque", refusal(listOf(deny("stock.data.people")), keeper))
        validateRuleRequirements(listOf(deny("stock.data.people"), deny("stock.write")), emptyList(), keeper)
        // Num setor, a consulta vem da equipe do setor ou do perfil por setor com equipe nele; a negação da unidade vale nele.
        val painting = AdminTeam(id(), "Pintura", "pintura", setOf("board.open"), emptySet(), 1)
        val member = inheritedRight(null, listOf(painting))
        validateRuleRequirements(listOf(allow("board.report", "pintura")), emptyList(), member)
        assertEquals("Marque Consultar em Kanban para Apontar produção", refusal(listOf(allow("board.report", "corte")), member))
        assertEquals(
            "Marque Consultar em Kanban para Apontar produção",
            refusal(listOf(allow("board.report", "pintura"), deny("board.open")), member),
        )
        val production = AdminProfile(id(), "Produção", "", "sectors", setOf("board.open"), 1)
        val withTeam = inheritedRight(production, listOf(painting.copy(rights = emptySet())))
        validateRuleRequirements(listOf(allow("board.report", "pintura")), emptyList(), withTeam)
        assertEquals(
            "Marque Consultar em Kanban para Apontar produção",
            refusal(listOf(allow("board.report", "pintura")), inheritedRight(production, emptyList())),
        )
        // No setor só conta o que vale num setor; o que faltava antes da gravação não a impede.
        val old = inheritedRight(AdminProfile(id(), "Antigo", "", "unit", setOf("stock.open", "stock.write"), 1), listOf(painting))
        validateRuleRequirements(listOf(allow("board.report", "pintura")), emptyList(), old)
        validateRuleRequirements(listOf(allow("orders.receive"), allow("board.open")), listOf(allow("orders.receive")), nothing)
        assertEquals(
            "Marque Consultar em Ordens de produção para Conferir produtos",
            refusal(listOf(allow("orders.receive")), nothing, listOf(allow("board.report"))),
        )
        // O administrador alcança tudo: as regras dele não pedem nada.
        val rules = listOf(allow("orders.receive"))
        PersonInput("Ana", administrator = true, rules = rules).validateRequirements(emptyList(), nothing)
        invalid { PersonInput("Ana", rules = rules).validateRequirements(emptyList(), nothing) }
    }

    /** Dia na fábrica, R1-03: no histórico, a regra do perfil por setor vale nos setores das equipes, não na unidade inteira. */
    @Test fun theHistoryRecordsTheScopeOfAProfileRule() {
        val reverse = setOf("board.open", "board.reverse")
        assertEquals(
            listOf("board.open/@teams" to "inherit → allow", "board.reverse/@teams" to "inherit → allow"),
            ruleChanges(emptyList(), profileRules(ProfileScope.SECTORS.key, reverse)),
        )
        assertEquals(
            listOf("board.open/*" to "allow → inherit", "board.open/@teams" to "inherit → allow"),
            ruleChanges(
                AdminProfile(UUID.randomUUID(), "Turno", "", ProfileScope.UNIT.key, setOf("board.open"), 1).rules(),
                profileRules(ProfileScope.SECTORS.key, setOf("board.open")),
            ),
        )
    }

    /** Dia na fábrica, R1-10: "Alterou equipe" diz o que mudou: nome, setor e integrantes, só o que mudou. */
    @Test fun aTeamEditRecordsWhatChanged() {
        val first = UUID.randomUUID()
        val saved = AdminTeam(team, "Pintura de apoio", "pintura", setOf(key), setOf(first), 3)
        val moved = TeamInput(" Pintura de apoio ", "lixamento", setOf(other), setOf(first))
        assertEquals("sector=pintura → lixamento", teamChanges(saved, moved))
        assertEquals("name=Pintura de apoio → Apoio 10%25%3B;members=$first → ", teamChanges(saved, TeamInput("Apoio 10%;", "pintura")))
        assertEquals("", teamChanges(null, TeamInput("Nova", "corte")))
    }

    @Test fun teamsBelongToASectorOfThePlant() {
        TeamInput(" Corte A ", "corte", setOf(key)).validate(sectors)
        TeamInput("T", "corte").validate(sectors)
        TeamInput("T".repeat(128), "corte").validate(sectors)
        invalid { TeamInput(" ", "corte").validate(sectors) }
        invalid { TeamInput("T".repeat(129), "corte").validate(sectors) }
        invalid { TeamInput("Corte A", "solda").validate(sectors) }
        invalid { TeamInput("Corte A", "corte", setOf("admin.users")).validate(sectors) }
        // Dia na fábrica, A1-09: a equipe vale no setor dela; o que só vale na unidade inteira não entra.
        invalid { TeamInput("Corte A", "corte", setOf("orders.receive")).validate(sectors) }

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

    /** Volta ao 10/10, 9.4: o adaptador do diretório só traduz o status; a recusa e a mensagem têm nome aqui. */
    @Test fun directoryRefusalsHaveNames() {
        assertEquals(
            listOf("Login em uso", "E-mail em uso", "Login ou e-mail em uso"),
            listOf(loginInUse(), emailInUse(), identityInUse()).map {
                it.message
            },
        )
        assertEquals("Cadastro recusado pelo diretório", identityRefused().message)
    }

    /** Volta ao 10/10, 2.1: o nome da equipe é único no setor, e a própria equipe não conflita com ela mesma. */
    @Test fun aTeamNameIsFreeOnlyForTheTeamThatHoldsIt() {
        val input = TeamInput("Solda", "corte")
        val holder = AdminTeam(team, "Solda", "corte", emptySet(), emptySet(), 1)
        assertDoesNotThrow { input.requireFreeName(team, emptyList()) }
        assertDoesNotThrow { input.requireFreeName(team, listOf(holder)) }
        val refusal = assertThrows<DomainError.Conflict> { input.requireFreeName(id(), listOf(holder)) }
        assertEquals("Já existe uma equipe com esse nome nesse setor", refusal.message)
        // Varredura V18: o nome repetido não conta caixa, acento nem espaço nas pontas; em outro setor ele é livre.
        for (same in listOf(" solda ", "SOLDA", "Sólda")) {
            assertThrows<DomainError.Conflict> { TeamInput(same, "corte").requireFreeName(id(), listOf(holder)) }
        }
        assertDoesNotThrow { TeamInput("Solda", "pintura").requireFreeName(id(), listOf(holder)) }
        assertDoesNotThrow { TeamInput("Solda 2", "corte").requireFreeName(id(), listOf(holder)) }
    }

    /** Volta ao 10/10, 2.2: a criação repetida devolve a ficha gravada; o id em uso com outro conteúdo, onde for, recusa. */
    @Test fun aCreationReplaysTheSavedRecordAndRefusesAnIdTakenElsewhere() {
        assertEquals("gravada", replayedCreation("gravada", taken = true) { it == "gravada" })
        assertEquals(null, replayedCreation<String>(null, taken = false) { true })
        val changed = assertThrows<DomainError.Conflict> { replayedCreation("gravada", taken = true) { false } }
        assertEquals("O cadastro foi alterado. Atualize a ficha.", changed.message)
        assertThrows<DomainError.Conflict> { replayedCreation<String>(null, taken = true) { true } }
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

    @Test fun profileTeamAndSectorInputsKeepWhatArrived() {
        val profile = ProfileInput(" Líder ", " Turno ", "unit", revision = 4, id = uuid(1))
        assertEquals(
            listOf<Any?>(" Líder ", " Turno ", 4, uuid(1)),
            listOf(profile.name, profile.description, profile.revision, profile.id),
        )
        val team = TeamInput(" Corte A ", "corte", revision = 2, id = uuid(2))
        assertEquals(listOf<Any?>(" Corte A ", 2, uuid(2)), listOf(team.name, team.revision, team.id))
        assertEquals(" Pintura ", SectorInput(" Pintura ").name)
        assertEquals(null, SectorInput(" Pintura ").id)
    }

    @Test fun directoryTravelsWithTeamsSectorsModulesAndProfiles() {
        val view = DirectoryView(
            listOf(Capability.PEOPLE_WRITE),
            listOf(AdminTeam(uuid(1), "Corte A", "corte", setOf("planning.open"), setOf(uuid(2)), 3, listOf("Ana"))),
            AdminSector.of(
                listOf(PlantSector("corte", "Corte", parameters = listOf(SectorParameter(ParameterKind.NUMBER, "Espessura")))),
                mapOf("corte" to SectorUsage(teams = 1, people = 2, links = 0)),
            ),
            PermissionCatalog.modules.filter { it.id == "planning" },
            listOf(AdminProfile(uuid(3), "Líder", "Turno", "unit", setOf("planning.open"), 2, members = 5)),
        )
        assertEquals(
            """{"capabilities":["people.write"],""" +
                """"teams":[{"id":"${uuid(1)}","name":"Corte A","sectorId":"corte","rights":["planning.open"],""" +
                """"memberIds":["${uuid(2)}"],"revision":3,"memberNames":["Ana"],"schedule":null}],""" +
                """"sectors":[{"id":"corte","name":"Corte","productionStep":true,""" +
                """"parameters":[{"kind":"number","name":"Espessura"}],"revision":1,""" +
                """"usage":{"teams":1,"people":2,"links":0,"inUse":true}}],""" +
                """"modules":[{"id":"planning","name":"Planejamento","actions":[""" +
                """{"key":"planning.open","label":"Consultar","bySector":false,"requires":[]},""" +
                """{"key":"planning.write","label":"Separar peças para montagem","bySector":false,"requires":["planning.open"]}],""" +
                """"fields":[],"bySector":false}],""" +
                """"profiles":[{"id":"${uuid(3)}","name":"Líder","description":"Turno","scope":"unit","rights":["planning.open"],""" +
                """"revision":2,"members":5}]}""",
            json.writeValueAsString(view),
        )
        assertEquals("people.write", Capability.PEOPLE_WRITE.toString())
    }

    @Test fun peopleTravelWithTheirRoleTeamsAndEffectiveAccess() {
        val person = AdminPerson(
            uuid(4),
            "Ana",
            "ana",
            true,
            2,
            setOf(uuid(1)),
            listOf(PersonRule("planning.open", "corte", Decision.ALLOW)),
            listOf(EffectiveModule("planning", Shown.Granted(listOf("Consultar")), Shown.Reach(listOf("Corte")))),
            uuid(3),
            "ana@fabrica.example",
        )
        val plain = person.copy(
            administrator = false,
            teamIds = emptySet(),
            rules = emptyList(),
            effective = emptyList(),
            profileId = null,
            email = "",
        )
        assertEquals(
            """[{"id":"${uuid(4)}","name":"Ana","login":"ana","administrator":true,"revision":2,"teamIds":["${uuid(1)}"],""" +
                """"rules":[{"key":"planning.open","sectorId":"corte","decision":"allow"}],""" +
                """"effective":[{"moduleId":"planning","access":"Consultar","scope":"Corte"}],"profileId":"${uuid(3)}",""" +
                """"email":"ana@fabrica.example"},""" +
                """{"id":"${uuid(4)}","name":"Ana","login":"ana","administrator":false,"revision":2,"teamIds":[],"rules":[],""" +
                """"effective":[],"profileId":null,"email":""}]""",
            json.writeValueAsString(listOf(person, plain)),
        )
        val entries =
            listOf(
                PersonEntry(uuid(5), "Bia", "bia", false, setOf(uuid(1)), null),
                PersonEntry(uuid(6), "Caio", "caio", true, emptySet(), uuid(3)),
            )
        assertEquals(
            """[{"id":"${uuid(5)}","name":"Bia","login":"bia","administrator":false,"teamIds":["${uuid(1)}"],"profileId":null},""" +
                """{"id":"${uuid(6)}","name":"Caio","login":"caio","administrator":true,"teamIds":[],"profileId":"${uuid(3)}"}]""",
            json.writeValueAsString(entries),
        )
        assertEquals(
            """{"name":"Ana","login":"ana","revision":4,"email":"ana@fabrica.example"}""",
            json.writeValueAsString(PersonRecord("Ana", "ana", 4, "ana@fabrica.example")),
        )
    }

    /** Dia na fábrica A1-20: "Alterou usuário" grava o que mudou na ficha, com o `%` e o `;` do texto codificados. */
    @Test fun anEditRecordsWhatChangedInThePersonRecord() {
        val prior = AdminPerson(uuid(1), "Júlia", "julia", false, 2, setOf(uuid(2)), emptyList(), emptyList())
        val promoted =
            PersonInput("Júlia", "julia.costa", true, setOf(uuid(3), uuid(2)), profileId = uuid(4), email = "julia.costa@x.example")
        assertEquals(
            "login=julia → julia.costa;email= → julia.costa@x.example;teams=${uuid(2)} → ${uuid(2)},${uuid(3)};" +
                "profile=- → ${uuid(4)};administrator=false → true",
            personChanges(prior, promoted),
        )
        val renamed = PersonInput(" Júlia ; Costa 100% ", teamIds = emptySet(), email = "")
        assertEquals("name=Júlia → Júlia %3B Costa 100%25;teams=${uuid(2)} → ", personChanges(prior, renamed))
        // Login e e-mail em branco ou nulos numa edição mantêm os atuais: só as regras mudaram, e a ficha não.
        assertEquals("", personChanges(prior, PersonInput("Júlia", "", teamIds = setOf(uuid(2)))))
    }

    @Test fun auditHistoryTravelsWithEveryColumnAndTheNextCursor() {
        val entry = AuditEntry(
            7,
            Instant.parse("2026-12-03T11:30:00Z"),
            Shown.Account("Ana", removed = true),
            AuditAction.ACCOUNT_CREATE.key,
            "bia",
            "allowed",
            "Novo turno",
            "10.0.0.1",
            2,
            Instant.parse("2026-12-03T11:31:00Z"),
        )
        assertEquals(
            """{"entries":[{"id":7,"at":"2026-12-03T11:30:00Z","actorName":"Ana (Removido)","action":"account.create",""" +
                """"target":"bia","result":"allowed","reason":"Novo turno","ip":"10.0.0.1","occurrences":2,""" +
                """"lastAt":"2026-12-03T11:31:00Z"}],"next":6,"names":{"00000000-0000-0000-0000-000000000005":"Bia (Removido)",""" +
                """"00000000-0000-0000-0000-000000000006":"Perfil antigo"}}""",
            json.writeValueAsString(
                AuditPage(
                    listOf(entry),
                    6,
                    mapOf(uuid(5).toString() to Shown.Account("Bia", removed = true), uuid(6).toString() to Shown.Plain("Perfil antigo")),
                ),
            ),
        )
        // Varredura V12: a página leva o nome de quem o alvo ou o motivo citam pelo id, para a tela não mostrar o id.
        val cited = listOf(
            entry.copy(target = "eduk/${uuid(5)}/stock.open/*", reason = "allow → deny"),
            entry.copy(target = "eduk/corte", reason = "- → ${uuid(6)}"),
        )
        assertEquals(setOf(uuid(5), uuid(6)), citedIds(cited))
        assertEquals(emptySet<UUID>(), citedIds(listOf(entry)))
        // Revalidação da V12: o setor citado pelo código, para o histórico nomear também o setor já excluído.
        val sectors = listOf(
            entry.copy(action = AuditAction.SECTOR_REMOVE.key, target = "eduk/acabamento"),
            entry.copy(action = AuditAction.ACCESS_RULE.key, target = "eduk/${uuid(5)}/stock.open/pintura"),
            entry.copy(action = AuditAction.ACCESS_RULE.key, target = "eduk/${uuid(5)}/stock.open/*"),
            entry.copy(action = AuditAction.ACCOUNT_CREATE.key, target = "eduk/corte"),
        )
        // Dia na fábrica, R1-03: os setores das equipes do perfil por setor não são um setor citado.
        val teams = entry.copy(action = AuditAction.ACCESS_RULE.key, target = "eduk/${uuid(5)}/stock.open/@teams")
        assertEquals(setOf("acabamento", "pintura"), citedSectors(sectors + teams))
        assertEquals("account.create", AuditAction.ACCOUNT_CREATE.toString())
    }

    /** Revalidação R2AN01: o nome num trecho do alvo não leva "/" cru, que o Histórico lê como separador. */
    @Test fun aNameInAnAuditTargetKeepsItsSlashEncoded() {
        assertEquals("R2A Kit 1%2F2", auditSegment("R2A Kit 1/2"))
        assertEquals("Kit 10%25 %252F", auditSegment("Kit 10% %2F"))
        assertEquals("Kit", auditSegment("Kit"))
    }

    @Test fun sectorCodeComesFromTheNameWithoutAccentsOrSpaces() {
        assertEquals("corte-laser", SectorInput("  Corte Laser ").code)
        assertEquals("producao-pintura", SectorInput("Produção / Pintura").code)
        SectorInput("Pintura").validate()
        SectorInput("P").validate()
        SectorInput("p".repeat(128)).validate()
        assertThrows<DomainError> { SectorInput("p".repeat(129)).validate() }
        assertThrows<DomainError> { SectorInput(" ").validate() }
        assertThrows<DomainError> { SectorInput("***").validate() }
        assertThrows<DomainError> { SectorInput("a".repeat(129)).validate() }
        // Varredura V05: o nome sem letra nem número não vira código; a recusa diz o que falta.
        assertEquals("Informe o nome do setor", assertThrows<DomainError.Invalid> { SectorInput(" ").validate() }.message)
        assertEquals("Informe o nome do setor", assertThrows<DomainError.Invalid> { SectorInput("p".repeat(129)).validate() }.message)
        val noLetters = "Use letras ou números no nome do setor"
        assertEquals(noLetters, assertThrows<DomainError.Invalid> { SectorInput("😀😀").validate() }.message)
        assertEquals(noLetters, assertThrows<DomainError.Invalid> { SectorInput("***").validate() }.message)
    }

    /**
     * Varredura V05: o diretório recusa a senha igual ao login (política `notUsername`) sem dizer o motivo. A regra nasce
     * aqui, no cadastro e na edição, com a mensagem; a edição sem login compara com o login gravado.
     */
    @Test fun theTemporaryPasswordDiffersFromTheLogin() {
        val message = "Use uma senha temporária diferente do login"
        val login = "ana.oliveira.1"
        val same = assertThrows<DomainError.Invalid> { PersonInput("Ana", login, temporaryPassword = login).validate(sectors) }
        assertEquals(message, same.message)
        val upper = assertThrows<DomainError.Invalid> { PersonInput("Ana", login, temporaryPassword = login.uppercase()).validate(sectors) }
        assertEquals(message, upper.message)
        PersonInput("Ana", "ana.oliveira.1", temporaryPassword = "ana.oliveira.12").validate(sectors)
        val prior = AdminPerson(id(), "Ana", "ana.oliveira.1", false, 1, emptySet(), emptyList(), emptyList())
        val kept = assertThrows<DomainError.Invalid> { IdentityChange(prior, PersonInput("Ana", temporaryPassword = "ana.oliveira.1")) }
        assertEquals(message, kept.message)
        assertEquals("ana.oliveira.12", IdentityChange(prior, PersonInput("Ana", temporaryPassword = "ana.oliveira.12")).password)
    }

    /** O setor guarda a marca e os parâmetros que o cartão da etapa mostra; o que a troca não nomeia fica, e sem mudança nada grava. */
    @Test fun aSectorChangeKeepsWhatItDoesNotNameAndCleansTheParameters() {
        val painting = PlantSector("pintura", "Pintura")
        val color = SectorParameter(ParameterKind.INFO, "Cor")
        val coats = SectorParameter(ParameterKind.NUMBER, "Demãos")
        assertEquals(null, painting.changed(SectorChange()))
        assertEquals(null, painting.changed(SectorChange(productionStep = true, parameters = emptyList())))
        assertEquals(painting.copy(productionStep = false, revision = 2), painting.changed(SectorChange(false, revision = 1)))
        val typed = listOf(color.copy(name = " Cor​ "), coats)
        val changed = checkNotNull(painting.changed(SectorChange(parameters = typed, revision = 1)))
        assertEquals(painting.copy(parameters = listOf(color, coats), revision = 2), changed)
        assertEquals(null, changed.changed(SectorChange(parameters = listOf(color, coats))))
        assertEquals(changed.copy(productionStep = false, revision = 3), changed.changed(SectorChange(false, revision = 2)))
        val full = List(20) { color.copy(name = "p$it") }
        assertEquals(20, painting.changed(SectorChange(parameters = full, revision = 1))?.parameters?.size)
        val refusal = "Use até 20 parâmetros no setor, com nomes diferentes de até 80 caracteres"
        for (bad in listOf(
            List(21) { color.copy(name = "p$it") },
            listOf(color.copy(name = " ​")),
            listOf(color.copy(name = "x".repeat(81))),
            listOf(color, SectorParameter(ParameterKind.TIME, "CÓR")),
        )) {
            assertEquals(refusal, assertThrows<DomainError.Invalid> { painting.changed(SectorChange(parameters = bad)) }.message)
        }
    }

    /** ADR 0043: a troca feita sobre outra revisão é conflito; a que nada muda, vinda de qualquer uma, é a repetição de uma aceita. */
    @Test fun aSectorChangeOverAnotherRevisionIsAConflict() {
        val painting = PlantSector("pintura", "Pintura", revision = 2)
        for (stale in listOf(1, 3, null)) {
            assertThrows<DomainError.Conflict> { painting.changed(SectorChange(productionStep = false, revision = stale)) }
            assertEquals(null, painting.changed(SectorChange(productionStep = true, revision = stale)))
        }
    }

    @Test fun aSectorIsCreatedOnceAndItsMarkChangesOnlyWhenDifferent() {
        val sectors = listOf(Sector("corte", "Corte"), Sector("vendas", "Vendas", false), Sector("p1", "Pintura"))
        val key = id()
        // Varredura V18: só o reenvio do pedido que gravou o setor, com a mesma chave, devolve o já criado (ADR 0010).
        assertFalse(SectorInput("Corte", id = key).isNewAmong(sectors, savedBy = key))
        assertTrue(SectorInput("Costura").isNewAmong(sectors, savedBy = null))
        assertTrue(SectorInput("Costura", id = key).isNewAmong(emptyList(), savedBy = null))
        for ((input, savedBy) in listOf(
            SectorInput("Corte") to null,
            SectorInput("Corte") to key,
            SectorInput("Corte", false, id()) to key,
            SectorInput("Corte", id = key) to null,
            SectorInput(" CORTE ", id = key) to id(),
            SectorInput("Pintúra", id = key) to null,
        )) {
            val taken = assertThrows<DomainError.Conflict> { input.isNewAmong(sectors, savedBy) }
            assertEquals("Já existe um setor com esse nome", taken.message)
        }
        assertEquals(null, PlantSector("corte", "Corte").changed(SectorChange(true)))
        val office = PlantSector("corte", "Corte").changed(SectorChange(false, revision = 1))
        assertEquals(PlantSector("corte", "Corte", false, revision = 2), office)
        assertDoesNotThrow { requireSectorUnused(null) }
        assertDoesNotThrow { requireSectorUnused(SectorUsage.UNUSED) }
        assertEquals(SectorUsage.UNUSED, AdminSector.of(listOf(PlantSector("corte", "Corte")), emptyMap()).single().usage)
        for (usage in listOf(SectorUsage(1, 0, 0), SectorUsage(0, 1, 0), SectorUsage(0, 0, 1))) {
            val refused = assertThrows<DomainError.Conflict> { requireSectorUnused(usage) }
            assertEquals("Setor em uso por equipes ou regras pessoais", refused.message)
        }
    }

    @Test fun anIdentityChangeKnowsWhatChangedAndKeepsTheLoginRequired() {
        val prior = AdminPerson(id(), "Ana", "ana", false, 1, emptySet(), emptyList(), emptyList(), email = "ana@x.com")
        val same = IdentityChange(prior, PersonInput(" Ana "))
        assertTrue(same.none)
        assertFalse(same.renamed)
        assertEquals(listOf(null, null, null, null), listOf(same.newLogin, same.newName, same.newEmail, same.password))
        assertEquals("ana" to "ana@x.com", same.storedLogin to same.storedEmail)
        val all = IdentityChange(prior, PersonInput(" Bia ", " bia ", temporaryPassword = "x".repeat(12), email = " "))
        assertEquals(listOf("bia", "Bia", "", "x".repeat(12)), listOf(all.newLogin, all.newName, all.newEmail, all.password))
        assertEquals("Bia", all.name)
        assertEquals("bia" to null, all.storedLogin to all.storedEmail)
        assertTrue(all.renamed)
        assertFalse(all.none)
        assertTrue(IdentityChange(prior, PersonInput("Ana", "outra")).renamed)
        assertTrue(IdentityChange(prior, PersonInput("Bea")).renamed)
        assertTrue(IdentityChange(prior, PersonInput("Ana", email = "a@b.com")).renamed)
        val reset = IdentityChange(prior, PersonInput("Ana", temporaryPassword = "y".repeat(12)))
        assertFalse(reset.renamed)
        assertFalse(reset.none)
        val blank = assertThrows<DomainError.Invalid> { IdentityChange(prior, PersonInput("Ana", " ")) }
        assertEquals("Informe o login do usuário", blank.message)
        assertEquals(null, IdentityChange(prior.copy(login = ""), PersonInput("Ana", "")).storedLogin)
    }

    @Test fun aNewPersonNeedsALoginAndAPasswordAndAProfileNameIsUnique() {
        PersonInput("Ana", "ana", temporaryPassword = "x".repeat(12)).requireCredentials()
        val message = "Informe um login e uma senha temporária entre 12 e 128 caracteres"
        val noLogin = assertThrows<DomainError.Invalid> { PersonInput("Ana", " ", temporaryPassword = "x".repeat(12)).requireCredentials() }
        assertEquals(message, noLogin.message)
        assertEquals(message, assertThrows<DomainError.Invalid> { PersonInput("Ana", "ana").requireCredentials() }.message)
        val profiles = listOf(AdminProfile(uuid(1), "Líder", "", "unit", emptySet(), 1))
        val input = ProfileInput(" líder ", scope = "unit")
        input.requireFreeName(uuid(1), profiles)
        input.requireFreeName(uuid(2), emptyList())
        val taken = assertThrows<DomainError.Conflict> { input.requireFreeName(uuid(2), profiles) }
        assertEquals("Já existe um perfil com esse nome", taken.message)
        // Dia na fábrica, A1-12: como setor e equipe, o nome não distingue acento nem espaço repetido.
        for (same in listOf("Lider", " LÍDER ", "Líder")) {
            assertThrows<DomainError.Conflict> { ProfileInput(same, scope = "unit").requireFreeName(uuid(2), profiles) }
        }
    }

    @Test fun onlyTheOwnerResetsAnAdministratorsPasswordAndALoginIsUnique() {
        val prior = AdminPerson(id(), "Ana", "ana", true, 1, emptySet(), emptyList(), emptyList())
        val reset = IdentityChange(prior, PersonInput("Ana", temporaryPassword = "x".repeat(12)))
        assertDoesNotThrow { reset.requireOwnCredentials({ true }) { error("não consulta") } }
        assertDoesNotThrow { reset.requireOwnCredentials({ false }) { false } }
        val other = assertThrows<DomainError.Conflict> { reset.requireOwnCredentials({ false }) { true } }
        assertEquals("Um administrador não redefine a senha de outro administrador", other.message)
        assertDoesNotThrow { IdentityChange(prior, PersonInput("Bia")).requireOwnCredentials({ error("não consulta") }) { true } }
        assertDoesNotThrow { requireFreeLogin(false) }
        assertEquals("Login já cadastrado", assertThrows<DomainError.Conflict> { requireFreeLogin(true) }.message)
    }

    @Test fun onlyTheOwnerChangesAnAdministratorsEmail() {
        val prior = AdminPerson(id(), "Ana", "ana", true, 1, emptySet(), emptyList(), emptyList(), email = "ana@x.com")
        for (email in listOf("outra@x.com", "")) {
            val change = IdentityChange(prior, PersonInput("Ana", email = email))
            assertDoesNotThrow { change.requireOwnCredentials({ true }) { error("não consulta") } }
            assertDoesNotThrow { change.requireOwnCredentials({ false }) { false } }
            val other = assertThrows<DomainError.Conflict> { change.requireOwnCredentials({ false }) { true } }
            assertEquals("Um administrador não altera o e-mail de outro administrador", other.message)
        }
        val same = IdentityChange(prior, PersonInput("Bia", email = "ana@x.com"))
        assertDoesNotThrow { same.requireOwnCredentials({ error("não consulta") }) { true } }
    }

    /** Auditoria de UI: o período do histórico são dias inteiros da fábrica, e a data fora da faixa vale como o limite dela. */
    @Test fun theHistoryPeriodCoversWholePlantDays() {
        val zone = { ZoneId.of("America/Sao_Paulo") }
        val day = LocalDate.parse("2026-12-22")
        assertEquals(
            AuditFilter(uuid(1), Instant.parse("2026-12-22T03:00:00Z"), Instant.parse("2026-12-23T03:00:00Z")),
            AuditFilter.of(uuid(1), day, day, zone),
        )
        assertEquals(AuditFilter(null, null, null), AuditFilter.of(null, null, null) { error("sem período, não lê o fuso") })
        val whole = AuditFilter.of(null, BusinessDate.FIRST, BusinessDate.LAST_QUERY, zone)
        assertEquals(whole, AuditFilter.of(null, LocalDate.MIN, LocalDate.MAX, zone))
        val inverted = assertThrows<DomainError.Invalid> { AuditFilter.of(null, day, day.minusDays(1), zone) }
        assertEquals("A data inicial não pode ser posterior à data final", inverted.message)
    }
}
