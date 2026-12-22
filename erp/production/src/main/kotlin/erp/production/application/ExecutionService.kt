package erp.production.application

import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.PlantSectors
import erp.access.api.SectorShifts
import erp.production.api.Execution
import erp.production.api.ExternalKitBacklog
import erp.production.api.MaterialCosts
import erp.production.api.PlannedMaterial
import erp.production.api.StageReport
import erp.production.api.StageSectors
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.production.domain.MaterialUse
import erp.production.domain.PlannedMaterials
import erp.production.domain.PlantHours
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageStart
import erp.production.domain.StageStartRules.withStarts
import erp.production.domain.Worked
import erp.production.domain.WorkedTime
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyStock
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Quantos apontamentos o histórico da fábrica devolve, do mais recente. */
const val HISTORY_LIMIT = 500

/** Apontamentos de etapa e consumo real de material, com o Kanban derivado deles. */
@Service
class ExecutionService(
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val costs: MaterialCosts,
    private val excess: ExcessEntries,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val route: SeparatedKitRoute,
    private val starts: StageStarts,
    private val shifts: SectorShifts,
    private val plants: PlantDirectory,
    private val sectors: PlantSectors,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) : StageTotals {
    /** O andamento das OS liberadas e abertas, com os inícios abertos de cada etapa; [me] vê a chave dos seus. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(plant: PlantId, me: Actor): List<Execution> {
        val work = progress(plant)
        val open = starts.open(plant, work.map { it.orderId })
        return work.map { it.withStarts(open[it.orderId].orEmpty(), me) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(plant: PlantId, id: UUID, me: Actor): Execution {
        val order = external.routed(plant, assembly.separated(plant, repository.required(plant, id)))
        val open = starts.open(plant, listOf(id))[id].orEmpty()
        return reservations.progress(plant, order, reports.forOrder(plant, id)).withStarts(open, me)
    }

    /** O previsto exato do apontamento [command] sobre os já gravados, pela conta da baixa automática (o Kanban o mostra). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun planned(plant: PlantId, id: UUID, command: StageCommand): List<PlannedMaterial> {
        val order = external.routed(plant, repository.required(plant, id))
        return PlannedMaterials.named(order, MaterialUse.planned(order, reports.forOrder(plant, id), command))
    }

    /** Histórico consolidado para quem administra a fábrica: os últimos [HISTORY_LIMIT] apontamentos, do mais recente. */
    @Transactional(readOnly = true)
    fun history(plant: PlantId): List<StageReportEntry> = reports.recent(plant, HISTORY_LIMIT)

    override fun rows(plant: PlantId): List<StageTotal> = RoutingProgress.columns(progress(plant))

    /**
     * O mesmo bloqueio protege a liberação, o saldo por etapa, os inícios e a deduplicação da OS até o commit do consumo. O
     * apontamento fecha o início de quem aponta e grava o tempo ([WorkedTime.close]) antes de qualquer gravação: sem início e sem
     * tempo informado, a recusa não deixa nada gravado. Ele baixa o consumo real de cada material e grava o previsto e o custo
     * médio daquele momento (Economia). Sem [wholePlant], só o material previsto na etapa. O excedente que vai ao estoque de
     * peças entra antes da baixa (OS → peças → materiais). A resposta traz os inícios que continuam abertos, vistos por quem aponta.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun report(access: PlantAccess, id: UUID, request: UUID, command: StageCommand, wholePlant: Boolean = true): Execution {
        val plant = access.plant
        val order = external.routed(plant, assembly.separated(plant, repository.required(plant, id, lock = true)))
        val recorded = reports.forOrder(plant, id)
        val before = RoutingProgress.of(order, recorded)
        val open = starts.open(plant, listOf(id))[id].orEmpty()
        if (!RoutingProgress.accepts(order, before, request, command)) {
            return reservations.progress(plant, order, recorded).withStarts(open, access.actor)
        }
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        val (closed, worked) = close(access, order, open, command, occurredAt)
        val used = ReportMaterials.of(order, before.reports, command, wholePlant)
        val prices = if (used.isEmpty()) emptyMap() else costs.average(access.group, plant, used.map { it.materialId }.toSet())
        val materials = used.map { it.copy(unitCost = prices[it.materialId]) }
        excess.enter(access, order, before.reports, materials, request, command)
        reservations.consume(access.group, plant, id, request, ReportMaterials.debit(order, materials), access.actor, occurredAt)
        reports.insert(access, id, request, command, materials, occurredAt, worked)
        val after = reports.forOrder(plant, id)
        route.lose(plant, order, after)
        events.publishEvent(StageReported(plant, id, command.pieceIndex, command.stepIndex, command.quantity, command.lost))
        return reservations.progress(plant, order, after).withStarts(open.filterNot { it == closed }, access.actor)
    }

    /**
     * O tempo do apontamento de quem aponta ([WorkedTime.close]), com os setores da fábrica e o horário do setor da etapa lidos
     * só quando há início; o início que ele fecha deixa de estar aberto.
     */
    private fun close(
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

    private fun progress(plant: PlantId): List<Execution> {
        val byOrder = reports.forOpenOrders(plant)
        val open = repository.released(plant)
        val separations = assembly.forOrders(plant, open.map { it.id })
        val released = external.routed(plant, open.map { it.withSeparations(separations.getOrDefault(it.id, emptyList())) })
        val left = reservations.left(plant, released.map { it.id })
        val covered = reservations.covered(plant, released)
        val initial = reservations.initialReserve(plant, released)
        return released.map { RoutingProgress.of(it, byOrder[it.id].orEmpty(), left[it.id].orEmpty(), covered[it.id], initial[it.id]) }
    }
}

/** A [order] com os kits que as separações dela puseram no roteiro do produto (A2-31). */
internal fun AssemblyStock.separated(plant: PlantId, order: ProductionOrder) = order.withSeparations(forOrder(plant, order.id))

/** A [order] com as etapas que terceiros fazem nela (dia na fábrica, R1-07), como o roteiro a lê. */
internal fun ExternalKitBacklog.routed(plant: PlantId, order: ProductionOrder) = routed(plant, listOf(order)).single()

/** As [orders] com as etapas que terceiros fazem em cada uma (R1-07), numa leitura só; sem OS, nenhuma leitura. */
internal fun ExternalKitBacklog.routed(plant: PlantId, orders: List<ProductionOrder>): List<ProductionOrder> {
    if (orders.isEmpty()) return orders
    val steps = partnerSteps(plant, orders.map { it.id })
    return orders.map { it.withPartners(steps[it.id].orEmpty()) }
}

/** O andamento da OS com os apontamentos [recorded] e a reserva que o Estoque ainda guarda para ela. */
internal fun StockReservations.progress(plant: PlantId, order: ProductionOrder, recorded: List<StageReport>): Execution {
    val (id, own) = order.id to listOf(order)
    val left = left(plant, listOf(id))[id].orEmpty()
    return RoutingProgress.of(order, recorded, left, covered(plant, own)[id], initialReserve(plant, own)[id])
}

/** O que já cobre cada material das OS de [orders] liberadas com falta ([ProductionOrder.shortages]), para a falta que resta. */
internal fun StockReservations.covered(plant: PlantId, orders: List<ProductionOrder>) = orders.short { reserved(plant, it) }

/** A reserva inicial de cada material das OS de [orders], sem o que as peças do estoque pouparam; vazia na OS sem reserva (achado 12). */
internal fun StockReservations.initialReserve(plant: PlantId, orders: List<ProductionOrder>): Map<UUID, Map<UUID, Quantity>> {
    val found = reserved(plant, orders.map { it.id }, initial = true)
    return orders.associate { it.id to found[it.id].orEmpty() }
}

/** O que [read] traz das OS liberadas com falta; a OS sem falta não consulta o Estoque e fica de fora. */
private fun List<ProductionOrder>.short(read: (List<UUID>) -> Map<UUID, Map<UUID, Quantity>>): Map<UUID, Map<UUID, Quantity>> {
    val short = filter { it.shortages.isNotEmpty() }.map { it.id }
    if (short.isEmpty()) return emptyMap()
    val found = read(short)
    return short.associateWith { found[it].orEmpty() }
}
