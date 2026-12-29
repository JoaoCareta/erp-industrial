package erp.access.domain

import erp.access.api.Permission
import erp.shared.kernel.Keyed
import erp.shared.kernel.Text

/**
 * Permissão do catálogo. [bySector]: vale num setor; as demais só valem em todos os setores da unidade (revalidação R3AN01).
 * [requires]: as caixas do mesmo módulo que ela exige para valer, que a tela marca junto (dia na fábrica, R1-02; terceiro
 * dia, T1-06).
 */
data class PermissionOption(
    val key: Permission,
    val label: String,
    val bySector: Boolean = key in SECTOR_KEYS,
    val requires: List<Permission> = emptyList(),
)

/**
 * Módulo do catálogo. [bySector]: abre por setor (o menu exige só a consulta); os demais só abrem na unidade inteira (o
 * menu exige `<módulo>.unit`), e a concessão num setor não abre nada neles.
 */
data class PermissionModule(
    val id: String,
    val name: String,
    val actions: List<PermissionOption>,
    val fields: List<PermissionOption>,
    val bySector: Boolean,
)

/** Consultas dos módulos que abrem por setor. */
private val SECTOR_OPENS = setOf(
    Permission.ORDERS_OPEN,
    Permission.BOARD_OPEN,
    Permission.TEAM_OPEN,
    Permission.DASHBOARD_OPEN,
    Permission.PRODUCTIVITY_OPEN,
)

/**
 * O que vale num setor: a consulta dos módulos por setor, o apontamento e o estorno do apontamento no Kanban, a manutenção e o
 * cadastro das máquinas na Produtividade e os campos que seguem o setor da linha. Criar, liberar, conferir, corrigir e encerrar OS e os campos do Painel são verificados na unidade
 * inteira.
 */
private val SECTOR_KEYS = SECTOR_OPENS + setOf(
    Permission.ORDERS_COSTS,
    Permission.ORDERS_PEOPLE,
    Permission.BOARD_REPORT,
    Permission.BOARD_REVERSE,
    Permission.BOARD_COSTS,
    Permission.BOARD_PRICES,
    Permission.BOARD_MARGIN,
    Permission.BOARD_PEOPLE,
    Permission.TEAM_PEOPLE,
    Permission.PRODUCTIVITY_MAINTAIN,
    Permission.PRODUCTIVITY_MACHINES,
    Permission.PRODUCTIVITY_PEOPLE,
)

/**
 * Ações cujas rotas devolvem registros completos, sem projeção (`UnitProjectionGuard`): na unidade inteira, só valem com
 * todos os campos do módulo, e a tela só as oferece com `<ação>.unit` (B3, A4; terceiro dia, T1-06).
 */
private val WHOLE_RECORD_ACTIONS = setOf(
    Permission.ORDERS_CORRECT,
    Permission.COSTS_WRITE,
    Permission.OUTSOURCING_WRITE,
    Permission.PURCHASES_WRITE,
    Permission.SALES_WRITE,
    Permission.STOCK_WRITE,
)

/** Consultas que, sem os campos do módulo, devolvem a lista vazia: só valem com eles (terceiro dia, Q2-08). */
private val OPEN_NEEDS_FIELDS = setOf(Permission.TEAM_OPEN)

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
        // Aqui a caixa abre mais que os nomes: as peças, as perdas e o tempo de cada pessoa (ADR 0024).
        Permission.PRODUCTIVITY_PEOPLE.key to "Produtividade por funcionário",
    )

    /**
     * As ações vêm com o rótulo da tela; os campos, na ordem dada, com o nome de [fieldNames]. A consulta é a primeira ação:
     * as demais e os campos a exigem, e as [WHOLE_RECORD_ACTIONS] exigem também os campos, e a consulta de [OPEN_NEEDS_FIELDS] também.
     */
    private fun module(name: String, fields: List<Permission>, vararg actions: Pair<Permission, String>): PermissionModule {
        val consult = actions.first().first
        fun requires(key: Permission) = when (key) {
            consult -> if (consult in OPEN_NEEDS_FIELDS) fields else emptyList()
            in WHOLE_RECORD_ACTIONS -> listOf(consult) + fields
            else -> listOf(consult)
        }
        return PermissionModule(
            consult.module,
            name,
            actions.map { PermissionOption(it.first, it.second, requires = requires(it.first)) },
            fields.map {
                PermissionOption(it, fieldNames[it.key] ?: fieldNames.getValue(it.key.substringAfterLast('.')), requires = requires(it))
            },
            consult in SECTOR_OPENS,
        )
    }

    val modules = listOf(
        module(
            "Ordens de produção",
            listOf(Permission.ORDERS_COSTS, Permission.ORDERS_PEOPLE),
            Permission.ORDERS_OPEN to "Consultar",
            Permission.ORDERS_CREATE to "Criar OS",
            Permission.ORDERS_RELEASE to "Liberar OS",
            Permission.ORDERS_RECEIVE to "Conferir produtos",
            Permission.ORDERS_CORRECT to "Corrigir conferência",
            Permission.ORDERS_CLOSE to "Encerrar OS",
        ),
        module(
            "Kanban",
            listOf(Permission.BOARD_COSTS, Permission.BOARD_PRICES, Permission.BOARD_MARGIN, Permission.BOARD_PEOPLE),
            Permission.BOARD_OPEN to "Consultar",
            Permission.BOARD_REPORT to "Apontar produção",
            Permission.BOARD_REVERSE to "Estornar apontamento",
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
            "Produtividade",
            listOf(Permission.PRODUCTIVITY_PEOPLE),
            Permission.PRODUCTIVITY_OPEN to "Consultar",
            Permission.PRODUCTIVITY_MAINTAIN to "Registrar manutenção",
            Permission.PRODUCTIVITY_MACHINES to "Cadastrar máquinas",
        ),
        module(
            "Planejamento",
            emptyList(),
            Permission.PLANNING_OPEN to "Consultar",
            Permission.PLANNING_WRITE to "Separar peças para montagem",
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
        module("Financeiro", emptyList(), Permission.FINANCE_OPEN to "Abrir o Financeiro"),
        module(
            "Permissões",
            emptyList(),
            // O administrador alcança tudo (ADR 0003): equipes, concessões e o papel de administrador não têm chave própria.
            Permission.ADMIN_OPEN to "Administrar usuários",
        ),
    )

    private val options = modules.flatMap { it.actions + it.fields }.associateBy { it.key.key }

    val keys = options.keys

    private val moduleOf = modules.flatMap { module -> (module.actions + module.fields).map { it.key.key to module } }.toMap()

    /**
     * A recusa da ação ou do campo [key] que vale sem o que exige ([PermissionOption.requires]), com o nome do que falta, ou
     * nula quando [granted] tem tudo (dia na fábrica, R1-02; terceiro dia, T1-06).
     */
    fun unmet(key: String, granted: (String) -> Boolean): String? {
        val option = options[key] ?: return null
        val missing = option.requires.filterNot { granted(it.key) }
        if (missing.isEmpty()) return null
        return "Marque ${Text.series(missing.map { label(it.key) })} em ${moduleOf.getValue(key).name} para ${option.label}"
    }

    /** A permissão [key] vale num setor; a que não vale tem nome para a recusa. */
    fun bySector(key: String): Boolean = options[key]?.bySector == true

    fun label(key: String): String = options[key]?.label ?: key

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
            // Dia na fábrica, A1-10: a conta legada estornava com a correção da produção.
            key == Permission.BOARD_REVERSE.key -> "production.correct"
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
internal const val LEGACY_MANAGEMENT = "dashboard.management"
