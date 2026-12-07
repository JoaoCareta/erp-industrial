package erp.access.domain

import erp.access.api.Permission

/** Ações da estação de trabalho: a conta gerenciada vê o que a política anuncia; a legada, as ações antigas e a administração. */
fun Authority.visibleActions(legacy: List<String>): List<String> = when {
    managed -> advertised()
    administrator -> legacy + listOf(OPERATIONS_ADMINISTRATION, Permission.ADMIN_OPEN.key)
    else -> legacy
}

/**
 * Rota sem projeção por registro: a conta gerenciada precisa abrir o módulo na fábrica inteira e ver todos os seus campos.
 * Contas legadas e administradores seguem só a ação exigida pela rota.
 */
fun Authority.opensUnprojected(module: String): Boolean {
    if (!managed || administrator) return true
    val model = PermissionCatalog.modules.find { it.id == module } ?: return false
    val grant = scope("$module.open")
    return grant.unrestricted && model.fields.all { grant.allowsField(it.key) }
}

/**
 * Catálogo e fichas valem para o grupo: a tela só oferece editar e publicar a quem pode em todas as [plants] dele.
 * As unidades da conta são todas do grupo dela.
 */
fun groupWideOnly(units: List<WorkUnit>, plants: List<String>): List<WorkUnit> {
    val peers = units.associateBy { it.id }
    return units.map { unit ->
        unit.copy(
            actions = unit.actions.filter { action ->
                action !in GROUP_WIDE_ACTIONS || plants.all { peers[it]?.actions?.contains(action) == true }
            },
        )
    }
}

private val GROUP_WIDE_ACTIONS = setOf(Permission.ENGINEERING_EDIT.key, Permission.ENGINEERING_PUBLISH.key)
