package erp.production.application

import com.fasterxml.jackson.annotation.JsonInclude
import erp.access.api.PlantAccess
import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageRef
import erp.production.domain.Consumption
import erp.production.domain.ExcessDestination
import erp.production.domain.KitRecount
import erp.production.domain.LostPart
import erp.production.domain.OrderFilter
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.ReportMaterial
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StageStart
import erp.production.domain.StepTotal
import erp.production.domain.Worked
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.notFound
import erp.stock.api.production.StockPart
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

data class NewOrder(
    val plant: PlantId,
    val id: UUID,
    val productId: UUID,
    val version: Int,
    val quantity: Int,
    val productCode: String,
    val productName: String,
    val materials: List<OrderMaterial>,
    val pieces: List<OrderPiece>,
    val output: OrderOutput?,
    val actor: Actor,
    val productSteps: List<RouteStep> = emptyList(),
    val bundleLines: List<OrderBundleLine> = emptyList(),
)

interface OrderRepository {
    /** Até [limit] OS que atendem ao [filter], com número menor que [before], da mais nova para a mais antiga. */
    fun page(plant: PlantId, filter: OrderFilter, before: Long?, limit: Int): List<ProductionOrder>

    fun released(plant: PlantId): List<ProductionOrder>

    /**
     * As OS de kits que o saldo de peças ainda conta pela história: as liberadas e abertas e as encerradas antes do total gravado
     * ([ProductionOrder.partsSettledAt]).
     */
    fun unsettled(plant: PlantId): List<ProductionOrder>

    /** As OS abertas (em rascunho ou liberadas) de [product], da mais nova para a mais antiga. */
    fun open(plant: PlantId, product: UUID): List<ProductionOrder>

    /** As liberadas e abertas de [product] na [version] que ainda entregam kits, da mais nova para a mais antiga. */
    fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<ProductionOrder>

    fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long>

    /** As OS da fábrica entre [ids], liberadas ou não. */
    fun orders(plant: PlantId, ids: Collection<UUID>): List<ProductionOrder>

    /** As liberadas e abertas que ficaram com falta de algum dos [materials], na ordem de liberação (composição, 5.7). */
    fun waiting(plant: PlantId, materials: Collection<UUID>): List<ProductionOrder>

    fun find(plant: PlantId, id: UUID, lock: Boolean): ProductionOrder?

    /** A OS desta fábrica; a ausência é erro de recurso não encontrado. */
    fun required(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder =
        find(plant, id, lock) ?: notFound("OS ausente nesta unidade")

    /** Insere a OS, que quem chama já conferiu, com a fábrica travada, que ainda não existe. */
    fun insertIfAbsent(order: NewOrder)

    /** Marca a OS liberada com a falta que a liberação "mesmo assim" deixou ([shortages]; vazia, nada é gravado). */
    fun markReleased(plant: PlantId, id: UUID, actor: Actor, shortages: List<MaterialShortage> = emptyList())

    fun markClosed(plant: PlantId, id: UUID, actor: Actor, reason: String)

    /** Grava a perda de cada material conferida no encerramento ([lines]; vazia, nada é gravado). */
    fun insertClosure(plant: PlantId, id: UUID, lines: List<ReportMaterial>)

    /** A perda de cada material conferida no encerramento da OS, com o custo gravado; vazia antes do encerramento. */
    fun closure(plant: PlantId, id: UUID): List<ReportMaterial>
}

/** As peças do estoque gravadas na OS ([ProductionOrder.stockParts]); quem grava já travou a OS. */
interface StockPartOrders {
    /** Acrescenta as [parts] às peças do estoque de cada OS (OS → peças); a peça com o mesmo movimento não entra de novo. */
    fun add(plant: PlantId, parts: Map<UUID, List<StockPart>>)

    /** Trava as OS entre [ids] ainda liberadas e abertas, numa consulta, e as devolve em ordem de liberação e de número. */
    fun lockReleased(plant: PlantId, ids: Collection<UUID>): List<ProductionOrder>

    /**
     * Grava em cada OS (OS → peças) as que quebraram enquanto ela as guardava, ou a volta delas; a mesma linha do mesmo
     * movimento, uma vez.
     */
    fun lose(plant: PlantId, parts: Map<UUID, List<LostPart>>)
}

/** Linha do histórico de apontamentos da fábrica: quem apontou, quando, em qual OS, peça e etapa. */
data class StageReportEntry(
    val orderId: UUID,
    val requestId: UUID,
    val number: Long,
    val piece: String,
    val stage: String,
    val quantity: Int,
    val lost: Int,
    val consumption: List<Consumption>,
    val actor: String,
    val occurredAt: Instant,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val reversed: Boolean = false,
    /** O excedente do apontamento, como em [StageReport] (Decisão 15 do plano do estoque de peças). */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val excess: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val excessLost: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val excessTo: ExcessDestination? = null,
    /** O tempo do apontamento, como em [StageReport]: os minutos são os da correção, quando há. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val startedAt: Instant? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val workedMinutes: Long? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val workedTyped: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val workedFixed: Boolean = false,
)

interface StageReports {
    /** Os apontamentos da OS, do mais recente; [used] são os materiais deles, quando quem chama já os leu. */
    fun forOrder(plant: PlantId, order: UUID, used: Map<UUID, List<ReportMaterial>> = materials(plant, order)): List<StageReport>

    /** Os apontamentos de cada uma das [orders], do mais recente, em lotes de `IN_CHUNK`; a OS sem nenhum fica de fora. */
    fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageReport>>

    /**
     * A soma dos ajustes de material (a perda positiva, a sobra negativa) de cada material de cada uma das [orders]: o real
     * menos o previsto de cada apontamento e, no apontamento anterior à lista, o ajuste informado.
     */
    fun adjusted(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>>

    /** Apontamentos mais recentes da fábrica, já com o número da OS, a peça e a etapa. */
    fun recent(plant: PlantId, limit: Int): List<StageReportEntry>

    /** O apontado vivo em cada etapa das [orders], somado no banco, em lotes de `IN_CHUNK`. */
    fun assemblyProgress(plant: PlantId, orders: Collection<UUID>): List<StepTotal>

    /** Etapa (nome e setor) de cada apontamento, pela OS e pela chave do apontamento; a chave de um estorno dá a do estornado. */
    fun stageNames(plant: PlantId, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, StageRef>

    /** O previsto, o real e o custo de cada material de cada apontamento da OS, pela chave do apontamento. */
    fun materials(plant: PlantId, order: UUID): Map<UUID, List<ReportMaterial>>

    /** O apontamento estornado por cada estorno da OS, pela chave do estorno. */
    fun reversals(plant: PlantId, order: UUID): Map<UUID, UUID>

    fun reverse(plant: PlantId, order: UUID, request: UUID, report: UUID, actor: Actor, actorName: String, at: LocalDateTime)

    /** Grava o apontamento na unidade de [access], assinado por quem aponta, com o tempo [worked] dele. */
    fun insert(
        access: PlantAccess,
        order: UUID,
        request: UUID,
        command: StageCommand,
        materials: List<ReportMaterial>,
        at: LocalDateTime,
        worked: Worked,
    )
}

/** As correções do tempo dos apontamentos pelo administrador: lançamento só de inclusão, a mais recente vale. */
interface StageStarts {
    /** Os inícios abertos de cada uma das [orders] (OS → inícios), em lotes de `IN_CHUNK`. */
    fun open(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageStart>>

    /** Marca o início de [access] na etapa; falso, sem gravar, quando a chave [id] já existe ou a pessoa já tem início aberto nela. */
    fun insert(access: PlantAccess, order: UUID, id: UUID, pieceIndex: Int, stepIndex: Int, at: LocalDateTime): Boolean

    /** Tira o início [id]; falso quando ele não existe (já cancelado ou consumido). */
    fun remove(plant: PlantId, order: UUID, id: UUID): Boolean

    /** Tira todos os inícios abertos da OS [order], num `delete` só: a OS encerrada não guarda início. */
    fun removeAll(plant: PlantId, order: UUID)
}

interface WorkedFixes {
    /** O apontamento e os minutos que a correção [request] já gravou, ou nulo. */
    fun correction(plant: PlantId, order: UUID, request: UUID): Pair<UUID, Long>?

    /** Grava a correção de [minutes] do apontamento [report]; falso quando a chave [request] já foi usada. */
    fun correct(access: PlantAccess, order: UUID, request: UUID, report: UUID, minutes: Long, at: LocalDateTime): Boolean
}

interface KitReceiptRepository {
    fun received(plant: PlantId, order: UUID): Int

    /** A soma conferida de cada OS de [orders] que tem conferência. */
    fun received(plant: PlantId, orders: Collection<UUID>): Map<UUID, Int>

    /** Cada conferência das [orders], com a quantidade efetiva de agora. */
    fun receivedAt(plant: PlantId, orders: Collection<UUID>): List<ReceivedAt>

    fun quantityOf(plant: PlantId, order: UUID, request: UUID): Int?

    fun insert(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String)

    /** As unidades perdidas depois do roteiro do produto (A1), somadas, de cada OS de [orders] que tem perda. */
    fun finishedLost(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long>

    /** A perda depois do roteiro que a chave [request] da conferência gravou, ou nulo. */
    fun lossOf(plant: PlantId, order: UUID, request: UUID): Int?

    /** Grava a perda depois do roteiro da conferência [request], assinada por quem confere. */
    fun insertLoss(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String)

    fun lines(plant: PlantId, order: UUID): List<ReceiptRevision>

    fun revise(plant: PlantId, order: UUID, receipt: UUID, effective: Int)

    /** As conferências feitas no intervalo (start, end], com a quantidade efetiva de agora. */
    fun between(plant: PlantId, start: Instant, end: Instant): List<ReceivedAt>
}

/** Uma conferência de kits: a OS, o instante e as unidades efetivas. */
data class ReceivedAt(val orderId: UUID, val at: Instant, val quantity: Int)

data class StoredRecount(val id: UUID, val orderId: UUID, val recount: KitRecount, val actor: String, val createdAt: String)

interface RecountRepository {
    /** Da mais nova para a mais antiga, só da OS [order] e no estado [state] quando informados. */
    fun page(plant: PlantId, order: UUID?, state: RecountState?, cursor: String?): Page<StoredRecount>

    fun find(plant: PlantId, order: UUID, id: UUID): StoredRecount?

    /** As correções da [revision] da conferência [receipt], da mais nova para a mais antiga: só uma não foi substituída (T2-11). */
    fun ofRevision(plant: PlantId, order: UUID, receipt: UUID, revision: Int): List<StoredRecount>

    fun insert(plant: PlantId, order: UUID, id: UUID, recount: KitRecount, actor: Actor)

    /** Fecha a divergência no [state]: aplicada na conciliação ou substituída pela recontagem refeita (T2-11). */
    fun resolve(plant: PlantId, order: UUID, id: UUID, reason: String, actor: Actor, state: RecountState)
}
