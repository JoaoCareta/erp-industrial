package erp.access.domain

import erp.plant.api.TeamSchedule
import erp.shared.kernel.ensure
import java.util.UUID

/*
 * Regras pessoais de acesso: a chave aceita, a regra por setor só para o que vale no setor, a materialização do alcance
 * legado e as mudanças que vão para a auditoria, das regras, da ficha e da equipe.
 */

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

/**
 * Dia na fábrica, A1-09: o perfil por setor e a equipe valem nos setores; a permissão que só vale na unidade inteira (criar,
 * liberar, conferir, corrigir, encerrar OS e os módulos de registro) não mudaria nada e é recusada com o nome dela.
 */
fun validateSectorRights(rights: Collection<String>) {
    for (key in rights) {
        ensure(PermissionCatalog.bySector(key)) { PermissionCatalog.label(key) + " vale só em todos os setores da unidade" }
    }
}

/**
 * No perfil e na equipe, cada ação e cada campo de um módulo vêm com o que exigem ([PermissionOption.requires]): a consulta
 * do módulo (dia na fábrica, R1-02) e, nas ações que gravam registros completos, os campos do módulo (terceiro dia, T1-06).
 * Sem isso a ação ou o campo prometido não vale para ninguém.
 */
fun validateRequirements(rights: Collection<String>) {
    for (key in rights) {
        val refusal = PermissionCatalog.unmet(key) { it in rights }
        ensure(refusal == null) { refusal.orEmpty() }
    }
}

/**
 * Terceiro dia, T1-01: na ficha da pessoa, as exigências do perfil ([validateRequirements]) valem no alcance de cada regra
 * (a unidade inteira ou um setor): a regra não deixa uma ação ou um campo valendo sem o que ele exige. [inherited] diz o
 * que vale no alcance sem regra pessoal ([inheritedRight]); o que já faltava com as regras de antes ([prior]), como um
 * perfil antigo ou a ficha legada materializada, não é desta gravação e não a impede.
 */
fun validateRuleRequirements(rules: List<PersonRule>, prior: List<PersonRule>, inherited: (String, String?) -> Boolean) {
    for (sector in rules.map { it.sectorId }.distinct()) {
        val before = unmetIn(prior, sector, inherited)
        val refusal = unmetIn(rules, sector, inherited).firstOrNull { it !in before }
        ensure(refusal == null) { refusal.orEmpty() }
    }
}

/** As recusas do que vale no [sector] sem o que exige; num setor, só o que vale num setor, como a tela o mostra. */
private fun unmetIn(rules: List<PersonRule>, sector: String?, inherited: (String, String?) -> Boolean): List<String> {
    fun granted(key: String): Boolean {
        val rule = rules.find { it.key == key && it.sectorId == sector } ?: rules.find { it.key == key && it.sectorId == null }
        return rule?.let { it.decision == Decision.ALLOW } ?: inherited(key, sector)
    }
    return PermissionCatalog.keys.filter { (sector == null || PermissionCatalog.bySector(it)) && granted(it) }
        .mapNotNull { PermissionCatalog.unmet(it, ::granted) }
}

/**
 * O que vale para a pessoa sem regra pessoal, como a [Authority] decide: o perfil da unidade inteira em qualquer alcance;
 * num setor, também as equipes dela nesse setor e, com equipe nele, o perfil por setor.
 */
fun inheritedRight(profile: AdminProfile?, teams: List<AdminTeam>): (String, String?) -> Boolean = { key, sector ->
    val rights = profile?.rights.orEmpty()
    profile?.scope == ProfileScope.UNIT.key && key in rights ||
        teams.any { it.sectorId == sector && (key in it.rights || key in rights) }
}

/** Mudanças de regra para auditoria: cada escopo alterado com a decisão anterior e a nova (`inherit` quando ausente). */
fun ruleChanges(before: List<PersonRule>, after: List<PersonRule>): List<Pair<String, String>> {
    val previous = before.associate { (it.key to it.sectorId) to it.decision }
    val next = after.associate { (it.key to it.sectorId) to it.decision }
    return (previous.keys + next.keys).filter { previous[it] != next[it] }.map { scope ->
        "${scope.first}/${scope.second ?: "*"}" to "${previous[scope] ?: "inherit"} → ${next[scope] ?: "inherit"}"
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
 * O que a edição muda na ficha, para "Alterou usuário" no histórico (dia na fábrica, A1-20): `chave=antes → depois;...`,
 * só o que mudou, na ordem nome, login, e-mail, equipes, perfil e administrador. O `%` e o `;` do texto vêm codificados,
 * como o `/` do alvo; equipes e perfil vão pelo id (`-` sem perfil), e a tela põe os nomes. Login em branco e e-mail nulo
 * mantêm os atuais. Vazio quando a ficha não mudou (só as regras, que têm linhas próprias).
 */
fun personChanges(prior: AdminPerson, input: PersonInput): String = changes(
    Triple("name", prior.name, input.trimmedName),
    Triple("login", prior.login, input.trimmedLogin.ifEmpty { prior.login }),
    Triple("email", prior.email, input.trimmedEmail ?: prior.email),
    Triple("teams", ids(prior.teamIds), ids(input.teamIds)),
    Triple("profile", prior.profileId?.toString() ?: "-", input.profileId?.toString() ?: "-"),
    Triple("administrator", prior.administrator.toString(), input.administrator.toString()),
)

/**
 * O que a edição muda na equipe, para "Alterou equipe" (dia na fábrica, R1-10): nome, setor, integrantes e horário, só o que
 * mudou, como em [personChanges]; o setor vai pelo código e os integrantes pelo id. Vazio na criação ([prior] nulo).
 */
fun teamChanges(prior: AdminTeam?, input: TeamInput): String = prior?.let {
    changes(
        Triple("name", it.name, input.trimmedName),
        Triple("sector", it.sectorId, input.sectorId),
        Triple("members", ids(it.memberIds), ids(input.memberIds)),
        Triple("schedule", scheduleText(it.schedule), scheduleText(input.schedule ?: it.schedule)),
    )
}.orEmpty()

/** O horário na trilha de auditoria; o Histórico de acessos o escreve por extenso. */
private fun scheduleText(schedule: TeamSchedule?): String {
    val shifts = schedule?.shifts.orEmpty().joinToString(",") {
        "${it.days.sorted().joinToString("")} ${it.start} ${it.end} ${it.breakMinutes}" + it.breakStart?.let { at -> " $at" }.orEmpty()
    }
    return schedule?.let { "${it.since}|${it.stations}|$shifts" }.orEmpty()
}

private fun ids(ids: Set<UUID>) = ids.sorted().joinToString(",")

private fun changes(vararg fields: Triple<String, String, String>) = fields.filter { it.second != it.third }
    .joinToString(";") { (key, before, after) -> "$key=${fieldText(before)} → ${fieldText(after)}" }

private fun fieldText(text: String) = text.replace("%", "%25").replace(";", "%3B")
