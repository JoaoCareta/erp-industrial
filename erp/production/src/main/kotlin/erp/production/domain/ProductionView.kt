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

/**
 * Tela de produção: a chave da rota, as permissões de consultar e apontar e os campos protegidos que ela tem. O apontamento
 * só existe no Kanban: a tela de Ordens não tem permissão de apontar.
 */
enum class ProductionView(
    override val key: String,
    val open: Permission,
    val report: Permission?,
    val fields: Map<ProtectedField, Permission>,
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
    ),
    ;

    override fun toString() = key

    /** O recorte da tela pelo alcance de leitura [scope]; com [write], marca as etapas que a pessoa não pode apontar. */
    fun projection(sectors: StageSectors, scope: RecordScope, write: RecordScope? = null) = StageProjection(
        sectors,
        scope.unrestricted,
        { scope.allows(it) },
        { field, sector -> fields[field]?.let { scope.allowsField(it, sector) } == true },
        write?.let { grant -> { sector -> grant.reaches(sector) } },
    )

    companion object {
        fun parse(text: String): ProductionView = ensureNotNull(keyed<ProductionView>(text)) { "Tela de produção desconhecida" }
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
 * As etapas do Kanban em raias, como as colunas de [RoutingProgress.columns]: a raia é o roteiro mais o nome, na ordem em
 * que aparecem, e as do roteiro do produto vêm depois das das peças, mesmo com o nome de uma etapa de peça.
 */
fun List<Execution>.stageLanes(): List<List<Triple<Execution, PieceProgress, StageProgress>>> =
    flatMap { order -> order.pieces.flatMap { piece -> piece.steps.map { Triple(order, piece, it) } } }
        .sortedBy { it.second.product }
        .groupBy { it.second.product to it.third.name }
        .values.toList()

/** O "Responsável" da etapa na prévia: quem fez o apontamento mais recente dela que não foi estornado. */
fun Execution.responsible(pieceIndex: Int, stepIndex: Int): String? =
    reports.firstOrNull { !it.reversed && it.pieceIndex == pieceIndex && it.stepIndex == stepIndex }?.actor
