package erp.access

data class PermissionOption(val key: String, val label: String)
data class PermissionModule(val id: String, val name: String, val actions: List<PermissionOption>, val fields: List<PermissionOption>)
data class PersonRule(val key: String, val sectorId: String? = null, val decision: String)
data class EffectiveModule(val moduleId: String, val access: String, val scope: String)

internal object PermissionCatalog {
    private val fieldNames = mapOf("costs" to "Custos de produção e materiais", "prices" to "Preços e valores comerciais",
        "margin" to "Margens e comissões", "people" to "Nomes dos responsáveis", "management" to "Valores de gestão")
    private fun module(id: String, name: String, fields: String, vararg actions: Pair<String,String>) = PermissionModule(
        id,name,actions.map { PermissionOption("$id.${it.first}",it.second) },
        fields.split(' ').filter { it.isNotEmpty() }.map { PermissionOption("$id.data.$it",fieldNames.getValue(it)) })
    val modules = listOf(
        module("orders","Ordens de produção","costs people","open" to "Consultar","create" to "Criar OS","release" to "Liberar OS",
            "report" to "Apontar produção","receive" to "Conferir kits","correct" to "Corrigir conferência","close" to "Encerrar OS"),
        module("board","Kanban","costs prices margin people","open" to "Consultar","report" to "Apontar produção"),
        module("costs","Custos e preços","costs prices margin","open" to "Consultar","simulate" to "Simular custos e preços","write" to "Editar canais, taxas e preços"),
        module("team","Equipe","people","open" to "Consultar integrantes"),
        module("dashboard","Painel do turno","management costs prices people","open" to "Consultar painel"),
        module("planning","Planejamento","people","open" to "Consultar","write" to "Movimentar peças"),
        module("outsourcing","Terceiros","costs prices people","open" to "Consultar remessas","write" to "Movimentar remessas"),
        module("purchases","Compras","prices people","open" to "Consultar","write" to "Registrar compras"),
        module("sales","Vendas","prices margin people","open" to "Consultar","write" to "Registrar vendas"),
        module("engineering","Engenharia","people","open" to "Consultar","edit" to "Editar fichas e cadastros","publish" to "Publicar ficha e roteiro"),
        module("stock","Estoque","costs people","open" to "Consultar","write" to "Lançar estoque"),
        module("admin","Permissões","","open" to "Administrar usuários","teams" to "Administrar equipes","grants" to "Conceder e revogar acessos",
            "delegate" to "Conceder o perfil Administrador"))
    val keys = modules.flatMap { it.actions + it.fields }.map { it.key }.toSet()
    val capabilities = listOf("people.write","people.delete","people.preview","people.delegate","teams.write","teams.delete")
    fun canonical(key: String): String = when {
        key in keys -> key
        key == "access.operations" -> "admin.open"
        key == "dashboard.management" -> "dashboard.data.management"
        key.startsWith("production.") -> "orders." + key.substringAfter('.').let { if(it=="read") "open" else it }
        key.endsWith(".read") -> key.substringBeforeLast('.') + ".open"
        else -> key
    }
    fun legacy(key: String): String {
        val module = key.substringBefore('.')
        val action = key.substringAfter('.')
        return when {
            module == "admin" -> "access.operations"
            key == "dashboard.data.management" -> "dashboard.management"
            action == "data.costs" || module=="board" && action in setOf("data.prices","data.margin") -> "costs.read"
            action.startsWith("data.") -> legacy("$module.open")
            module in setOf("board","orders") -> "production." + if(action=="open") "read" else action
            key == "costs.simulate" -> "costs.read"
            action == "open" -> "$module.read"
            else -> key
        }
    }
}
