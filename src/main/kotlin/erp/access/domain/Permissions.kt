package erp.access.domain

import erp.access.api.RecordScope
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantId
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

data class PermissionOption(val key: String, val label: String)

data class PermissionModule(val id: String, val name: String, val actions: List<PermissionOption>, val fields: List<PermissionOption>)

/** Regra pessoal: permite ou nega uma permissão na fábrica inteira (`sectorId` nulo) ou num setor. */
data class PersonRule(val key: String, val sectorId: String? = null, val decision: Decision)

enum class Decision(override val key: String) : Keyed {
    ALLOW("allow"),
    DENY("deny"),
    ;

    override fun toString() = key
}

/** Resumo de um módulo para a ficha da pessoa: ações liberadas e onde valem. */
data class EffectiveModule(val moduleId: String, val access: String, val scope: String)

/**
 * Catálogo de permissões da administração de usuários. Cada módulo tem ações (`<módulo>.<ação>`) e campos protegidos
 * (`<módulo>.data.<campo>`). As ações antigas (`production.read`, `costs.read`...) são traduzidas por [canonical] e [legacy].
 */
object PermissionCatalog {
    private val fieldNames = mapOf(
        "costs" to "Custos de produção e materiais",
        "prices" to "Preços e valores comerciais",
        "margin" to "Margens e comissões",
        "people" to "Nomes dos responsáveis",
        "management" to "Valores de gestão",
    )

    private fun module(id: String, name: String, fields: String, vararg actions: Pair<String, String>) = PermissionModule(
        id,
        name,
        actions.map { PermissionOption("$id.${it.first}", it.second) },
        fields.split(' ').filter { it.isNotEmpty() }.map { PermissionOption("$id.data.$it", fieldNames.getValue(it)) },
    )

    val modules = listOf(
        module(
            "orders", "Ordens de produção", "costs people", "open" to "Consultar", "create" to "Criar OS", "release" to "Liberar OS",
            "report" to "Apontar produção", "receive" to "Conferir kits", "correct" to "Corrigir conferência", "close" to "Encerrar OS",
        ),
        module("board", "Kanban", "costs prices margin people", "open" to "Consultar", "report" to "Apontar produção"),
        module(
            "costs",
            "Custos e preços",
            "costs prices margin",
            "open" to "Consultar",
            "simulate" to "Simular custos e preços",
            "write" to "Editar canais, taxas e preços",
        ),
        module("team", "Equipe", "people", "open" to "Consultar integrantes"),
        module("dashboard", "Painel do turno", "management costs prices people", "open" to "Consultar painel"),
        module("planning", "Planejamento", "people", "open" to "Consultar", "write" to "Movimentar peças"),
        module("outsourcing", "Terceiros", "costs prices people", "open" to "Consultar remessas", "write" to "Movimentar remessas"),
        module("purchases", "Compras", "prices people", "open" to "Consultar", "write" to "Registrar compras"),
        module("sales", "Vendas", "prices margin people", "open" to "Consultar", "write" to "Registrar vendas"),
        module(
            "engineering",
            "Engenharia",
            "people",
            "open" to "Consultar",
            "edit" to "Editar fichas e cadastros",
            "publish" to "Publicar ficha e roteiro",
        ),
        module("stock", "Estoque", "costs people", "open" to "Consultar", "write" to "Lançar estoque"),
        module(
            "admin",
            "Permissões",
            "",
            "open" to "Administrar usuários",
            "teams" to "Administrar equipes",
            "grants" to "Conceder e revogar acessos",
            "delegate" to "Conceder o perfil Administrador",
        ),
    )

    val keys = modules.flatMap { it.actions + it.fields }.map { it.key }.toSet()

    /** Operações que a tela de administração oferece a quem a abre (todas exigem administrador na fábrica). */
    val capabilities =
        listOf(
            "people.write",
            "people.delete",
            "people.preview",
            "people.delegate",
            "teams.write",
            "teams.delete",
            "profiles.write",
            "profiles.delete",
            "sectors.write",
        )

    /** Chave do catálogo para uma ação antiga ou nova. */
    fun canonical(key: String): String = when {
        key in keys -> key
        key == "access.operations" -> "admin.open"
        key == "dashboard.management" -> "dashboard.data.management"
        key.startsWith("production.") -> "orders." + key.substringAfter('.').let { if (it == "read") "open" else it }
        key.endsWith(".read") -> key.substringBeforeLast('.') + ".open"
        else -> key
    }

    /** Ação antiga (tabela `effective_action`) que concede a chave a uma conta ainda não gerenciada. */
    fun legacy(key: String): String {
        val module = key.substringBefore('.')
        val action = key.substringAfter('.')
        return when {
            module == "admin" -> "access.operations"
            key == "dashboard.data.management" -> "dashboard.management"
            action == "data.costs" || module == "board" && action in setOf("data.prices", "data.margin") -> "costs.read"
            action.startsWith("data.") -> legacy("$module.open")
            module in setOf("board", "orders") -> "production." + if (action == "open") "read" else action
            key == "costs.simulate" -> "costs.read"
            action == "open" -> "$module.read"
            else -> key
        }
    }
}

/** Módulos cujos comandos devolvem registros completos e por isso exigem todos os campos do módulo. */
private val FULL_RECORD_MODULES = setOf("sales", "purchases", "stock", "outsourcing", "costs")

/**
 * Autoridade de uma conta numa fábrica.
 * - Administrador alcança tudo, inclusive `admin.*`; ninguém mais alcança `admin.*` por regra.
 * - Conta gerenciada (com política): a regra pessoal do setor vence a da fábrica inteira, que vence os direitos herdados
 *   das equipes e do perfil. [inherited] traz os pares (chave, setor) das equipes e do perfil setorial; [unitWide], as
 *   chaves do perfil que vale na unidade inteira. Qualquer chave do módulo também exige `<módulo>.open` no mesmo setor.
 * - Conta legada: segue as ações antigas, na fábrica inteira ou no setor.
 */
data class Authority(
    val accountId: UUID,
    val group: GroupId,
    val managed: Boolean,
    val administrator: Boolean,
    val sectors: List<Sector>,
    val personal: List<PersonRule>,
    val inherited: Set<Pair<String, String>>,
    val old: Set<Pair<String, String?>>,
    val unitWide: Set<String> = emptySet(),
) {
    private fun base(key: String, sector: String?): Boolean {
        if (administrator) return true
        if (key.startsWith("admin.")) return false
        if (!managed) {
            val action = PermissionCatalog.legacy(key)
            return action to null in old || action to sector in old
        }
        val local = personal.find { it.key == key && it.sectorId == sector }
        val all = personal.find { it.key == key && it.sectorId == null }
        return (local ?: all)?.let { it.decision == Decision.ALLOW } ?: (key in unitWide || sector != null && key to sector in inherited)
    }

    private fun permitted(key: String, sector: String?): Boolean {
        val open = key.substringBefore('.') + ".open"
        return base(key, sector) && (!managed || key == open || base(open, sector))
    }

    private fun everywhere(key: String) = permitted(key, null) && sectors.all { permitted(key, it.id) }

    fun scope(action: String): RecordScope {
        val key = PermissionCatalog.canonical(action)
        val known = key in PermissionCatalog.keys
        val everywhere = known && everywhere(key)
        val allowed = if (known) sectors.filter { permitted(key, it.id) }.map { it.id }.toSet() else emptySet()
        return RecordScope(group, everywhere, allowed, !managed) { field, sector ->
            field in PermissionCatalog.keys && field.startsWith(key.substringBefore('.') + ".data.") &&
                (if (sector == null) everywhere(field) else permitted(field, sector))
        }
    }

    /** As regras legadas são materializadas na primeira edição, para que a conta gerenciada preserve o alcance anterior. */
    fun editableRules(): List<PersonRule> = when {
        managed -> personal
        administrator -> emptyList()
        else -> PermissionCatalog.keys.filterNot { it.startsWith("admin.") }.flatMap { key ->
            old.filter { it.first == PermissionCatalog.legacy(key) }.map { PersonRule(key, it.second, Decision.ALLOW) }
        }
    }

    /**
     * Ações anunciadas à interface. Os sufixos `.unit` indicam leitura da fábrica inteira; `.write.unit`, `sales.stock.unit` e
     * `costs.simulate.unit` indicam comandos que devolvem registros completos e por isso passam pelo `UnitProjectionGuard`.
     */
    fun advertised(): List<String> {
        val visible = PermissionCatalog.modules.flatMap { it.actions }.map { it.key }.filter { scope(it).granted }
        val result = visible.toMutableSet()
        for (key in visible) result.add(PermissionCatalog.legacy(key))
        if (scope("dashboard.data.management").granted) result.add("dashboard.management")
        for (module in PermissionCatalog.modules) result.addAll(unitWideActions(module))
        result.addAll(dashboardFields())
        if (scope("orders.data.costs").granted) result.add("orders.data.costs")
        // Simular em toda a unidade já exige abrir Custos em toda a unidade (ou a mesma concessão legada).
        if (scope("costs.simulate").unrestricted) result.add("costs.simulate.unit")
        return result.sorted()
    }

    /** Sufixos `.unit` do módulo, anunciados só a quem o abre na fábrica inteira. */
    private fun unitWideActions(module: PermissionModule): List<String> {
        val reading = scope(module.id + ".open")
        val result = mutableListOf<String>()
        if (reading.unrestricted) {
            result.add(module.id + ".unit")
            if (module.id in FULL_RECORD_MODULES && module.fields.all { reading.allowsField(it.key) }) {
                if (scope(module.id + ".write").unrestricted) result.add(module.id + ".write.unit")
                if (module.id == "sales" && scope("stock.write").unrestricted) result.add("sales.stock.unit")
            }
        }
        return result
    }

    private fun dashboardFields(): List<String> {
        val dashboard = scope("dashboard.open")
        return listOf("dashboard.data.prices", "dashboard.data.costs", "dashboard.data.management").filter {
            dashboard.unrestricted && dashboard.allowsField(it)
        }
    }

    fun summary(): List<EffectiveModule> = PermissionCatalog.modules.map { module ->
        val scope = scope(module.id + ".open")
        val label = if (scope.unrestricted) "Toda a unidade" else sectors.filter { it.id in scope.sectors }.joinToString(", ") { it.name }
        val actions = module.actions.filter { scope(it.key).granted }
        EffectiveModule(module.id, actions.joinToString(", ") { it.label }.ifBlank { "Sem acesso" }, label)
    }

    /**
     * Revisão do acesso na fábrica: resumo SHA-256 das entradas ordenadas que definem a autoridade, para que a interface
     * descarte telas em cache mesmo quando o menu visível não muda. [memberships] são as equipes (ou setores legados) da conta.
     */
    fun revision(plant: PlantId, memberships: List<Any?>): String {
        val legacy = old.sortedWith(compareBy({ it.first }, { it.second })).map { listOf(it.first, it.second) }
        val snapshot = listOf(
            plant.value,
            accountId.toString(),
            managed,
            administrator,
            sectors.map { listOf(it.id, it.name) },
            personal.map { listOf(it.key, it.sectorId, it.decision.key) },
            memberships,
            legacy,
        )
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonicalText(snapshot).toByteArray()))
    }

    private fun canonicalText(value: Any?): String = when (value) {
        null -> "null"
        is List<*> -> value.joinToString(",", "[", "]") { canonicalText(it) }
        is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        else -> value.toString()
    }
}
