package erp.access.domain

import erp.access.api.PlantSector
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Login
import erp.shared.kernel.SectorParameter
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.keyed
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/**
 * Id de uma pessoa nova, gerado no servidor. A chave enviada pela tela só serve para reconhecer o reenvio dentro do mesmo
 * grupo: em outro grupo ela gera outro id, então não revela se a pessoa existe lá.
 */
fun personId(group: GroupId, requestKey: UUID): UUID = UUID.nameUUIDFromBytes("person:${group.value}:$requestKey".toByteArray())

/** Ficha de pessoa enviada pela administração. `login` nulo numa edição mantém o login atual. */
class PersonInput(
    val name: String,
    val login: String? = null,
    val administrator: Boolean = false,
    val teamIds: Set<UUID> = emptySet(),
    val rules: List<PersonRule> = emptyList(),
    val revision: Int? = null,
    val id: UUID? = null,
    val temporaryPassword: String? = null,
    val profileId: UUID? = null,
    val email: String? = null,
) {
    val trimmedName get() = Text.clean(name)
    val trimmedLogin get() = login?.trim().orEmpty()

    /** Nulo numa edição mantém o e-mail atual; vazio o apaga. */
    val trimmedEmail get() = email?.trim()

    /** Valida senha, nome, login e regras pessoais contra os setores da fábrica. */
    fun validate(sectors: Set<String>) {
        ensure(temporaryPassword == null || temporaryPassword.length in PASSWORD_MIN..PASSWORD_MAX) {
            "Use de $PASSWORD_MIN a $PASSWORD_MAX caracteres na senha temporária"
        }
        requirePasswordApartFrom(trimmedLogin, temporaryPassword)
        ensure(trimmedName.length in 1..RECORD_NAME_MAX) { "Nome inválido" }
        ensure(trimmedLogin.isEmpty() || Login.valid(trimmedLogin)) {
            "Use no login de ${Login.MIN} a ${Login.MAX} letras minúsculas sem acento, números, ponto, hífen ou sublinhado"
        }
        val email = trimmedEmail
        ensure(email.isNullOrEmpty() || email.length <= EMAIL_MAX && EMAIL.matches(email)) { "E-mail inválido" }
        validateRules(rules, sectors)
    }

    /** Uma conta nova nasce com login e senha temporária. */
    fun requireCredentials() = ensure(trimmedLogin.isNotEmpty() && temporaryPassword != null) {
        "Informe um login e uma senha temporária entre $PASSWORD_MIN e $PASSWORD_MAX caracteres"
    }
}

/**
 * O diretório recusa a senha igual ao login (política `notUsername`) sem dizer o motivo; a recusa nasce aqui, com ele. A
 * comparação ignora a caixa, como o login, que é sempre minúsculo.
 */
fun requirePasswordApartFrom(login: String, password: String?) =
    ensure(password == null || !password.equals(login, ignoreCase = true)) { "Use uma senha temporária diferente do login" }

data class AdminPerson(
    val id: UUID,
    val name: String,
    val login: String,
    val administrator: Boolean,
    val revision: Int,
    val teamIds: Set<UUID>,
    val rules: List<PersonRule>,
    val effective: List<EffectiveModule>,
    val profileId: UUID? = null,
    val email: String = "",
) {
    /** Uma criação repetida com a mesma ficha devolve a pessoa já criada, desde que ela ainda não tenha sido editada. */
    fun replays(input: PersonInput, hasPolicy: Boolean) = revision == 1 && hasPolicy && name == input.trimmedName &&
        login == input.trimmedLogin && teamIds == input.teamIds && administrator == input.administrator &&
        rules.toSet() == input.rules.toSet() && profileId == input.profileId && email == input.trimmedEmail.orEmpty()
}

private const val RECORD_NAME_MAX = 128
private const val EMAIL_MAX = 254
private val EMAIL = Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""")
private const val PASSWORD_MIN = 12
private const val PASSWORD_MAX = 128
private const val DESCRIPTION_MAX = 255

/** Alcance do perfil: a unidade inteira ou só os setores das equipes da pessoa. A chave é a gravada em `access_profile.scope`. */
enum class ProfileScope(override val key: String) : Keyed {
    UNIT("unit"),
    SECTORS("sectors"),
    ;

    override fun toString() = key

    companion object {
        fun accepts(key: String) = keyed<ProfileScope>(key) != null
    }
}

/** Perfil: permissões nomeadas e reaproveitáveis. `unit` vale na unidade inteira; `sectors`, nos setores das equipes. */
data class ProfileInput(
    val name: String,
    val description: String = "",
    val scope: String,
    val rights: Set<String> = emptySet(),
    val revision: Int? = null,
    val id: UUID? = null,
) {
    val trimmedName get() = name.trim()
    val trimmedDescription get() = description.trim()

    fun validate() {
        ensure(trimmedName.length in 1..RECORD_NAME_MAX && trimmedDescription.length <= DESCRIPTION_MAX && ProfileScope.accepts(scope)) {
            "Nome, descrição ou alcance inválido"
        }
        rights.forEach(::validatePermissionKey)
    }

    /** Dois perfis da fábrica não têm o mesmo nome, sem distinguir maiúsculas. */
    fun requireFreeName(id: UUID, profiles: List<AdminProfile>) =
        ensureNoConflict(profiles.none { it.id != id && it.name.equals(trimmedName, ignoreCase = true) }) {
            "Já existe um perfil com esse nome"
        }
}

data class AdminProfile(
    val id: UUID,
    val name: String,
    val description: String,
    val scope: String,
    val rights: Set<String>,
    val revision: Int,
    /** Quantas pessoas ativas usam o perfil. */
    val members: Int = 0,
) {
    fun replays(input: ProfileInput) = revision == 1 && name == input.trimmedName && description == input.trimmedDescription &&
        scope == input.scope && rights == input.rights
}

data class TeamInput(
    val name: String,
    val sectorId: String,
    val rights: Set<String> = emptySet(),
    val memberIds: Set<UUID> = emptySet(),
    val revision: Int? = null,
    val id: UUID? = null,
) {
    val trimmedName get() = name.trim()

    fun validate(sectors: Set<String>) {
        ensure(trimmedName.length in 1..RECORD_NAME_MAX && sectorId in sectors) { "Nome ou setor inválido" }
        rights.forEach(::validatePermissionKey)
    }

    /** O nome é único no setor sem contar caixa, acento nem espaço nas pontas; a própria equipe não conflita com ela. */
    fun requireFreeName(id: UUID, teams: List<AdminTeam>) {
        val key = Text.key(trimmedName)
        ensureNoConflict(teams.none { it.id != id && it.sectorId == sectorId && Text.key(it.name) == key }) {
            "Já existe uma equipe com esse nome nesse setor"
        }
    }
}

/** As regras que materializam o alcance legado [old]; o administrador legado não precisa de nenhuma. */
fun legacyRules(administrator: Boolean, old: Set<Pair<String, String?>>): List<PersonRule> = if (administrator) {
    emptyList()
} else {
    PermissionCatalog.keys.filterNot { it.startsWith("admin.") }.flatMap { key ->
        old.filter { it.first == PermissionCatalog.legacy(key) }.map { PersonRule(key, it.second, Decision.ALLOW) }
    }
}

/**
 * Quem entra numa equipe. Com política na fábrica ([managed]) já é conta gerenciada; sem ela, a primeira equipe a torna
 * gerenciada preservando o administrador, a revisão e as regras que a ficha legada mostrava.
 */
data class JoiningMember(val managed: Boolean, val administrator: Boolean, val revision: Int, val old: Set<Pair<String, String?>>) {
    val rules get() = legacyRules(administrator, old)
}

data class AdminTeam(
    val id: UUID,
    val name: String,
    val sectorId: String,
    val rights: Set<String>,
    val memberIds: Set<UUID>,
    val revision: Int,
) {
    /** Uma criação repetida com a mesma ficha devolve a equipe já criada, desde que ela ainda não tenha sido editada. */
    fun replays(input: TeamInput) = revision == 1 && name == input.trimmedName && sectorId == input.sectorId &&
        rights == input.rights && memberIds == input.memberIds

    /** Direitos da equipe expressos como regras do setor, para a trilha de auditoria. */
    fun asRules() = rights.map { PersonRule(it, sectorId, Decision.ALLOW) }
}

/** Linha da lista paginada de pessoas; a ficha com o acesso efetivo vem de `people/{id}`. */
data class PersonEntry(
    val id: UUID,
    val name: String,
    val login: String,
    val administrator: Boolean,
    val teamIds: Set<UUID>,
    val profileId: UUID?,
)

/** O diretório da tela; as pessoas vêm à parte, numa lista paginada. */
data class DirectoryView(
    val capabilities: List<Capability>,
    val teams: List<AdminTeam>,
    val sectors: List<PlantSector>,
    val modules: List<PermissionModule>,
    val profiles: List<AdminProfile> = emptyList(),
)

/** Linha do histórico de acessos. Negativas repetidas no mesmo minuto somam em [occurrences] até [lastAt]. */
data class AuditEntry(
    val id: Long,
    val at: java.time.Instant,
    val actorName: String?,
    val action: String,
    val target: String,
    val result: String,
    val reason: String,
    val ip: String?,
    val occurrences: Int,
    val lastAt: java.time.Instant?,
)

/**
 * Página do histórico, da mais recente para a mais antiga; [next] pede a seguinte. [names] dá o nome das pessoas que o alvo
 * ou o motivo citam pelo id, inclusive as removidas, e o dos perfis, equipes e setores já excluídos, que a tela não acha mais
 * no diretório (varredura V12).
 */
data class AuditPage(val entries: List<AuditEntry>, val next: Long?, val names: Map<String, String> = emptyMap())

private val CITED_ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** Os ids citados no alvo e no motivo das [entries]. */
fun citedIds(entries: List<AuditEntry>): Set<UUID> =
    entries.flatMap { entry -> CITED_ID.findAll(entry.target + " " + entry.reason).map { UUID.fromString(it.value) } }.toSet()

/** Os setores citados pelo código: o alvo das ações de setor e o setor da regra de acesso (`{pessoa}/stock.open/pintura`). */
fun citedSectors(entries: List<AuditEntry>): Set<String> = entries.mapNotNull { entry ->
    entry.target.substringAfterLast('/').takeIf {
        entry.action.startsWith("sector.") || (entry.action == AuditAction.ACCESS_RULE.key && it != "*")
    }
}.toSet()

/** Nome, login e revisão de uma conta na fábrica. */
data class PersonRecord(val name: String, val login: String, val revision: Int, val email: String = "")

/** Toda edição informa a revisão que a pessoa leu; uma revisão diferente indica edição concorrente. */
fun requireRevision(actual: Int, expected: Int?) {
    if (actual != expected) conflict("O cadastro foi alterado. Atualize a ficha.")
}

fun staleRecord(): Nothing = conflict("O cadastro foi alterado. Atualize a ficha.")

/**
 * Criação com id escolhido pelo cliente: a repetição da mesma ficha devolve a gravada ([existing], desta fábrica). O id em
 * uso com outro conteúdo, nesta ou em outra fábrica ([taken]), recusa como ficha alterada, sem dizer onde ele existe.
 */
fun <T : Any> replayedCreation(existing: T?, taken: Boolean, replays: (T) -> Boolean): T? {
    if (existing != null && replays(existing)) return existing
    if (taken) staleRecord()
    return null
}

/** As permissões `admin.*` só vêm do perfil Administrador, nunca de regra ou equipe. */
fun validatePermissionKey(key: String) = ensure(key in PermissionCatalog.keys && !key.startsWith("admin.")) { "Permissão inválida" }

fun validateRules(rules: List<PersonRule>, sectors: Set<String>) {
    ensure(rules.map { it.key to it.sectorId }.distinct().size == rules.size) { "Regra repetida" }
    for (rule in rules) {
        validatePermissionKey(rule.key)
        ensure(rule.sectorId == null || rule.sectorId in sectors) { "Setor inválido" }
        // Revalidação R3AN01: a regra num setor de uma permissão que só vale na unidade inteira não mudaria nada.
        ensure(rule.sectorId == null || PermissionCatalog.bySector(rule.key)) {
            PermissionCatalog.label(rule.key) + " vale só em todos os setores da unidade"
        }
    }
}

/** Mudanças de regra para auditoria: cada escopo alterado com a decisão anterior e a nova (`inherit` quando ausente). */
fun ruleChanges(before: List<PersonRule>, after: List<PersonRule>): List<Pair<String, String>> {
    val previous = before.associate { (it.key to it.sectorId) to it.decision }
    val next = after.associate { (it.key to it.sectorId) to it.decision }
    return (previous.keys + next.keys).filter { previous[it] != next[it] }.map { scope ->
        "${scope.first}/${scope.second ?: "*"}" to "${previous[scope] ?: "inherit"} → ${next[scope] ?: "inherit"}"
    }
}

/**
 * Setor novo da unidade. Com o mesmo nome da etapa do roteiro, ele reconhece os apontamentos dessa etapa. O [id] enviado é
 * só a chave de reenvio; o setor ganha o [code] tirado do nome.
 */
data class SectorInput(val name: String, val productionStep: Boolean = true, val id: UUID? = null) {
    val trimmedName get() = name.trim()

    /** Código estável: o nome sem acentos, em minúsculas e com hífens. */
    val code get() = Normalizer.normalize(trimmedName, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')

    fun validate() {
        ensure(trimmedName.length in 1..RECORD_NAME_MAX) { "Informe o nome do setor" }
        ensure(code.isNotEmpty()) { "Use letras ou números no nome do setor" }
    }

    /**
     * Varredura V18: outro setor com o mesmo código ou o mesmo nome, sem contar caixa nem acento, é conflito; só o reenvio
     * do pedido que gravou o setor ([savedBy] é a chave guardada no setor de mesmo código) devolve o já criado (ADR 0010).
     */
    fun isNewAmong(sectors: List<Sector>, savedBy: UUID?): Boolean {
        if (id != null && id == savedBy) return false
        val key = Text.key(trimmedName)
        ensureNoConflict(sectors.none { it.id == code || Text.key(it.name) == key }) { "Já existe um setor com esse nome" }
        return true
    }
}

/** Troca num setor já cadastrado: a marca de etapa da produção, a de corte a laser e os parâmetros; nulo mantém o que está. */
data class SectorChange(val productionStep: Boolean? = null, val cutting: Boolean? = null, val parameters: List<SectorParameter>? = null)

/**
 * O setor com a [change], ou nulo se nada muda. Os nomes dos parâmetros chegam limpos ([Text.clean]) e não se repetem sem
 * contar caixa e acento: são o rótulo do campo no cartão da etapa e o nome do parâmetro gravado na ficha.
 */
fun PlantSector.changed(change: SectorChange): PlantSector? {
    val named = change.parameters?.map { it.copy(name = Text.clean(it.name)) } ?: parameters
    ensure(
        named.size <= Limits.STEP_PARAMETERS && named.all { it.name.length in 1..Limits.STEP_NAME } &&
            named.distinctBy { Text.key(it.name) }.size == named.size,
    ) { "Use até ${Limits.STEP_PARAMETERS} parâmetros no setor, com nomes diferentes de até ${Limits.STEP_NAME} caracteres" }
    val next = copy(productionStep = change.productionStep ?: productionStep, cutting = change.cutting ?: cutting, parameters = named)
    return next.takeIf { it != this }
}

/** Diferença entre dois conjuntos de integrantes (contas de uma equipe ou equipes de uma conta), dos dois lados da relação. */
data class MembershipChange(val removed: Set<UUID>, val added: Set<UUID>) {
    /** Quem entrou ou saiu: a revisão de cada um avança. */
    val changed get() = removed + added

    companion object {
        fun between(before: Set<UUID>, after: Set<UUID>) = MembershipChange(before - after, after - before)
    }
}
