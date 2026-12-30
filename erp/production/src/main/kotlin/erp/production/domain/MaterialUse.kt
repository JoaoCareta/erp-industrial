package erp.production.domain

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.api.PlannedMaterial
import erp.production.api.StageReport
import erp.shared.kernel.Limits
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.materials
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

/**
 * Baixa automática do material no apontamento (composição, 7.2). Cada insumo da peça sai na etapa marcada em "Consumido em":
 * N peças apontadas (feitas + perdidas) consomem N × o insumo por peça; o insumo com rendimento sai por ciclo inteiro (decisão 2)
 * ou, sem ciclo, pela fração exata: as unidades que cobrem as peças já apontadas na etapa (lote + excedente) menos as que já
 * saíram. Assim, a OS inteira consome o que reservou.
 *
 * O material da etapa da ficha do produto (decisão D2 do ajuste de etapas) sai no apontamento da etapa, uma vez só: na etapa da
 * peça, a quantidade por kit ÷ as peças por kit, por peça apontada; no roteiro do produto, a quantidade por kit, por kit apontado.
 * Ele não sai de novo no fim, com o item direto.
 *
 * O excedente (Decisão 2 do plano do estoque de peças, revista no terceiro dia, Q2-03) é peça de verdade: o insumo por peça, o
 * material da etapa e o insumo com rendimento o contam, este pelo ciclo inteiro sobre lote + excedente (o que cabe na sobra do
 * último ciclo não pede outro); o item direto segue os kits, que ele não forma.
 */
object MaterialUse {
    /** Peças apontadas numa etapa: o lote (feitas + perdidas) e o excedente (feito + perdido). */
    internal data class Pieces(val lot: Long, val excess: Long = 0) {
        val all get() = lot + excess

        operator fun plus(other: Pieces) = Pieces(lot + other.lot, excess + other.excess)
    }

    /** O que as primeiras [pieces] apontadas na etapa do insumo, lote + excedente, consomem dele; com rendimento, por [yieldedUnits]. */
    private fun PieceInput.consumed(pieces: Pieces): BigDecimal = piecesPerPlate?.let { yieldedUnits(pieces.all, it, platesPerCut) }
        ?: (checkNotNull(perPiece) { "Insumo sem quantidade por peça" }.value * pieces.all.toBigDecimal())

    /** O consumo de cada material de [pieces] apontadas na etapa [stepIndex] da [piece], depois de [before] já apontadas. */
    private fun automatic(piece: OrderPiece, stepIndex: Int, before: Pieces, pieces: Pieces): Map<UUID, BigDecimal> =
        piece.inputs.filter { it.step == piece.steps[stepIndex].name }.groupBy { it.materialId }.mapValues { (_, inputs) ->
            inputs.fold(BigDecimal.ZERO) { sum, input -> sum + input.consumed(before + pieces) - input.consumed(before) }
        }

    /** Os roteiros da OS: o de cada peça e, no índice `pieces.size`, o do produto. */
    private fun ProductionOrder.routes(): List<List<RouteStep>> = pieces.map { it.steps } + listOf(productSteps)

    /** O material da etapa (D2) de cada unidade apontada: por kit ÷ peças por kit na peça, por kit no roteiro do produto. */
    private fun ProductionOrder.stepMaterials(pieceIndex: Int, stepIndex: Int): List<Pair<UUID, BigDecimal>> {
        val perUnit = pieces.getOrNull(pieceIndex)?.perKit?.toBigDecimal() ?: BigDecimal.ONE
        val step = routes().getOrNull(pieceIndex)?.getOrNull(stepIndex) ?: return emptyList()
        return step.materials().mapNotNull { use ->
            use.materialId?.let { material -> use.quantity?.let { material to it.divide(perUnit, MathContext.DECIMAL128) } }
        }
    }

    /** O material das etapas na OS inteira, por material: a quantidade por kit × o lote. */
    private fun ProductionOrder.stepTotals(): Map<UUID, BigDecimal> =
        routes().flatten().flatMap { it.materials() }.mapNotNull { use -> use.materialId?.let { it to use.quantity } }
            .groupBy({ it.first }, { it.second ?: BigDecimal.ZERO })
            .mapValues { (_, perKit) -> perKit.fold(BigDecimal.ZERO, BigDecimal::add) * quantity.toBigDecimal() }

    /** O consumo na etapa das [units] peças (ou kits) apontadas depois de [before]: os insumos da peça e o material da etapa. */
    internal fun automatic(order: ProductionOrder, pieceIndex: Int, stepIndex: Int, before: Pieces, units: Pieces): Map<UUID, BigDecimal> {
        fun share(perUnit: BigDecimal, count: Long) = (perUnit * count.toBigDecimal()).setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP)
        val steps = order.stepMaterials(pieceIndex, stepIndex).groupBy({ it.first }, { it.second }).mapValues { (_, perUnit) ->
            perUnit.fold(BigDecimal.ZERO) { sum, each -> sum + share(each, before.all + units.all) - share(each, before.all) }
        }
        return order.pieces.getOrNull(pieceIndex)?.let { automatic(it, stepIndex, before, units) }.orEmpty().plus(steps)
    }

    /**
     * A OS do formato novo: alguma peça tem ficha com insumos, ou é de kit de produtos (ADR 0028); cada material dela tem baixa
     * automática (composição, 7.2).
     */
    private fun ProductionOrder.partSheets() = bundle || pieces.any { it.inputs.isNotEmpty() }

    /**
     * O material com baixa automática: qualquer material da OS do formato novo; na OS do formato antigo (a peça com roteiro na
     * linha), só o que as etapas cobrem inteiro (decisão A do merge do #44 no #45). O resto da OS antiga, a placa e os itens
     * diretos, segue com o consumo informado pelo operador, sem baixa no fim e sem virar perda.
     */
    fun isAutomatic(order: ProductionOrder, material: OrderMaterial): Boolean {
        if (order.partSheets()) return true
        val steps = order.stepTotals()[material.materialId] ?: return false
        return steps.setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP) >= material.required.value
    }

    private fun StageReport.pieces() = Pieces(quantity.toLong() + lost, excess.toLong() + excessLost)

    private fun List<StageReport>.pieces() = fold(Pieces(0)) { sum, report -> sum + report.pieces() }

    /**
     * Os itens diretos do produto (a caixa), pelo total do lote: o necessário da OS menos o que sai nas etapas, os insumos das
     * peças e o material da etapa (D2). O material que é insumo de uma peça e também item direto sai nas duas contas, cada parte
     * na sua. A OS do formato antigo não tem: o item direto dela segue informado (decisão A).
     */
    private fun ProductionOrder.direct(): Map<UUID, BigDecimal> {
        if (!partSheets()) return emptyMap()
        val inputs = pieces.flatMap { piece ->
            piece.inputs.map { it.materialId to it.consumed(Pieces(quantity.toLong() * piece.perKit)) }
        }
        val steps = (inputs + stepTotals().toList()).groupBy({ it.first }, { it.second })
        return materials.associate { it.materialId to steps[it.materialId].orEmpty().fold(it.required.value, BigDecimal::subtract) }
            .filterValues { it.signum() > 0 }
    }

    /**
     * Dos materiais [lines] do apontamento [report], o real que foi para a peça, pela ficha da OS: os insumos dela na etapa e o
     * material da etapa, sem o item direto dos kits que ele terminou. [earlier] são os apontamentos vivos da etapa antes dele. O
     * material dos dois usos sai numa linha só, e o real dela se reparte pelo previsto de cada uso; sem previsto, o que o
     * operador informou é da peça.
     */
    internal fun ofPiece(
        order: ProductionOrder,
        report: StageReport,
        earlier: List<StageReport>,
        lines: List<ReportMaterial>,
    ): List<Pair<ReportMaterial, BigDecimal>> {
        val own = automatic(order, report.pieceIndex, report.stepIndex, earlier.pieces(), report.pieces())
        return lines.mapNotNull { line ->
            val piece = own[line.materialId]?.let { Quantity.of(it).value } ?: return@mapNotNull null
            val planned = line.planned.value
            when {
                piece >= planned -> line to line.actual.value
                piece.signum() == 0 -> null
                else -> line to (line.actual.value * piece).divide(planned, MathContext.DECIMAL128)
            }
        }
    }

    /**
     * Correção 1 da Fase 7 (decisão do controlador): o item direto sai na última etapa, pelos kits que o roteiro terminou entre
     * [from] e [to], com conta cumulativa: com o lote inteiro terminado, sai o necessário inteiro da OS, em qualquer ordem de
     * entrega. Os dois lados são o acumulado de [RoutingProgress.boxed]: cada kit leva a caixa uma vez, com quem o completa. Os que
     * as peças prontas do estoque ou as devolvidas pelo terceiro completam saem na chegada delas ([StockParts.directDebit]).
     */
    internal fun direct(order: ProductionOrder, from: Long, to: Long): Map<UUID, BigDecimal> {
        val lot = order.quantity.toBigDecimal()
        fun BigDecimal.consumed(kits: Long) = (this * kits.toBigDecimal()).divide(lot, Limits.LEDGER_SCALE, RoundingMode.HALF_UP)
        return order.direct().mapValues { (_, total) -> total.consumed(to) - total.consumed(from) }.filterValues { it.signum() != 0 }
    }

    /** O consumo automático de cada material da OS em todos os [reports]: o das peças em cada etapa e o dos kits terminados. */
    fun automatic(work: OrderInWork, reports: List<StageReport>): Map<UUID, BigDecimal> =
        reports.groupBy { it.pieceIndex to it.stepIndex }.flatMap { (at, reported) ->
            automatic(work.order, at.first, at.second, Pieces(0), reported.pieces()).entries
        }.groupBy({ it.key }, { it.value }).mapValues { (_, amounts) -> amounts.fold(BigDecimal.ZERO, BigDecimal::add) }
            .plus(direct(work.order, RoutingProgress.boxed(work, emptyList()), RoutingProgress.boxed(work, reports)))

    /**
     * O previsto de um apontamento ([command]) sobre os já gravados ([reports]): o que a baixa automática leva de cada material
     * (os insumos das peças, o material da etapa e o item direto dos kits que ele termina), nas seis casas do razão. O consumo
     * real sai da lista do operador ([ReportMaterials]).
     */
    fun planned(work: OrderInWork, reports: List<StageReport>, command: StageCommand): Map<UUID, BigDecimal> {
        val before = reports.filter { !it.reversed && it.pieceIndex == command.pieceIndex && it.stepIndex == command.stepIndex }
            .pieces()
        val reported =
            StageReport(UUID(0, 0), command.pieceIndex, command.stepIndex, command.quantity, emptyList(), "", Instant.EPOCH, command.lost)
        val units = Pieces(command.quantity.toLong() + command.lost, command.excess.toLong() + command.excessLost)
        return automatic(work.order, command.pieceIndex, command.stepIndex, before, units)
            .plus(direct(work.order, RoutingProgress.boxed(work, reports), RoutingProgress.boxed(work, reports + reported)))
    }
}

/** Soma, material a material, dois consumos. */
private fun Map<UUID, BigDecimal>.plus(other: Map<UUID, BigDecimal>) =
    (keys + other.keys).associateWith { (this[it] ?: BigDecimal.ZERO) + (other[it] ?: BigDecimal.ZERO) }

/** O previsto da baixa automática ([MaterialUse.planned]) com nome e unidade de cada material, como o Kanban o mostra. */
object PlannedMaterials {
    /**
     * O previsto que o Kanban preenche no apontamento: o [planned] de [available] peças (ou kits) do lote e [excess] do
     * excedente disponíveis na etapa, com nome e unidade do material. A tela o reparte pelo que o operador apontar; com o
     * disponível inteiro, é o previsto exato do servidor.
     */
    fun plan(
        work: OrderInWork,
        reports: List<StageReport>,
        pieceIndex: Int,
        stepIndex: Int,
        available: Long,
        excess: Long,
    ): List<PlannedMaterial> {
        if (available <= 0 && excess <= 0) return emptyList()
        fun capped(count: Long) = minOf(count, Int.MAX_VALUE.toLong()).toInt()
        val command = StageCommand(pieceIndex, stepIndex, capped(available), excess = capped(excess))
        return named(work.order, MaterialUse.planned(work, reports, command))
    }

    /** O previsto ([planned]) de cada material que consome algo, com nome e unidade, na ordem dos materiais da OS. */
    fun named(order: ProductionOrder, planned: Map<UUID, BigDecimal>): List<PlannedMaterial> = order.materials.mapNotNull { material ->
        planned[material.materialId]?.takeIf { it.signum() > 0 }
            ?.let { PlannedMaterial(material.materialId, material.name, material.unitCode, Quantity.of(it)) }
    }
}
