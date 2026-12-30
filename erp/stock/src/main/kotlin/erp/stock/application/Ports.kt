package erp.stock.application

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalReceiving
import erp.stock.api.InternalUse
import erp.stock.api.KitBalance
import erp.stock.api.Separation
import erp.stock.api.StockAlert
import erp.stock.api.planning.ItemUse
import erp.stock.api.planning.PartBalance
import erp.stock.domain.AssemblyEffect
import erp.stock.domain.BundleComponent
import erp.stock.domain.ConsumptionDraw
import erp.stock.domain.FinishedAdjustment
import erp.stock.domain.FinishedAdjustmentEntry
import erp.stock.domain.InternalLot
import erp.stock.domain.LedgerEntry
import erp.stock.domain.MaterialTotals
import erp.stock.domain.Movement
import erp.stock.domain.MovementKind
import erp.stock.domain.PartEntry
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveTotal
import erp.stock.domain.PartStage
import erp.stock.domain.PartStageTotal
import erp.stock.domain.ReservableAccount
import erp.stock.domain.ReservationRelease
import erp.stock.domain.StockAccount
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

data class NewMovement(
    val plant: PlantId,
    val material: UUID,
    val request: UUID,
    val kind: MovementKind,
    val quantity: BigDecimal,
    val actor: Actor,
    val source: UUID? = null,
    val order: UUID? = null,
    val report: UUID? = null,
    val occurredAt: LocalDateTime? = null,
    /** Só na baixa do apontamento: de onde ela saiu, para a devolução desfazer exatamente isso. */
    val draw: ConsumptionDraw? = null,
)

interface MaterialAccounts {
    fun find(plant: PlantId, material: UUID): StockAccount?

    fun all(plant: PlantId): List<StockAccount>

    /** Cria a conta na primeira movimentação, sem alterar o código e a unidade de uma conta existente, e devolve-a travada. */
    fun open(plant: PlantId, reference: MaterialReference): StockAccount

    /** Bloqueia a conta; serializa todos os lançamentos do material na fábrica. */
    fun lock(plant: PlantId, material: UUID): StockAccount?

    /** Bloqueia de uma vez, na ordem dos materiais, as contas que existem entre [materials] e lê o saldo livre de cada uma. */
    fun lockForReservation(plant: PlantId, materials: Collection<UUID>): Map<UUID, ReservableAccount>

    /** Os lançamentos do material cuja chave ou origem está em [keys], sem ler o resto do extrato. */
    fun keyed(plant: PlantId, material: UUID, keys: Collection<UUID>): List<LedgerEntry>

    /** Até [limit] movimentos anteriores à sequência [before], do mais recente para o mais antigo, com a sequência de cada um. */
    fun movementPage(plant: PlantId, material: UUID, before: Long?, limit: Int): List<Pair<Long, Movement>>

    /** O material já tem algum lançamento na fábrica. */
    fun moved(plant: PlantId, material: UUID): Boolean

    /**
     * O que cada OS depois da [after] devolveu ao livre de fato, até [limit] delas: o devolvido menos o poupado pelas peças
     * ([Reservations.spare]), que nunca esteve nele.
     */
    fun releases(plant: PlantId, material: UUID, after: UUID?, limit: Int): List<ReservationRelease>

    /** O que cada OS ainda prende do material (o reservado menos o baixado e o devolvido); a soma é o reservado da conta. */
    fun reserved(plant: PlantId, material: UUID): Map<UUID, BigDecimal>

    /** O físico gravado na conta; zero no material sem conta. */
    fun physical(plant: PlantId, material: UUID): BigDecimal

    fun requestUsedByOtherMaterial(plant: PlantId, request: UUID, material: UUID): Boolean

    /** O material já tem conta em alguma fábrica. */
    fun opened(material: UUID): Boolean

    fun reversedSources(plant: PlantId, among: Collection<UUID>): Set<UUID>

    fun append(movement: NewMovement)
}

/** Uma baixa sem devolução: a [quantity] baixada (positiva) e de onde ela saiu ([draw]). */
data class ReportConsumption(val movement: UUID, val material: UUID, val quantity: BigDecimal, val draw: ConsumptionDraw)

data class LedgerTotals(val physical: BigDecimal, val consumed: BigDecimal)

interface MaterialWindows {
    /** O físico e o consumo no intervalo (start, end] de cada conta; com [material], só os da conta dele. */
    fun totals(plant: PlantId, start: Instant, end: Instant, material: UUID? = null): Map<UUID, LedgerTotals>

    /** Com [material], só as reservas dele. */
    fun reservedByMaterial(plant: PlantId, material: UUID? = null): Map<UUID, BigDecimal>

    /** O saldo livre (físico menos reservado) dos materiais entre [materials] que têm conta na fábrica. */
    fun free(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal>

    /** A unidade gravada na conta de cada um dos [materials] que têm conta na fábrica. */
    fun units(plant: PlantId, materials: Collection<UUID>): Map<UUID, UUID>

    /** Os materiais da fábrica com o saldo livre negativo, numa consulta só, com a OS da baixa mais recente de cada um. */
    fun negative(plant: PlantId): List<StockAlert>

    /** O saldo de hoje de cada material com conta na fábrica, numa consulta só. */
    fun current(plant: PlantId): Map<UUID, MaterialTotals>

    /** Uma linha por baixa no intervalo (start, end], já sem o que a devolução dela desfez, mesmo depois do intervalo. */
    fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse>
}

interface Reservations {
    fun insert(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal)

    /** Falso quando a reserva da OS não cobre a quantidade. */
    fun consume(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal): Boolean

    /**
     * Desfaz na reserva da OS o que a baixa [draw] tirou dela: o baixado volta ([ConsumptionDraw.reserved]) e o que entrou do livre
     * sai da reserva ([ConsumptionDraw.fromFree]); a reserva que só nasceu do livre some. Falso quando a reserva não comporta.
     */
    fun releaseDraw(plant: PlantId, material: UUID, order: UUID, draw: ConsumptionDraw): Boolean

    /** As baixas do apontamento [report] da OS [order] que ainda não têm devolução, com a quantidade baixada (positiva). */
    fun unreturned(plant: PlantId, order: UUID, report: UUID): List<ReportConsumption>

    fun relinquishRemaining(plant: PlantId, material: UUID, order: UUID)

    /** Devolve ao livre [quantity] da reserva da OS no material, sem baixar o reservado; falso quando o que resta não cobre. */
    fun relinquish(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal): Boolean

    /** O que resta da reserva de cada uma das [orders] em cada um dos [materials] (o reservado menos o baixado e o devolvido), em lotes. */
    fun left(plant: PlantId, orders: Collection<UUID>, materials: Collection<UUID>): Map<UUID, Map<UUID, BigDecimal>>

    /** Acrescenta [quantity] à reserva da OS no material, criando-a quando a liberação não reservou nada dele. */
    fun add(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal)

    /**
     * Acrescenta [quantity] à reserva da OS no material já devolvida, criando-a: o reservado, o devolvido e o poupado sobem
     * juntos. O poupado nunca esteve no livre e fica fora das reservas liberadas ([MaterialAccounts.releases]).
     */
    fun spare(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal)

    /**
     * O que já cobre o necessário de cada material de cada OS entre [orders], em lotes: o total reservado (inclusive o baixado e
     * o devolvido) mais o que as baixas dela sem devolução tiraram além do livre (o estoque negativo, que não entra na reserva).
     * Com [initial], sem o poupado pelas peças do estoque e sem a perda do encerramento (a baixa com o id da OS).
     */
    fun totals(plant: PlantId, orders: Collection<UUID>, initial: Boolean = false): Map<UUID, Map<UUID, BigDecimal>>

    /** O que resta da reserva de cada material de cada OS entre [orders] (o reservado menos o baixado e o devolvido), em lotes. */
    fun left(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, BigDecimal>>

    /** O que as baixas da OS tiraram de cada material, menos o devolvido, sem a perda do encerramento (a baixa com o id da OS). */
    fun debited(plant: PlantId, order: UUID): Map<UUID, BigDecimal>
}

interface InternalLots {
    fun receipts(plant: PlantId, order: UUID): List<InternalReceipt>

    fun available(plant: PlantId, material: UUID): BigDecimal

    fun record(plant: PlantId, receiving: InternalReceiving, movement: UUID?, actor: Actor, actorName: String, at: LocalDateTime)

    fun remaining(plant: PlantId, material: UUID): List<InternalLot> = remaining(plant, listOf(material))[material].orEmpty()

    /** O que resta de cada entrada interna de cada um dos [materials], em lotes, na ordem física do extrato. */
    fun remaining(plant: PlantId, materials: Collection<UUID>): Map<UUID, List<InternalLot>>

    fun link(plant: PlantId, receipt: UUID, consumption: UUID, quantity: BigDecimal)

    fun consumptions(plant: PlantId, order: UUID): List<InternalUse>

    fun settled(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long>
}

interface FinishedAccounts {
    /** As contas de acabados que existem entre [products]. */
    fun balances(plant: PlantId, products: Collection<UUID>): Map<UUID, KitBalance>

    /** Produtos com conta de acabados na fábrica, ou só [product] quando informado. */
    fun products(plant: PlantId, product: UUID?): Set<UUID>

    fun lock(plant: PlantId, product: UUID)

    fun addProduced(plant: PlantId, product: UUID, quantity: Int)

    fun hold(plant: PlantId, product: UUID, kits: Int)

    /** Falso quando o disponível não cobre a redução. */
    fun withdraw(plant: PlantId, product: UUID, kits: Int): Boolean

    /** Falso quando a retenção ou o físico sem reserva não cobrem a resolução. */
    fun settle(plant: PlantId, product: UUID, kits: Int): Boolean

    /** Falso quando o disponível não cobre a reserva. */
    fun reserveSale(plant: PlantId, product: UUID, quantity: Int): Boolean

    /** Falso quando a reserva ou o físico não cobrem a expedição. */
    fun dispatchSale(plant: PlantId, product: UUID, quantity: Int): Boolean

    /** Falso quando a reserva da venda é menor que [quantity]: nada é gravado. */
    fun cancelSale(plant: PlantId, product: UUID, quantity: Int): Boolean

    /** Falso quando os kits vendidos são menos que [good]: nada é gravado. */
    fun inspectReturn(plant: PlantId, product: UUID, good: Int): Boolean

    /** Falso quando o disponível ou os kits devolvidos são menos que [good]: nada é gravado. */
    fun reverseInspection(plant: PlantId, product: UUID, good: Int): Boolean

    /** Falso quando o inventário inicial já foi registrado. */
    fun open(plant: PlantId, product: UUID, request: UUID, quantity: Int, actor: Actor): Boolean

    fun openedWith(plant: PlantId, product: UUID, request: UUID, quantity: Int): Boolean
}

/**
 * Os ajustes de produto acabado (ADR 0055), que só aceitam inclusão; o gatilho da tabela soma a diferença na conta, que quem grava já
 * travou.
 */
interface FinishedAdjustments {
    fun find(plant: PlantId, id: UUID): FinishedAdjustment?

    fun insert(plant: PlantId, adjustment: FinishedAdjustment, actor: Actor)

    /** Os ajustes do produto, do mais recente para o mais antigo, a partir do [cursor]. */
    fun page(plant: PlantId, product: UUID, cursor: String?): Page<FinishedAdjustmentEntry>
}

/** O que as separações de kit de produtos seguram e usam dos produtos acabados (ADR 0028); falso, nada é gravado. */
interface BundleAccounts {
    /** Falso quando o disponível não cobre os [kits] que a separação de kit tira. */
    fun separate(plant: PlantId, product: UUID, kits: Long): Boolean

    /** Falso quando o separado para kits é menor que [kits]. */
    fun release(plant: PlantId, product: UUID, kits: Long): Boolean

    /** Falso quando o disponível não cobre os [kits] que a conferência do kit usa. */
    fun use(plant: PlantId, product: UUID, kits: Long): Boolean

    /** Falso quando o usado em kits é menor que [kits]. */
    fun restore(plant: PlantId, product: UUID, kits: Long): Boolean
}

interface Separations {
    /** O que as separações montaram e reservaram de cada peça; com [parts], só delas. As da OS encerrada ficam fora ([settleAll]). */
    fun effects(plant: PlantId, parts: Set<UUID>?): Map<UUID, AssemblyEffect>

    /** O que as separações da OS usaram de cada peça ([AssemblyStock.used]). */
    fun used(plant: PlantId, order: UUID): Map<UUID, Long>

    fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<Separation>>

    fun touchParts(plant: PlantId, parts: List<UUID>)

    fun insert(plant: PlantId, order: UUID, separation: Separation, parts: Map<UUID, Int>, actor: Actor)

    /** Grava os produtos por unidade do kit da [separation] (ADR 0028). */
    fun insertBundle(plant: PlantId, order: UUID, separation: UUID, products: Map<UUID, Int>)

    /** Os produtos das separações de kit da OS; vazio na OS que não é de kit. */
    fun bundleComponents(plant: PlantId, order: UUID): List<BundleComponent>

    /** As peças da separação [key]; nenhuma na de kit de produtos. */
    fun parts(plant: PlantId, order: UUID, key: UUID): List<UUID>

    /** As peças que as separações em aberto da OS ainda seguram, cada uma uma vez. */
    fun openParts(plant: PlantId, order: UUID): List<UUID>

    fun cancel(plant: PlantId, order: UUID, key: UUID, actor: Actor)

    /** Cancela as separações em aberto da OS que se encerra e tira todas do [effects]: o que usaram entra no total dela (ADR 0045). */
    fun settleAll(plant: PlantId, order: UUID)

    fun lose(plant: PlantId, order: UUID, lost: Map<UUID, Int>)

    fun assigned(plant: PlantId, order: UUID, receipt: UUID): Map<UUID, Int>

    fun assign(plant: PlantId, order: UUID, separation: UUID, receipt: UUID, quantity: Int)
}

/** Lançamentos manuais de peças; quem grava já travou a conta da peça. */
interface PieceMovements {
    /** Os movimentos cujo id ou cuja origem está entre [keys], sem ler o resto da história. */
    fun keyed(plant: PlantId, keys: Collection<UUID>): List<PartEvent>

    /** O livro das [parts] para lançar os movimentos das [keys] ([PartMove.keys]). */
    fun ledger(plant: PlantId, keys: Collection<UUID>, parts: Set<UUID>) =
        PartLedger(keyed(plant, keys), stages(plant, parts), averages(plant, parts))

    /** Histórico da peça [part], do mais novo para o mais antigo. */
    fun page(plant: PlantId, part: UUID, cursor: String?): Page<PartEntry>

    /** O saldo manual pronto (etapa nula) de cada peça; com [parts], só delas. Como as outras somas, sai do total gravado (ADR 0045). */
    fun totals(plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>

    /** Os movimentos somados por peça·etapa, a pronta inclusive; com [parts], só delas. */
    fun stages(plant: PlantId, parts: Set<UUID>?): List<PartStageTotal>

    /** O custo médio depois do último movimento de cada peça·etapa, quando há; com [parts], só delas. */
    fun averages(plant: PlantId, parts: Set<UUID>?): Map<PartStage, UnitCost>

    /** Os lançamentos prontos da peça [part] somados por tipo e, no estorno, pelo tipo da origem. */
    fun byKind(plant: PlantId, part: UUID): List<PartMoveTotal>

    fun insert(plant: PlantId, event: PartEvent, actor: Actor)
}

/** A peça [partId] parada em [stage] (nula é a pronta) que ainda falta oferecer às OS da fábrica. */
data class PartOffer(val plant: PlantId, val group: GroupId, val partId: UUID, val stage: String?)

/**
 * As ofertas que faltam fazer (ADR 0044): cada movimento que mexe no saldo da peça e cada separação cancelada, sozinha ou com o
 * encerramento da OS, deixa a sua, na própria transação, e quem faz a oferta apaga as que tinha lido. A tabela só guarda o que
 * ainda não foi oferecido.
 */
interface PartOffers {
    /** As peças que entraram ([entered]), pela chave de cada oferta: a do movimento ou, sem movimento, uma própria. */
    fun add(group: GroupId, plant: PlantId, entered: Map<UUID, PartStage>)

    /** As que faltam na fábrica, cada peça·etapa uma vez, com as chaves das ofertas dela. */
    fun pending(plant: PlantId): Map<PartOffer, List<UUID>>

    /** As que faltam em todas as fábricas. */
    fun pending(): Map<PartOffer, List<UUID>>

    fun remove(plant: PlantId, movements: List<UUID>)
}
