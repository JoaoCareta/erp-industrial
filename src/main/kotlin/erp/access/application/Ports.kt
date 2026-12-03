package erp.access.application

import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.AuditEntry
import erp.access.domain.Authority
import erp.access.domain.GrantPage
import erp.access.domain.OperationalGrantDecision
import erp.access.domain.PersonEntry
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.PlantUnit
import erp.access.domain.ProfileInput
import erp.access.domain.Sector
import erp.access.domain.TeamMember
import erp.access.domain.TenantLogin
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import java.util.UUID

/** Realm do cliente que emite os tokens de um emissor, com o cliente de serviço do diretório nele. */
data class TenantRealm(val group: GroupId, val realm: String, val directoryClient: String)

interface TenantRepository {
    /** Realm do cliente ativo do emissor, ou nulo para emissor desconhecido ou cliente suspenso. */
    fun realm(issuer: String): TenantRealm?

    /**
     * Login do cliente ativo do endereço. Numa instalação com um cliente só, qualquer endereço leva a ele: não há
     * outro a revelar, e um proxy que reescreva o endereço não derruba o login.
     */
    fun login(host: String): TenantLogin?
}

/** Políticas de acesso por fábrica: contas, setores, regras pessoais, equipes e ações legadas. */
interface PolicyRepository {
    /** Conta ativa do emissor e do assunto do token. */
    fun account(actor: Actor): UUID?

    fun accountName(account: UUID): String

    /** A conta ativa participa da fábrica por papel legado, escala de equipe legada ou política gerenciada. */
    fun present(account: UUID, plant: PlantId): Boolean

    fun sectors(plant: PlantId): List<Sector>

    /** Autoridade da conta ativa na fábrica do seu grupo, ou nulo fora dele. */
    fun load(account: UUID, plant: PlantId, knownSectors: List<Sector>? = null): Authority?

    /** Equipes (com setor, revisão e direitos) da conta gerenciada, ou setores da escala legada, em ordem estável. */
    fun memberships(plant: PlantId, authority: Authority): List<Any?>

    /** Fábricas em que a conta participa. */
    fun plantsOf(account: UUID): List<PlantId>
}

interface AccountReader {
    /** Fábricas do grupo da conta em que ela tem papel legado ou política gerenciada. */
    fun units(account: UUID): List<PlantUnit>

    /** Ações legadas anunciadas à interface, sem as administrativas. */
    fun legacyActions(account: UUID, plant: PlantId): List<String>

    fun team(plant: PlantId, sector: String): List<TeamMember>

    fun timeZone(plant: PlantId): String?

    fun plantActions(actor: Actor, plant: PlantId): List<String>

    fun plants(group: GroupId): List<PlantId>
}

interface OperationalGrantRepository {
    fun catalog(): List<String>

    /** Conta legada da fábrica, sem política gerenciada, que não é administradora nem o próprio solicitante. */
    fun isEligibleTarget(plant: PlantId, account: UUID, requester: Actor): Boolean

    fun lockPlant(plant: PlantId)

    fun decision(plant: PlantId, requestId: UUID): OperationalGrantDecision?

    fun save(group: GroupId, plant: PlantId, decision: OperationalGrantDecision)

    fun page(plant: PlantId): GrantPage
}

/** Contas do grupo: cadastro, login e o bloqueio que serializa as escritas da administração. */
interface AccountRepository {
    /** Bloqueia o grupo dono da fábrica; todo escritor do grupo passa por aqui. Nulo quando a fábrica não existe. */
    fun lockGroup(plant: PlantId): GroupId?

    /** Pessoas ativas do grupo com acesso à fábrica, por nome; [search] acha nome ou login. */
    fun page(group: GroupId, plant: PlantId, search: String?, cursor: String?): Page<PersonEntry>

    fun person(plant: PlantId, account: UUID): PersonRecord?

    fun accountExists(account: UUID): Boolean

    fun loginTaken(issuer: String, login: String, account: UUID): Boolean

    fun identity(account: UUID): Actor

    fun createAccount(account: UUID, group: GroupId, identity: Actor, name: String, login: String, email: String?)

    fun renameAccount(account: UUID, name: String, login: String?, email: String?)

    /** Desativa a conta em todas as fábricas, avançando a revisão das equipes de que participava. */
    fun removeAccount(account: UUID)
}

/** Política gerenciada da pessoa na fábrica: administrador, revisão, regras pessoais, equipes e perfil. */
interface PersonPolicyRepository {
    fun personTeams(plant: PlantId, account: UUID): Set<UUID>

    fun personProfile(plant: PlantId, account: UUID): UUID?

    fun setProfile(plant: PlantId, account: UUID, profile: UUID?)

    fun hasPolicy(plant: PlantId, account: UUID): Boolean

    /** Cria a política; sem [revision], começa na revisão inicial. */
    fun createPolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int? = null)

    fun savePolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int)

    fun advancePolicy(plant: PlantId, account: UUID)

    fun advanceOtherPolicies(account: UUID, plant: PlantId)

    fun replaceRules(plant: PlantId, account: UUID, rules: List<PersonRule>)
}

/** Equipes da fábrica, seus direitos e integrantes. */
interface TeamRepository {
    fun teams(plant: PlantId): List<UUID>

    fun team(plant: PlantId, id: UUID): AdminTeam?

    fun addMember(plant: PlantId, team: UUID, account: UUID)

    fun removeMember(plant: PlantId, team: UUID, account: UUID)

    fun advanceTeam(plant: PlantId, team: UUID)

    fun createTeam(plant: PlantId, id: UUID, sector: String, name: String)

    fun updateTeam(plant: PlantId, id: UUID, sector: String, name: String)

    fun replaceRights(team: UUID, rights: Set<String>)

    /** Remove a equipe, avançando a revisão da política dos seus integrantes. */
    fun removeTeam(plant: PlantId, id: UUID)

    fun createSector(plant: PlantId, id: String, name: String)

    /** Equipes, regras pessoais e vínculos antigos que ainda apontam para o setor. */
    fun sectorInUse(plant: PlantId, id: String): Boolean

    fun removeSector(plant: PlantId, id: String)
}

/** Perfis de acesso da fábrica e seus direitos. */
interface ProfileRepository {
    fun profiles(plant: PlantId): List<AdminProfile>

    fun profile(plant: PlantId, id: UUID): AdminProfile?

    fun createProfile(plant: PlantId, input: ProfileInput, id: UUID)

    /** Grava nome, descrição, alcance e direitos e avança a revisão do perfil e de quem o usa. */
    fun updateProfile(plant: PlantId, input: ProfileInput, id: UUID)

    /** Tira o perfil de quem o usa, avançando a revisão dessas pessoas, e o exclui. */
    fun removeProfile(plant: PlantId, id: UUID)
}

/**
 * Provedor de identidade que guarda logins e senhas. Falhas: recusa do cadastro (inválido), login em uso (conflito)
 * e provedor indisponível ou não configurado.
 */
interface DirectoryIdentity {
    /** Cria o login com senha temporária e devolve o assunto do token. Uma criação repetida só retoma o usuário correlacionado à conta. */
    fun provision(issuer: String, accountId: UUID, login: String, name: String, temporaryPassword: String, email: String? = null): String

    /** Campos nulos ficam como estão; `email` vazio apaga o e-mail. */
    fun update(issuer: String, subject: String, login: String?, name: String?, temporaryPassword: String? = null, email: String? = null)

    fun disable(issuer: String, subject: String)
}

/** Trilha de auditoria. As negativas passam por [DenialAudit], que as grava em transação própria. */
interface AuditLog {
    /** O alvo começa pela fábrica quando há uma; o registro completa emissor, nome, grupo, fábrica e IP. */
    fun record(actor: Actor, action: String, target: String, result: String, reason: String)

    /** Negativas iguais (mesma pessoa, ação e alvo) dentro de um minuto somam num contador em vez de criar linhas (P4.8). */
    fun denied(actor: Actor, action: String, target: String, reason: String)

    /** Linhas da fábrica e as do grupo sem fábrica (como o login), anteriores ao id [before], da mais recente para a mais antiga. */
    fun history(group: GroupId, plant: PlantId, before: Long?, limit: Int): List<AuditEntry>
}
