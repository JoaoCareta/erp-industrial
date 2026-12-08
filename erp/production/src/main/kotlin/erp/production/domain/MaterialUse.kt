package erp.production.domain

import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.api.StageReport
import erp.shared.kernel.Quantity
import erp.shared.kernel.conflict
import erp.stock.api.ReservationLine
import java.math.BigDecimal
import java.util.UUID

/**
 * Baixa automática do material no apontamento (composição, 7.2). Cada insumo da peça sai na etapa marcada em "Consumido em":
 * N peças apontadas (feitas + perdidas) consomem N × o insumo por peça; a placa do corte sai por corte inteiro (decisão 2), as
 * placas que cobrem as peças já apontadas na etapa menos as que já saíram. Assim, a OS inteira consome o que reservou.
 */
object MaterialUse {
    /** O que as primeiras [pieces] peças apontadas na etapa do insumo consomem dele. */
    private fun PieceInput.consumed(pieces: Long): BigDecimal = piecesPerPlate?.let { perPlate ->
        val cut = checkNotNull(platesPerCut) { "Placa do corte sem placas por corte" }.toLong()
        (Math.ceilDiv(pieces, perPlate * cut) * cut).toBigDecimal()
    } ?: (checkNotNull(perPiece) { "Insumo sem quantidade por peça" }.value * pieces.toBigDecimal())

    /** O consumo de cada material de [pieces] peças apontadas na etapa [stepIndex] da [piece], depois de [before] já apontadas. */
    fun automatic(piece: OrderPiece, stepIndex: Int, before: Long, pieces: Long): Map<UUID, BigDecimal> =
        piece.inputs.filter { it.step == piece.steps[stepIndex] }.groupBy { it.materialId }.mapValues { (_, inputs) ->
            inputs.fold(BigDecimal.ZERO) { sum, input -> sum + input.consumed(before + pieces) - input.consumed(before) }
        }

    private fun StageReport.pieces() = quantity.toLong() + lost

    /** O consumo automático de cada material da OS em todos os [reports]: o das peças apontadas em cada etapa. */
    fun automatic(order: ProductionOrder, reports: List<StageReport>): Map<UUID, BigDecimal> =
        reports.groupBy { it.pieceIndex to it.stepIndex }.flatMap { (at, work) ->
            automatic(order.pieces[at.first], at.second, 0, work.sumOf { it.pieces() }).entries
        }.groupBy({ it.key }, { it.value }).mapValues { (_, amounts) -> amounts.fold(BigDecimal.ZERO, BigDecimal::add) }

    /**
     * A baixa de um apontamento ([command]) sobre os já gravados ([reports]): o consumo automático mais o ajuste opcional do
     * operador, por material da OS. O ajuste positivo é perda (sai a mais); o negativo é sobra, e não passa do consumo
     * automático do mesmo material neste apontamento. O material que fica sem baixa não volta.
     */
    fun debit(order: ProductionOrder, reports: List<StageReport>, command: StageCommand): List<ReservationLine> {
        val piece = order.pieces[command.pieceIndex]
        val before = reports.filter { it.pieceIndex == command.pieceIndex && it.stepIndex == command.stepIndex }.sumOf { it.pieces() }
        val use = automatic(piece, command.stepIndex, before, command.quantity.toLong() + command.lost).toMutableMap()
        command.consumption?.let { adjustment ->
            val total = (use[adjustment.materialId] ?: BigDecimal.ZERO) + adjustment.quantity.value
            if (total.signum() < 0) conflict("A sobra passa do consumo automático do material neste apontamento")
            use[adjustment.materialId] = total
        }
        return order.materials.mapNotNull { material ->
            use[material.materialId]?.takeIf { it.signum() > 0 }?.let {
                ReservationLine(material.materialId, material.unitId, Quantity.of(it), material.name, material.unitCode)
            }
        }
    }
}
