package erp.production.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.Execution
import erp.production.api.PieceProgress
import erp.production.api.ProtectedField
import erp.production.api.StageProgress
import erp.production.api.StageSectors
import erp.shared.kernel.Keyed
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.notFound

/**
 * Tela de produção: a chave da rota, as permissões de consultar e apontar e os campos protegidos que ela tem. O apontamento
 * só existe no Kanban: a tela de Ordens não tem permissão de apontar. Os campos de [bySector] só aparecem a quem os recebeu
 * no setor da etapa ([RecordScope.grantsFieldIn]).
 */
enum class ProductionView(
    override val key: String,
    val open: Permission,
    val report: Permission?,
    val fields: Map<ProtectedField, Permission>,
    private val bySector: Set<ProtectedField> = emptySet(),
) : Keyed {
    ORDERS(
        "orders",
        Permission.ORDERS_OPEN,
        null,
        mapOf(ProtectedField.COSTS to Permission.ORDERS_COSTS, ProtectedField.PEOPLE to Permission.ORDERS_PEOPLE),
    ),
    BOARD(
        "board",
        Permission.BOARD_OPEN,
        Permission.BOARD_REPORT,
        mapOf(
            ProtectedField.COSTS to Permission.BOARD_COSTS,
            ProtectedField.PRICES to Permission.BOARD_PRICES,
            ProtectedField.MARGIN to Permission.BOARD_MARGIN,
            ProtectedField.PEOPLE to Permission.BOARD_PEOPLE,
        ),
        // Dia na fábrica, A2-21: o preço de referência e as comissões ficam com quem trabalha no setor; a fábrica inteira os
        // vê em Custos e preços.
        setOf(ProtectedField.PRICES, ProtectedField.MARGIN),
    ),
    ;

    override fun toString() = key

    /**
     * O recorte da tela pelo alcance de leitura [scope]; com [write], marca as etapas que a pessoa não pode apontar, e com
     * [reverse], as que ela não estorna.
     */
    fun projection(sectors: StageSectors, scope: RecordScope, write: RecordScope? = null, reverse: RecordScope? = null) = StageProjection(
        sectors,
        scope.unrestricted,
        { scope.allows(it) },
        { field, sector -> shows(scope, field, sector) },
        write?.let { grant -> { sector -> grant.reaches(sector) } },
        reverse?.let { grant -> { sector -> grant.reaches(sector) } },
    )

    private fun shows(scope: RecordScope, field: ProtectedField, sector: String?): Boolean {
        val permission = fields[field] ?: return false
        if (field !in bySector) return scope.allowsField(permission, sector)
        return sector != null && scope.grantsFieldIn(permission, sector)
    }

    companion object {
        fun parse(text: String): ProductionView = ensureNotNull(keyed<ProductionView>(text)) { "Tela de produção desconhecida" }

        /**
         * Dia na fábrica, A2-15: a tela em que a pessoa vê a etapa do [sector] do estorno, o Kanban ([board]) antes de Ordens
         * ([orders]); quem não a vê em nenhuma recebe a OS como inexistente.
         */
        fun reversal(board: RecordScope, orders: RecordScope, sector: String?): ProductionView = when {
            board.reaches(sector) -> BOARD
            orders.reaches(sector) -> ORDERS
            else -> notFound("OS ausente nesta unidade")
        }
    }
}

/**
 * A raia Concluído recebe a última etapa, com unidades concluídas, dos trechos que fecham a OS e estão inteiros à vista: o
 * roteiro do produto, quando existe, ou as peças, como na coluna final de [RoutingProgress.columns].
 */
fun Execution.finishing(): List<Pair<PieceProgress, StageProgress>> {
    val routed = pieces.any { it.product }
    return pieces.filter { it.product == routed && it.includesLastStep != false }
        .mapNotNull { piece -> piece.steps.lastOrNull()?.takeUnless { it.completed.isZero }?.let { piece to it } }
}

/**
 * As chaves na ordem dos roteiros: cada uma depois das que vêm antes dela em algum roteiro e, entre as livres, a lida
 * primeiro. Roteiros que se contradizem (A antes de B num, B antes de A noutro) seguem a ordem de leitura.
 */
fun <K> routeOrder(routes: List<List<K>>): List<K> {
    val before = linkedMapOf<K, MutableSet<K>>()
    for (route in routes) {
        route.forEachIndexed { index, step ->
            val prior = before.getOrPut(step) { mutableSetOf() }
            if (index > 0 && route[index - 1] != step) prior.add(route[index - 1])
        }
    }
    val placed = mutableListOf<K>()
    val pending = before.keys.toMutableList()
    while (pending.isNotEmpty()) {
        val free = pending.indexOfFirst { step -> before.getValue(step).all { it in placed } }
        placed.add(pending.removeAt(maxOf(free, 0)))
    }
    return placed
}

/**
 * As etapas do quadro, pela chave roteiro do produto e nome, na ordem dos roteiros ([routeOrder]); as do roteiro do
 * produto vêm depois das das peças, mesmo com o nome de uma etapa de peça.
 */
fun List<Execution>.stageOrder(): List<Pair<Boolean, String>> =
    routeOrder(flatMap { order -> order.pieces.map { piece -> piece.steps.map { piece.product to it.name } } }).sortedBy { it.first }

/** As etapas do Kanban em raias, como as colunas de [RoutingProgress.columns]: a raia é o roteiro mais o nome ([stageOrder]). */
fun List<Execution>.stageLanes(): List<List<Triple<Execution, PieceProgress, StageProgress>>> {
    val lanes = flatMap { order -> order.pieces.flatMap { piece -> piece.steps.map { Triple(order, piece, it) } } }
        .groupBy { it.second.product to it.third.name }
    return stageOrder().map { lanes.getValue(it) }
}

/** O "Responsável" da etapa na prévia: quem fez o apontamento mais recente dela que não foi estornado. */
fun Execution.responsible(pieceIndex: Int, stepIndex: Int): String? =
    reports.firstOrNull { !it.reversed && it.pieceIndex == pieceIndex && it.stepIndex == stepIndex }?.actor
