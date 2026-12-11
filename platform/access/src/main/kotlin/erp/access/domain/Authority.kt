package erp.access.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** Regra pessoal: permite ou nega uma permissão na fábrica inteira (`sectorId` nulo) ou num setor. */
data class PersonRule(val key: String, val sectorId: String? = null, val decision: Decision)

enum class Decision(override val key: String) : Keyed {
    ALLOW("allow"),
    DENY("deny"),
    ;

    override fun toString() = key
}

/** Resumo de um módulo para a ficha da pessoa: ações liberadas e onde valem; o texto é escrito na web. */
data class EffectiveModule(val moduleId: String, val access: Shown.Granted, val scope: Shown.Reach)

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

    /**
     * A chave vale no [sector] pela concessão do próprio setor: a regra pessoal dele ou, sem regra pessoal da fábrica inteira,
     * a equipe ou o perfil do setor; na conta legada, a ação antiga no setor. O administrador vale na fábrica inteira.
     */
    private fun bySector(key: String, sector: String): Boolean {
        if (administrator) return false
        if (!managed) return PermissionCatalog.legacy(key) to sector in old
        val local = personal.find { it.key == key && it.sectorId == sector }
        return local?.let { it.decision == Decision.ALLOW }
            ?: (personal.none { it.key == key && it.sectorId == null } && key to sector in inherited)
    }

    fun scope(permission: Permission): RecordScope = scope(permission.key)

    /** Escopo de uma chave vinda do banco ou de uma rota antiga; o código usa a versão tipada. */
    internal fun scope(action: String): RecordScope {
        val key = PermissionCatalog.canonical(action)
        val known = key in PermissionCatalog.keys
        val everywhere = known && everywhere(key)
        val allowed = if (known) sectors.filter { permitted(key, it.id) }.map { it.id }.toSet() else emptySet()
        return RecordScope(group, everywhere, allowed, !managed, { field, sector -> bySector(field, sector) }) { field, sector ->
            field in PermissionCatalog.keys && field.startsWith(key.substringBefore('.') + ".data.") &&
                (if (sector == null) everywhere(field) else permitted(field, sector))
        }
    }

    /** As regras legadas são materializadas na primeira edição, para que a conta gerenciada preserve o alcance anterior. */
    fun editableRules(): List<PersonRule> = if (managed) personal else legacyRules(administrator, old)

    /**
     * Ações anunciadas à interface. Os sufixos `.unit` indicam leitura da fábrica inteira; `.write.unit`, `sales.stock.unit`,
     * `orders.correct.unit` e `costs.simulate.unit` indicam comandos que devolvem registros completos e por isso passam pelo `UnitProjectionGuard`.
     */
    fun advertised(): List<String> {
        // Revalidação R3AN01: a conta gerenciada só recebe num setor o que vale nele; o resto exige a unidade inteira.
        val visible = PermissionCatalog.modules.flatMap { it.actions }.map { it.key.key }
            .filter { scope(it).granted && (!managed || scope(it).unrestricted || PermissionCatalog.bySector(it)) }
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

    /**
     * O que a ficha mostra por módulo: as ações que a pessoa usa, uma linha por conjunto de setores onde valem, então a
     * negação num setor aparece (dia na fábrica, A1-14: "Consultar · A, B" e "Apontar produção · B"); as ações que valem
     * nos mesmos setores ficam juntas. O módulo que ela não abre fica numa linha sem acesso.
     */
    fun summary(): List<EffectiveModule> = PermissionCatalog.modules.flatMap { module ->
        val open = scope(module.id + ".open")
        val opens = open.unrestricted || module.bySector
        val actions = module.actions.filter { opens && scope(it.key).granted && (scope(it.key).unrestricted || it.bySector) }
        actions.groupBy { reach(open, scope(it.key)) }
            .map { (reach, grouped) -> EffectiveModule(module.id, Shown.Granted(grouped.map { it.label }), Shown.Reach(reach)) }
            .ifEmpty { listOf(EffectiveModule(module.id, Shown.Granted(emptyList()), Shown.Reach(emptyList()))) }
    }

    /** Onde a ação vale dentro do módulo aberto: a unidade inteira (nulo) ou os nomes dos setores. */
    private fun reach(open: RecordScope, action: RecordScope): List<String>? = if (open.unrestricted && action.unrestricted) {
        null
    } else {
        sectors.filter { open.allows(it.id) && action.allows(it.id) }.map { it.name }
    }

    /**
     * Revisão do acesso na fábrica: resumo SHA-256 das entradas ordenadas que definem a autoridade, para que a interface
     * descarte telas em cache mesmo quando o menu visível não muda. [memberships] são as equipes (ou setores legados) da conta.
     * A lista de [sectors] fica de fora: é da unidade, não da pessoa. Um setor novo não tem regra, equipe nem vínculo, e só
     * se exclui o que nada usa (`requireSectorUnused`), então nenhum dos dois muda o que a pessoa alcança; a lista nova
     * chega à tela pelo contexto, sem remontar a unidade de todos.
     */
    fun revision(plant: PlantId, memberships: RevisionFacts): String {
        val legacy = old.sortedWith(compareBy({ it.first }, { it.second })).map { listOf(it.first, it.second) }
        val snapshot = listOf(
            plant.value,
            accountId.toString(),
            managed,
            administrator,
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
