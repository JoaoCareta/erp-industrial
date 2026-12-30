package erp.production.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.production.domain.Execution
import erp.production.domain.ProductionView
import erp.production.domain.StageCommand
import erp.production.domain.ofReport
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import java.util.UUID

/** O apontamento e o estorno dele, autorizados e recortados pelo escopo de cada pessoa, como as leituras ([ProductionVisibility]). */
@Service
class ReportVisibility(
    private val visibility: ProductionVisibility,
    private val authorizer: Authorizer,
    private val orders: OrderService,
    private val reports: StageReports,
    private val reporting: StageReporting,
    private val reversals: ReportReversals,
) {
    /** Quem alcança só alguns setores aponta somente nas etapas desses setores e só o material previsto na etapa. */
    fun report(actor: Actor, plant: PlantId, id: UUID, request: UUID, command: StageCommand): Execution {
        val board = visibility.boardCommand(actor, plant, id, command.pieceIndex, command.stepIndex)
        val result = reporting.report(board.access, id, request, command, board.whole)
        return visibility.execution(plant, board.filter, ProductionView.BOARD, result) ?: unavailableOrder()
    }

    /**
     * Dia na fábrica, A2-15: o estorno vale no setor da etapa do apontamento ("Estornar apontamento" nesse setor), para quem
     * vê a etapa no Kanban ou em Ordens; a resposta vem recortada pela tela em que a pessoa vê a etapa. Quem não vê a etapa
     * recebe a OS como inexistente.
     */
    fun reverse(actor: Actor, plant: PlantId, id: UUID, request: UUID, report: UUID): Execution {
        val sector = visibility.sectors(plant).ofReport(orders.get(plant, id), reports.forOrder(plant, id), report)
        val board = authorizer.availableScope(actor, ProductionView.BOARD.open, plant)
        val view = ProductionView.reversal(board, authorizer.availableScope(actor, ProductionView.ORDERS.open, plant), sector)
        val access = authorizer.require(actor, Permission.BOARD_REVERSE, plant, sector)
        val result = reversals.reverse(access.group, plant, id, request, report, access.actor, access.actorName)
        return visibility.execution(plant, visibility.viewing(actor, plant, view), view, result) ?: notFound("OS ausente nesta unidade")
    }
}
