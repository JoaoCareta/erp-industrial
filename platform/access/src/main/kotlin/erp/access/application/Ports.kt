package erp.access.application

import erp.access.api.PlantSector
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.AuditEntry
import erp.access.domain.AuditFilter
import erp.access.domain.Authority
import erp.access.domain.JoiningMember
import erp.access.domain.PersonEntry
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.PlantUnit
import erp.access.domain.ProfileInput
import erp.access.domain.RevisionFacts
import erp.access.domain.Sector
import erp.access.domain.SectorSchedule
import erp.access.domain.SectorUsage
import erp.access.domain.TeamMember
import erp.access.domain.TenantAddress
import erp.access.domain.TenantRealm
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import java.time.LocalDate
import java.util.UUID

interface TenantRepository {
    /** Realm do cliente ativo do emissor, ou nulo para emissor desconhecido ou cliente suspenso. */
    fun realm(issuer: String): TenantRealm?

    /** Endereços dos clientes ativos; a escolha fica em [erp.access.domain.TenantLogins]. */
    fun addresses(): List<TenantAddress>

    /** Clientes da instalação, inclusive os suspensos. */
    fun count(): Int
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

    /** Como [load], para várias fábricas de uma vez; a fábrica fora do grupo da conta fica de fora. */
    fun authorities(account: UUID, plants: Collection<PlantId>): Map<PlantId, Authority>

    /** Equipes (com setor, revisão e direitos) da conta gerenciada, ou setores da escala legada, em ordem estável, por fábrica. */
    fun memberships(authorities: Map<PlantId, Authority>): Map<PlantId, RevisionFacts>

    /** Fábricas em que a conta participa. */
    fun plantsOf(account: UUID): List<PlantId>

    /** As contas ativas que administram cada uma das [plants], geridas ou legadas; a fábrica sem nenhuma não está no mapa. */
    fun administrators(plants: Collection<PlantId>): Map<PlantId, Set<UUID>>
}

interface AccountReader {
    /** Fábricas do grupo da conta em que ela tem papel legado ou política gerenciada. */
    fun units(account: UUID): List<PlantUnit>

    /** Ações legadas anunciadas à interface, sem as administrativas, em cada uma das [plants]. */
    fun legacyActions(account: UUID, plants: Collection<PlantId>): Map<PlantId, List<String>>

    fun team(plant: PlantId, sector: String): List<TeamMember>

    fun timeZone(plant: PlantId): String?

    fun plantActions(actor: Actor, plant: PlantId): List<String>

    fun plants(group: GroupId): List<PlantId>
}

/** Trava da fábrica para os comandos dos outros contextos ([erp.access.api.PlantLock]): a linha de `plant_lock`, criada no 1º uso. */
fun interface PlantLockRepository {
    fun lockPlant(plant: PlantId)
}

/** Contas do grupo: cadastro, login e o bloqueio que serializa as escritas da administração. */
interface AccountRepository {
    /** Bloqueia o grupo dono da fábrica; cada escritor do grupo passa por aqui. Nulo quando a fábrica não existe. */
    fun lockGroup(plant: PlantId): GroupId?

    /** Pessoas ativas do grupo com acesso à fábrica, por nome; [search] acha nome ou login. */
    fun page(group: GroupId, plant: PlantId, search: String?, cursor: String?): Page<PersonEntry>

    fun person(plant: PlantId, account: UUID): PersonRecord?

    /** O nome de cada conta do grupo entre os [ids], inclusive a removida; o id que não é de conta fica de fora. */
    fun names(group: GroupId, ids: Set<UUID>): Map<UUID, Shown.Account>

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

    /** Os integrantes [accounts] que estão na fábrica, numa leitura em lote; quem falta não está no mapa. */
    fun joining(plant: PlantId, accounts: Collection<UUID>): Map<UUID, JoiningMember>

    /** Cria a política; sem [revision], começa na revisão inicial. */
    fun createPolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int? = null)

    fun savePolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int)

    fun advancePolicy(plant: PlantId, account: UUID)

    fun advanceOtherPolicies(account: UUID, plant: PlantId)

    fun replaceRules(plant: PlantId, account: UUID, rules: List<PersonRule>)
}

/** Equipes da fábrica, seus direitos e integrantes. */
interface TeamRepository {
    /** As equipes da fábrica por nome, com direitos e integrantes, em leitura de tamanho fixo. */
    fun teams(plant: PlantId): List<AdminTeam>

    fun team(plant: PlantId, id: UUID): AdminTeam?

    /** Se o id já é de uma equipe, em qualquer fábrica. */
    fun idTaken(id: UUID): Boolean

    fun addMember(plant: PlantId, team: UUID, account: UUID)

    fun removeMember(plant: PlantId, team: UUID, account: UUID)

    fun advanceTeam(plant: PlantId, team: UUID)

    fun createTeam(plant: PlantId, id: UUID, sector: String, name: String)

    fun updateTeam(plant: PlantId, id: UUID, sector: String, name: String)

    fun replaceRights(team: UUID, rights: Set<String>)

    /** Remove a equipe, avançando a revisão da política dos seus integrantes. */
    fun removeTeam(plant: PlantId, id: UUID)

    /** Grava o setor com a chave do pedido que o criou, para o reenvio dele devolver o setor (ADR 0010). */
    fun createSector(plant: PlantId, sector: Sector, key: UUID?)

    /** A chave do pedido que criou o setor; nula no setor antigo ou criado sem chave. */
    fun sectorKey(plant: PlantId, id: String): UUID?

    /** Grava as marcas, os parâmetros e a revisão do setor. */
    fun updateSector(plant: PlantId, sector: PlantSector)

    /** O uso de cada setor que equipes, regras pessoais ou vínculos antigos ainda apontam, numa consulta só. */
    fun sectorUsage(plant: PlantId): Map<String, SectorUsage>

    fun removeSector(plant: PlantId, id: String)
}

/** Os horários de trabalho das equipes, com vigência; os da equipe excluída ficam. */
interface TeamScheduleRepository {
    /** Os horários de todas as equipes da fábrica que começaram até [until]. */
    fun startedUntil(plant: PlantId, until: LocalDate): List<SectorSchedule>

    /** Grava os horários de uma equipe, em ordem de data, no lugar dos que começavam no dia do primeiro ou depois. */
    fun replace(plant: PlantId, schedules: List<SectorSchedule>)
}

/** Perfis de acesso da fábrica e seus direitos. */
interface ProfileRepository {
    fun profiles(plant: PlantId): List<AdminProfile>

    fun profile(plant: PlantId, id: UUID): AdminProfile?

    /** Se o id já é de um perfil, em qualquer fábrica. */
    fun idTaken(id: UUID): Boolean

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

    /**
     * Linhas da fábrica e as do grupo sem fábrica (como o login) que atendem ao [filter], anteriores ao id [before], da mais
     * recente para a mais antiga.
     */
    fun history(group: GroupId, plant: PlantId, filter: AuditFilter, before: Long?, limit: Int): List<AuditEntry>

    /**
     * O nome dos perfis e equipes excluídos entre [ids] (o arquivo em `removed_record`) e dos setores excluídos entre
     * [sectors] (o nome com que o histórico registrou a criação); o que ainda existe a tela nomeia pelo diretório.
     */
    fun removedNames(plant: PlantId, ids: Set<UUID>, sectors: Set<String>): Map<String, String>
}
