package erp.access.application

import erp.access.api.PlantSectors
import erp.access.domain.AdminPerson
import erp.access.domain.AuditPage
import erp.access.domain.DirectoryView
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonEntry
import erp.access.domain.citedIds
import erp.access.domain.citedSectors
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import erp.shared.kernel.Shown
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** A tela de administração de usuários: equipes, setores, perfis e o catálogo numa leitura; as pessoas, paginadas. */
@Service
class AdministrationQuery(
    private val gate: AdministrationGate,
    private val accounts: AccountRepository,
    private val teams: TeamRepository,
    private val profiles: ProfileRepository,
    private val authorization: AuthorizationService,
    private val audit: AuditLog,
    private val sectors: PlantSectors,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun view(actor: Actor, plant: PlantId): DirectoryView {
        authorization.requireAdmin(actor, plant)
        return DirectoryView(
            PermissionCatalog.capabilities,
            teams.teams(plant),
            sectors.sectors(plant),
            PermissionCatalog.modules,
            profiles.profiles(plant),
        )
    }

    /** Página de pessoas (auditoria P5.1): até 100 por vez, com busca por nome ou login. */
    @Transactional(readOnly = true)
    fun people(actor: Actor, plant: PlantId, search: String?, cursor: String?): Page<PersonEntry> =
        accounts.page(authorization.requireAdmin(actor, plant), plant, Search.of(search), cursor)

    /** Ficha de uma pessoa da fábrica, com o resumo do acesso efetivo calculado pelo servidor. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun person(actor: Actor, plant: PlantId, id: java.util.UUID): AdminPerson {
        authorization.requireAdmin(actor, plant)
        return gate.person(plant, id)
    }

    /** Histórico de acessos e operações da fábrica (auditoria P4.7), só para o administrador. */
    @Transactional(readOnly = true)
    fun history(actor: Actor, plant: PlantId, before: Long?): AuditPage {
        val group = authorization.requireAdmin(actor, plant)
        val rows = audit.history(group, plant, before, HISTORY_PAGE + 1)
        val entries = rows.take(HISTORY_PAGE)
        val next = if (rows.size > HISTORY_PAGE) rows[HISTORY_PAGE - 1].id else null
        val ids = citedIds(entries)
        val people = accounts.names(group, ids).mapKeys { it.key.toString() }
        val removed = audit.removedNames(plant, ids, citedSectors(entries)).mapValues { Shown.Plain(it.value) }
        return AuditPage(entries, next, removed + people)
    }
}

private const val HISTORY_PAGE = 50
