package erp.access.domain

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
 * Dia na fábrica, R1-02: no perfil e na equipe, cada ação e cada campo de um módulo vêm com a consulta dele (`<módulo>.open`).
 * Sem ela o módulo não abre, e a ação ou o campo prometido não vale para ninguém.
 */
fun validateConsultations(rights: Collection<String>) {
    for (key in rights) {
        val module = PermissionCatalog.consultedBy(key) ?: continue
        val consult = module.actions.first()
        ensure(consult.key.key in rights) { "Marque ${consult.label} em ${module.name} para ${PermissionCatalog.label(key)}" }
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
 * O que a edição muda na equipe, para "Alterou equipe" (dia na fábrica, R1-10): nome, setor e integrantes, só o que mudou,
 * como em [personChanges]; o setor vai pelo código e os integrantes pelo id. Vazio na criação ([prior] nulo).
 */
fun teamChanges(prior: AdminTeam?, input: TeamInput): String = prior?.let {
    changes(
        Triple("name", it.name, input.trimmedName),
        Triple("sector", it.sectorId, input.sectorId),
        Triple("members", ids(it.memberIds), ids(input.memberIds)),
    )
}.orEmpty()

private fun ids(ids: Set<UUID>) = ids.sorted().joinToString(",")

private fun changes(vararg fields: Triple<String, String, String>) = fields.filter { it.second != it.third }
    .joinToString(";") { (key, before, after) -> "$key=${fieldText(before)} → ${fieldText(after)}" }

private fun fieldText(text: String) = text.replace("%", "%25").replace(";", "%3B")
