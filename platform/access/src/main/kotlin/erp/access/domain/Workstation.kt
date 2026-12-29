package erp.access.domain

import erp.access.api.Permission
import erp.access.api.UnitModule
import erp.shared.kernel.PlantId
import erp.shared.kernel.forbidden

/** Ações da estação de trabalho: a conta gerenciada vê o que a política anuncia; a legada, as ações antigas e a administração. */
fun Authority.visibleActions(legacy: List<String>): List<String> = when {
    managed -> advertised()
    administrator -> legacy + listOf(OPERATIONS_ADMINISTRATION, Permission.ADMIN_OPEN.key)
    else -> legacy
}

/** O endereço [url] do Financeiro do cliente, só para quem o abre na fábrica inteira ou administra (ADR 0038). */
fun Authority.financeAddress(url: String?): String? = url.takeIf { scope(Permission.FINANCE_OPEN).unrestricted }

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
 * A chave a negar numa rota de unidade que devolve registros completos, ou nula quando a conta passa. A administração exige o
 * administrador; os demais módulos, abri-lo inteiro ([opensUnprojected]). Sem módulo declarado, a rota falha fechada para a
 * conta gerenciada, sem auditoria: é a marca que falta no controller, não uma negativa de acesso.
 */
fun Authority.wholeRecordsDenial(module: UnitModule?): String? = when {
    module == null -> if (managed) forbidden() else null
    module == UnitModule.ADMINISTRATION -> Permission.ADMIN_OPEN.key.takeUnless { administrator }
    else -> module.key.takeUnless { opensUnprojected(module.key) }
}

/**
 * Catálogo e fichas valem para o grupo: a tela só oferece editar e publicar a quem pode em todas as [plants] dele.
 * As unidades da conta são todas do grupo dela.
 */
fun groupWideOnly(units: List<WorkUnit>, plants: List<PlantId>): List<WorkUnit> {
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
