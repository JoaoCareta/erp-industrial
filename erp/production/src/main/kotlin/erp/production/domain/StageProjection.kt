package erp.production.domain

import erp.access.api.RecordScope
import erp.production.api.Execution
import erp.production.api.OrderView
import erp.production.api.ProtectedField
import erp.production.api.StageSectors
import erp.shared.kernel.DomainError
import erp.shared.kernel.forbidden

/**
 * Recorte de OS e execuções pelos setores que uma pessoa alcança num módulo (`orders`, `board` ou `dashboard`).
 * Etapas cujo setor não é resolvido só aparecem para quem tem a fábrica inteira.
 * [field] decide um campo protegido (`costs`, `people`...) no setor da etapa, ou na fábrica inteira com setor nulo.
 * [mayReport], quando informado, marca as etapas visíveis que a pessoa não pode apontar.
 */
class StageProjection(
    private val sectors: StageSectors,
    private val unrestricted: Boolean,
    private val allowed: (String) -> Boolean,
    private val field: (ProtectedField, String?) -> Boolean,
    private val mayReport: ((String?) -> Boolean)? = null,
) {
    fun sector(stage: String): String? = sectors.resolve(stage)

    /** A etapa tem setor resolvido e ele passa em [check]. */
    fun inSector(stage: String, check: (String) -> Boolean) = sectors.allows(stage, check)

    fun allowsField(key: ProtectedField, stage: String) = field(key, sector(stage))

    fun permits(stage: String) = unrestricted || sectors.allows(stage, allowed)

    /**
     * O setor da etapa que [command] aponta, com a leitura [reading] e o apontamento [writing] da pessoa. Quem alcança só
     * alguns setores aponta somente nas etapas desses setores, sem consumo de material da OS inteira. A etapa fora do roteiro
     * é inválida para quem lê e aponta na fábrica inteira; para os demais, é negada como qualquer etapa fora do alcance.
     */
    fun reportSector(order: OrderView, command: StageCommand, reading: RecordScope, writing: RecordScope): String? {
        val whole = reading.unrestricted && writing.unrestricted
        val stage = order.pieces.getOrNull(command.pieceIndex)?.steps?.getOrNull(command.stepIndex)
            ?: if (whole) throw DomainError.Invalid("Etapa ausente no roteiro da peça") else forbidden()
        val outsideSector = !writing.unrestricted && !inSector(stage) { writing.allows(it) }
        if (!permits(stage) || outsideSector) forbidden()
        if (command.consumption != null && !whole) forbidden()
        return sector(stage)
    }

    /**
     * Visão setorial guarda só as etapas permitidas; materiais, insumos das peças, falta, encerramento e intermediário valem para
     * a OS inteira.
     */
    fun order(order: OrderView): OrderView? {
        if (unrestricted) return fullOrder(order)
        val pieces = order.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter(::permits)
            if (steps.isEmpty()) null else piece.copy(steps = steps, inputs = emptyList())
        }
        if (pieces.isEmpty()) return null
        return order.copy(
            pieces = pieces,
            materials = emptyList(),
            closureReason = null,
            output = null,
            partial = true,
            shortages = emptyList(),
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

    /** Índices originais de peça e etapa identificam os comandos. Só o estoque da OS inteira fica fora da visão setorial. */
    fun execution(work: Execution): Execution? {
        val visible = mutableMapOf<Pair<Int, Int>, String>()
        val pieces = work.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter { permits(it.name) }
            if (steps.isEmpty()) return@mapNotNull null
            for (step in steps) visible[piece.pieceIndex to step.stepIndex] = step.name
            val available = steps.map { step -> if (mayReport?.invoke(sector(step.name)) == false) step.copy(canReport = false) else step }
            piece.copy(steps = available, includesLastStep = (steps.last() == piece.steps.last()).takeUnless { it })
        }
        if (pieces.isEmpty() && !unrestricted) return null
        val reports = work.reports.mapNotNull { report ->
            val stage = visible[report.pieceIndex to report.stepIndex] ?: return@mapNotNull null
            report.copy(
                actor = report.actor.takeIf {
                    field(ProtectedField.PEOPLE, sector(stage))
                },
                consumption = report.consumption.takeIf { unrestricted },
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
}
