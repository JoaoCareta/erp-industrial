package erp

import erp.engineering.domain.Item
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import java.math.BigDecimal
import java.util.UUID

/** A placa cortada de 2 em 2, com [perPlate] peças por placa: o insumo que rende, como o cliente o cadastra. */
fun yieldInput(board: Item, perPlate: Int) =
    PartInput(board.id, checkNotNull(board.value.unitId) { "Placa sem unidade" }, piecesPerUnit = perPlate, unitsPerCycle = 2)

/** O corte a laser com os campos do cliente: [minutes] min a cada [every] peças. */
fun cutStep(minutes: BigDecimal, every: Int, name: String = "Corte Laser") =
    RouteStep(name, parameters = listOf(StepParameter(ParameterKind.TIME, "Tempo de corte", minutes, every = every)))

/** A peça com [perPlate] peças por placa de [board], cortada a [perPlate] × 0,2 min por corte de 2 placas (0,1 min por peça). */
fun cutPart(board: Item, perPlate: Int, others: List<PartInput> = emptyList(), next: List<RouteStep> = emptyList()) = PartSheet(
    listOf(yieldInput(board, perPlate)) + others,
    listOf(cutStep(BigDecimal.valueOf(perPlate * 2L, 1), perPlate * 2)) + next,
)
