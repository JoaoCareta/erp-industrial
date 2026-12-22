package erp.production.domain

import erp.access.api.RecordScope
import erp.production.api.Execution
import erp.production.api.OrderView
import erp.production.api.ProtectedField
import erp.production.api.StageReport
import erp.production.api.StageSectors
import erp.shared.kernel.DomainError
import erp.shared.kernel.RouteStep
import erp.shared.kernel.forbidden
import erp.shared.kernel.notFound
import java.util.UUID

/**
 * Recorte de OS e execuções pelos setores que uma pessoa alcança num módulo (`orders`, `board` ou `dashboard`). O setor
 * da etapa é o gravado nela ([StageSectors.resolve]); etapas cujo setor não é resolvido só aparecem para quem tem a fábrica
 * inteira. O roteiro do produto é recortado como o das peças.
 * [field] decide um campo protegido (`costs`, `people`...) no setor da etapa, ou na fábrica inteira com setor nulo.
 * [mayReport], quando informado, marca as etapas visíveis que a pessoa não pode apontar, e [mayReverse], as que ela não
 * estorna.
 */
class StageProjection(
    private val sectors: StageSectors,
    private val unrestricted: Boolean,
    private val allowed: (String) -> Boolean,
    private val field: (ProtectedField, String?) -> Boolean,
    private val mayReport: ((String?) -> Boolean)? = null,
    private val mayReverse: ((String?) -> Boolean)? = null,
) {
    fun sector(stage: String, sectorId: String?): String? = sectors.resolve(stage, sectorId)

    /** A etapa tem setor resolvido e ele passa em [check]. */
    fun inSector(stage: String, sectorId: String?, check: (String) -> Boolean) = sectors.allows(stage, sectorId, check)

    fun allowsField(key: ProtectedField, stage: String, sectorId: String?) = field(key, sector(stage, sectorId))

    fun permits(stage: String, sectorId: String?) = unrestricted || sectors.allows(stage, sectorId, allowed)

    /** A etapa [stepIndex] da peça [pieceIndex] (índices da OS inteira), se a pessoa a vê; nula fora do roteiro ou do alcance. */
    fun step(order: OrderView, pieceIndex: Int, stepIndex: Int): RouteStep? =
        order.route(pieceIndex)?.getOrNull(stepIndex)?.takeIf { permits(it.name, it.sectorId) }

    /**
     * O setor da etapa [stepIndex] da peça [pieceIndex] que a pessoa aponta ou inicia, com a leitura [reading] e o apontamento
     * [writing] dela. Quem alcança só alguns setores aponta somente nas etapas desses setores e só o material previsto na etapa
     * ([ReportMaterials]). A etapa fora do roteiro é inválida para quem lê e aponta na fábrica inteira; para os demais, é negada
     * como qualquer etapa fora do alcance.
     */
    fun reportSector(order: OrderView, pieceIndex: Int, stepIndex: Int, reading: RecordScope, writing: RecordScope): String? {
        val whole = wholePlant(reading, writing)
        val step = order.route(pieceIndex)?.getOrNull(stepIndex)
            ?: if (whole) throw DomainError.Invalid("Etapa ausente no roteiro da peça") else forbidden()
        val outsideSector = !writing.unrestricted && !inSector(step.name, step.sectorId) { writing.allows(it) }
        if (!permits(step.name, step.sectorId) || outsideSector) forbidden()
        return sector(step.name, step.sectorId)
    }

    /**
     * Visão setorial guarda só as etapas permitidas; materiais, insumos das peças, falta, encerramento, intermediário e o já
     * conferido valem para a OS inteira.
     */
    fun order(order: OrderView): OrderView? {
        if (unrestricted) return fullOrder(order)
        val pieces = order.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter { permits(it.name, it.sectorId) }
            if (steps.isEmpty()) null else piece.copy(steps = steps, inputs = emptyList())
        }
        val product = order.productSteps.filter { permits(it.name, it.sectorId) }
        if (pieces.isEmpty() && product.isEmpty()) return null
        return order.copy(
            pieces = pieces,
            productSteps = product,
            materials = emptyList(),
            closureReason = null,
            output = null,
            partial = true,
            shortages = emptyList(),
            checked = null,
        )
    }

    /** Usado depois que o chamador exigiu a fábrica inteira para um comando da OS inteira. */
    fun fullOrder(order: OrderView) = if (order.output ==
        null
    ) {
        order
    } else {
        order.copy(canSeeInternalCosts = field(ProtectedField.COSTS, null))
    }

    /**
     * Índices originais de peça e etapa identificam os comandos. Só o estoque da OS inteira fica fora da visão setorial. O
     * trecho do produto fica mesmo sem etapa visível: sem ele, as peças concluídas pareceriam kits prontos. O nome de quem
     * apontou ou iniciou a etapa segue o campo de pessoas do setor dela.
     */
    fun execution(work: Execution): Execution? {
        val visible = mutableMapOf<Pair<Int, Int>, String?>()
        val pieces = work.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter { permits(it.name, it.sectorId) }
            if (steps.isEmpty()) return@mapNotNull piece.takeIf { it.product }?.copy(steps = steps, includesLastStep = false)
            for (step in steps) visible[piece.pieceIndex to step.stepIndex] = sector(step.name, step.sectorId)
            val available = steps.map { step ->
                val sector = sector(step.name, step.sectorId)
                step.copy(
                    canReport = marked(mayReport, sector, step.canReport),
                    canReverse = marked(mayReverse, sector, step.canReverse),
                    starts = step.starts.map { it.copy(person = it.person.takeIf { field(ProtectedField.PEOPLE, sector) }) },
                )
            }
            piece.copy(steps = available, includesLastStep = (steps.last() == piece.steps.last()).takeUnless { it })
        }
        if (pieces.all { it.steps.isEmpty() } && !unrestricted) return null
        val reports = work.reports.mapNotNull { report ->
            val key = report.pieceIndex to report.stepIndex
            if (key !in visible) return@mapNotNull null
            report.copy(
                actor = report.actor.takeIf {
                    field(ProtectedField.PEOPLE, visible[key])
                },
                consumption = report.consumption.takeIf { unrestricted }.orEmpty(),
            )
        }
        return work.copy(
            pieces = pieces,
            materials = work.materials.takeIf {
                unrestricted
            }.orEmpty(),
            reports = reports,
            partial = !unrestricted,
        )
    }

    /** Falso quando [check] nega o [sector]; senão, o que a etapa já dizia. */
    private fun marked(check: ((String?) -> Boolean)?, sector: String?, current: Boolean?): Boolean? {
        if (check?.invoke(sector) == false) return false
        return current
    }

    companion object {
        /** Quem lê e aponta na fábrica inteira: aponta qualquer etapa e qualquer material da OS. */
        fun wholePlant(reading: RecordScope, writing: RecordScope) = reading.unrestricted && writing.unrestricted
    }
}

/** O setor da etapa do apontamento [report] de [order] (dia na fábrica, A2-15): onde o estorno dele vale. */
fun StageSectors.ofReport(order: OrderView, reports: List<StageReport>, report: UUID): String? {
    val target = reports.find { it.requestId == report } ?: notFound("Apontamento ausente nesta OS")
    val step = order.route(target.pieceIndex)?.getOrNull(target.stepIndex) ?: notFound("OS ausente nesta unidade")
    return resolve(step.name, step.sectorId)
}
