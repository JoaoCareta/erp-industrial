package erp.production.application

import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.plant.api.PlantSectors
import erp.plant.api.SectorShifts
import erp.production.api.MaterialCosts
import erp.production.api.StageSectors
import erp.production.domain.Execution
import erp.production.domain.OrderInWork
import erp.production.domain.PlantHours
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StageStart
import erp.production.domain.StageStartRules.withStarts
import erp.production.domain.Worked
import erp.production.domain.WorkedTime
import erp.shared.kernel.PlantId
import erp.stock.api.production.OrderDebit
import erp.stock.api.production.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Apontamento de etapa no Kanban, com o tempo de quem aponta e o consumo real de material. */
@Service
class StageReporting(
    private val progress: OrderProgress,
    private val reports: StageReports,
    private val times: StageTimes,
    private val consumption: ReportConsumption,
    private val route: SeparatedKitRoute,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O mesmo bloqueio protege a liberação, o saldo por etapa, os inícios e a deduplicação da OS até o commit do consumo. O
     * apontamento fecha o início de quem aponta e grava o tempo ([StageTimes.close]) antes de qualquer gravação: sem início e sem
     * tempo informado, a recusa não deixa nada gravado. Depois dele vêm as peças e os materiais
     * ([ReportConsumption]). A resposta traz os inícios que continuam abertos, vistos por quem aponta.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun report(access: PlantAccess, id: UUID, request: UUID, command: StageCommand, wholePlant: Boolean = true): Execution {
        val plant = access.plant
        val work = progress.order(plant, id, lock = true)
        val recorded = reports.forOrder(plant, id)
        val before = RoutingProgress.of(work, recorded)
        val open = times.open(plant, id)
        if (!RoutingProgress.accepts(work, before, request, command)) {
            return progress.of(plant, work, recorded).withStarts(open, access.actor)
        }
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        val (closed, worked) = times.close(access, work.order, open, command, occurredAt)
        val materials = consumption.consume(access, work, before.reports, request, command, wholePlant, occurredAt)
        reports.insert(access, id, request, command, materials, occurredAt, worked)
        val after = reports.forOrder(plant, id)
        // A perda grava nas separações: a resposta sai do andamento relido.
        route.lose(plant, work, after)
        events.publishEvent(StageReported(plant, id, command.pieceIndex, command.stepIndex, command.quantity, command.lost))
        return progress.of(plant, progress.refreshed(plant, work), after).withStarts(open.filterNot { it == closed }, access.actor)
    }
}

/** Os inícios abertos na OS e o tempo que o apontamento tira deles. Roda na transação do apontamento, com a OS travada. */
@Component
class StageTimes(
    private val starts: StageStarts,
    private val shifts: SectorShifts,
    private val plants: PlantDirectory,
    private val sectors: PlantSectors,
) {
    /** Os inícios abertos da OS [id]. */
    fun open(plant: PlantId, id: UUID): List<StageStart> = starts.open(plant, listOf(id))[id].orEmpty()

    /**
     * O tempo do apontamento de quem aponta ([WorkedTime.close]), com os setores da fábrica e o horário do setor da etapa lidos
     * só quando há início; o início que ele fecha deixa de estar aberto.
     */
    fun close(
        access: PlantAccess,
        order: ProductionOrder,
        open: List<StageStart>,
        command: StageCommand,
        at: LocalDateTime,
    ): Pair<StageStart?, Worked> {
        val plant = access.plant
        val hours = PlantHours(
            plants.timeZone(plant),
            { StageSectors(sectors.sectors(plant).map { it.id to it.name }) },
            { sector, from, until -> shifts.windows(plant, sector, from, until) },
        )
        val closing = WorkedTime.close(order, open, access.actor, command, at, hours)
        closing.first?.let { starts.remove(plant, order.id, it.id) }
        return closing
    }
}

/** O que o apontamento tira e põe no Estoque. Roda na transação do apontamento, com a OS travada. */
@Component
class ReportConsumption(private val costs: MaterialCosts, private val excess: ExcessEntries, private val reservations: StockReservations) {
    /**
     * Baixa o consumo real de cada material, que volta com o previsto e o custo médio daquele momento (Economia). Sem
     * [wholePlant], só o material previsto na etapa. O custo é lido com as contas já travadas: a compra que as segurava conta nele.
     * O excedente que vai ao estoque de peças trava a peça antes delas (OS → peças → materiais) e entra antes da baixa.
     */
    fun consume(
        access: PlantAccess,
        work: OrderInWork,
        before: List<StageReport>,
        request: UUID,
        command: StageCommand,
        wholePlant: Boolean,
        occurredAt: LocalDateTime,
    ): List<ReportMaterial> {
        val order = work.order
        val used = ReportMaterials.of(work, before, command, wholePlant)
        val ids = used.map { it.materialId }.toSet()
        val part = excess.lock(access, order, command)
        reservations.lock(access.plant, ids)
        val prices = if (ids.isEmpty()) emptyMap() else costs.average(access.group, access.plant, ids)
        val materials = used.map { it.copy(unitCost = prices[it.materialId]) }
        if (part != null) excess.enter(access, order, before, materials, request, command, part)
        val debit = OrderDebit(order.id, request, ReportMaterials.debit(order, materials))
        reservations.consume(access.group, access.plant, listOf(debit), access.actor, occurredAt)
        return materials
    }
}
