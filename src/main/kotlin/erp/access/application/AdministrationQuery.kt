package erp.access.application

import erp.access.domain.DirectoryView
import erp.access.domain.PermissionCatalog
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** A tela de administração de usuários numa leitura só: pessoas, equipes, setores, perfis e o catálogo de permissões. */
@Service
class AdministrationQuery(
    private val gate: AdministrationGate,
    private val accounts: AccountRepository,
    private val teams: TeamRepository,
    private val profiles: ProfileRepository,
    private val policies: PolicyRepository,
    private val authorization: AuthorizationService,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun view(actor: Actor, plant: PlantId): DirectoryView {
        val group = authorization.requireAdmin(actor, plant)
        val sectors = policies.sectors(plant)
        val people = accounts.people(group, plant).map { gate.person(plant, it, sectors) }
        val listed = teams.teams(plant).map { teams.team(plant, it) ?: notFound("Equipe não encontrada") }
        return DirectoryView(PermissionCatalog.capabilities, people, listed, sectors, PermissionCatalog.modules, profiles.profiles(plant))
    }
}
