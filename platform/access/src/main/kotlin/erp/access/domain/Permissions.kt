package erp.access.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantId
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

data class PermissionOption(val key: Permission, val label: String)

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

    /** As ações vêm com o rótulo da tela; os campos, na ordem dada, com o nome de [fieldNames]. */
    private fun module(name: String, fields: List<Permission>, vararg actions: Pair<Permission, String>) = PermissionModule(
        actions.first().first.module,
        name,
        actions.map { PermissionOption(it.first, it.second) },
        fields.map { PermissionOption(it, fieldNames.getValue(it.key.substringAfterLast('.'))) },
    )

    val modules = listOf(
        module(
            "Ordens de produção",
            listOf(Permission.ORDERS_COSTS, Permission.ORDERS_PEOPLE),
            Permission.ORDERS_OPEN to "Consultar",
            Permission.ORDERS_CREATE to "Criar OS",
            Permission.ORDERS_RELEASE to "Liberar OS",
            Permission.ORDERS_RECEIVE to "Conferir kits",
            Permission.ORDERS_CORRECT to "Corrigir conferência",
            Permission.ORDERS_CLOSE to "Encerrar OS",
        ),
        module(
            "Kanban",
            listOf(Permission.BOARD_COSTS, Permission.BOARD_PRICES, Permission.BOARD_MARGIN, Permission.BOARD_PEOPLE),
            Permission.BOARD_OPEN to "Consultar",
            Permission.BOARD_REPORT to "Apontar produção",
        ),
        module(
            "Custos e preços",
            listOf(Permission.COSTS_COSTS, Permission.COSTS_PRICES, Permission.COSTS_MARGIN),
            Permission.COSTS_OPEN to "Consultar",
            Permission.COSTS_SIMULATE to "Simular custos e preços",
            Permission.COSTS_WRITE to "Editar canais, taxas e preços",
        ),
        module("Equipe", listOf(Permission.TEAM_PEOPLE), Permission.TEAM_OPEN to "Consultar integrantes"),
        module(
            "Painel do turno",
            listOf(Permission.DASHBOARD_MANAGEMENT, Permission.DASHBOARD_COSTS, Permission.DASHBOARD_PRICES, Permission.DASHBOARD_PEOPLE),
            Permission.DASHBOARD_OPEN to "Consultar painel",
        ),
        module(
            "Planejamento",
            emptyList(),
            Permission.PLANNING_OPEN to "Consultar",
            Permission.PLANNING_WRITE to "Movimentar peças",
        ),
        module(
            "Terceiros",
            listOf(Permission.OUTSOURCING_COSTS, Permission.OUTSOURCING_PRICES),
            Permission.OUTSOURCING_OPEN to "Consultar remessas",
            Permission.OUTSOURCING_WRITE to "Movimentar remessas",
        ),
        module(
            "Compras",
            listOf(Permission.PURCHASES_PRICES),
            Permission.PURCHASES_OPEN to "Consultar",
            Permission.PURCHASES_WRITE to "Registrar compras",
        ),
        module(
            "Vendas",
            listOf(Permission.SALES_PRICES, Permission.SALES_MARGIN, Permission.SALES_PEOPLE),
            Permission.SALES_OPEN to "Consultar",
            Permission.SALES_WRITE to "Registrar vendas",
        ),
        module(
            "Engenharia",
            listOf(Permission.ENGINEERING_PEOPLE),
            Permission.ENGINEERING_OPEN to "Consultar",
            Permission.ENGINEERING_EDIT to "Editar fichas e cadastros",
            Permission.ENGINEERING_PUBLISH to "Publicar ficha e roteiro",
        ),
        module(
            "Estoque",
            listOf(Permission.STOCK_COSTS, Permission.STOCK_PEOPLE),
            Permission.STOCK_OPEN to "Consultar",
            Permission.STOCK_WRITE to "Lançar estoque",
        ),
        module(
            "Permissões",
            emptyList(),
            // O administrador alcança tudo (ADR 0003): equipes, concessões e o papel de administrador não têm chave própria.
            Permission.ADMIN_OPEN to "Administrar usuários",
        ),
    )

    val keys = modules.flatMap { it.actions + it.fields }.map { it.key.key }.toSet()

    /** Operações que a tela de administração oferece a quem a abre (todas exigem administrador na fábrica). */
    val capabilities = Capability.entries

    /** Chave do catálogo para uma ação antiga ou nova. */
    fun canonical(key: String): String = when {
        key in keys -> key
        key == OPERATIONS_ADMINISTRATION -> Permission.ADMIN_OPEN.key
        key == LEGACY_MANAGEMENT -> Permission.DASHBOARD_MANAGEMENT.key
        // O apontamento só existe no Kanban.
        key == "production.report" -> Permission.BOARD_REPORT.key
        key.startsWith("production.") -> "orders." + key.substringAfter('.').let { if (it == "read") "open" else it }
        key.endsWith(".read") -> key.substringBeforeLast('.') + ".open"
        else -> key
    }

    /** Ação antiga (tabela `effective_action`) que concede a chave a uma conta ainda não gerenciada. */
    fun legacy(key: String): String {
        val module = key.substringBefore('.')
        val action = key.substringAfter('.')
        return when {
            module == Permission.ADMIN_OPEN.module -> OPERATIONS_ADMINISTRATION
            key == Permission.DASHBOARD_MANAGEMENT.key -> LEGACY_MANAGEMENT
            action == "data.costs" || module == "board" && action in setOf("data.prices", "data.margin") -> "costs.read"
            action.startsWith("data.") -> legacy("$module.open")
            module in setOf("board", "orders") -> "production." + if (action == "open") "read" else action
            key == Permission.COSTS_SIMULATE.key -> "costs.read"
            action == "open" -> "$module.read"
            else -> key
        }
    }
}

/** Operações que a tela de administração oferece a quem a abre (todas exigem administrador na fábrica). */
enum class Capability(override val key: String) : Keyed {
    PEOPLE_WRITE("people.write"),
    PEOPLE_DELETE("people.delete"),
    PEOPLE_PREVIEW("people.preview"),
    PEOPLE_DELEGATE("people.delegate"),
    TEAMS_WRITE("teams.write"),
    TEAMS_DELETE("teams.delete"),
    PROFILES_WRITE("profiles.write"),
    PROFILES_DELETE("profiles.delete"),
    SECTORS_WRITE("sectors.write"),
    ;

    override fun toString() = key
}

/** Nome antigo do campo de gestão do painel, ainda gravado nas concessões operacionais. */
private const val LEGACY_MANAGEMENT = "dashboard.management"

/** Sufixo das ações anunciadas que valem na fábrica inteira. */
private const val UNIT = ".unit"

/** Módulos cujos comandos devolvem registros completos e por isso exigem todos os campos do módulo. */
private val FULL_RECORD_MODULES = listOf(
    Permission.SALES_OPEN,
    Permission.PURCHASES_OPEN,
    Permission.STOCK_OPEN,
    Permission.OUTSOURCING_OPEN,
    Permission.COSTS_OPEN,
).map { it.module }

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

    fun scope(permission: Permission): RecordScope = scope(permission.key)

    /** Escopo de uma chave vinda do banco ou de uma rota antiga; o código usa a versão tipada. */
    internal fun scope(action: String): RecordScope {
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
     * Ações anunciadas à interface. Os sufixos `.unit` indicam leitura da fábrica inteira; `.write.unit`, `sales.stock.unit`,
     * `orders.correct.unit` e `costs.simulate.unit` indicam comandos que devolvem registros completos e por isso passam pelo `UnitProjectionGuard`.
     */
    fun advertised(): List<String> {
        val visible = PermissionCatalog.modules.flatMap { it.actions }.map { it.key.key }.filter { scope(it).granted }
        val result = visible.toMutableSet()
        for (key in visible) result.add(PermissionCatalog.legacy(key))
        if (scope(Permission.DASHBOARD_MANAGEMENT).granted) result.add(LEGACY_MANAGEMENT)
        for (module in PermissionCatalog.modules) result.addAll(unitWideActions(module))
        result.addAll(dashboardFields())
        if (scope(Permission.ORDERS_COSTS).granted) result.add(Permission.ORDERS_COSTS.key)
        // Simular em toda a unidade já exige abrir Custos em toda a unidade (ou a mesma concessão legada).
        if (scope(Permission.COSTS_SIMULATE).unrestricted) result.add(Permission.COSTS_SIMULATE.key + UNIT)
        return result.sorted()
    }

    /** Sufixos `.unit` do módulo, anunciados só a quem o abre na fábrica inteira. */
    private fun unitWideActions(module: PermissionModule): List<String> {
        val reading = scope(module.id + ".open")
        val result = mutableListOf<String>()
        if (reading.unrestricted) {
            result.add(module.id + UNIT)
            val complete = module.fields.all { reading.allowsField(it.key) }
            // As rotas de correção da conferência não têm projeção: exigem o módulo inteiro e a correção na unidade inteira.
            if (complete && module.id == Permission.ORDERS_CORRECT.module && scope(Permission.ORDERS_CORRECT).unrestricted) {
                result.add(Permission.ORDERS_CORRECT.key + UNIT)
            }
            if (module.id in FULL_RECORD_MODULES && complete) {
                if (scope(module.id + ".write").unrestricted) result.add(module.id + ".write" + UNIT)
                if (module.id == Permission.SALES_OPEN.module && scope(Permission.STOCK_WRITE).unrestricted) {
                    result.add(module.id + "." + Permission.STOCK_WRITE.module + UNIT)
                }
            }
        }
        return result
    }

    private fun dashboardFields(): List<String> {
        val dashboard = scope(Permission.DASHBOARD_OPEN)
        return listOf(Permission.DASHBOARD_PRICES, Permission.DASHBOARD_COSTS, Permission.DASHBOARD_MANAGEMENT)
            .filter { dashboard.unrestricted && dashboard.allowsField(it) }
            .map { it.key }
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
    fun revision(plant: PlantId, memberships: RevisionFacts): String {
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

/**
 * Linhas de equipes, perfis e setores que entram só na impressão digital de [Authority.revision]: o conteúdo não é lido,
 * só a mudança dele importa. A forma (lista de valores por linha) fica estável para a revisão não mudar sem motivo.
 */
typealias RevisionFacts = List<Any?>
