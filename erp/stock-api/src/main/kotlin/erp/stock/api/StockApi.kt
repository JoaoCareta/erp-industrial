package erp.stock.api

import com.fasterxml.jackson.annotation.JsonIgnore
import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/*
 * Linguagem publicada do Estoque. Os demais contextos usam somente estes tipos e interfaces.
 * Os métodos marcados como "na transação do chamador" exigem uma transação aberta e o bloqueio da OS de origem.
 */

enum class MovementKind(override val key: String) : Keyed {
    OPENING("opening"),
    RECEIPT("receipt"),
    REVERSAL("reversal"),
    CONSUMPTION("consumption"),
    INTERNAL("internal"),

    /** Devolução de uma baixa de apontamento: entra a quantidade baixada, com a origem, a OS e o apontamento da baixa. */
    RETURN("return"),
    ;

    override fun toString() = key
}

data class StockMaterial(val id: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String, val canReceive: Boolean)

data class Movement(
    val requestId: UUID,
    val quantity: Quantity,
    val occurredAt: Instant,
    val kind: MovementKind,
    val sourceId: UUID?,
    val orderId: UUID?,
    val reportId: UUID?,
    val receiptId: UUID? = null,
    val actorName: String? = null,
    /** Já estornado: some a ação de estorno mesmo quando o estorno está em outra página. */
    val reversed: Boolean = false,
    /** Tipo e instante do movimento de origem de um estorno, para o rótulo da origem em qualquer página. */
    val sourceKind: MovementKind? = null,
    val sourceAt: Instant? = null,
    /** O número da OS de [orderId] (`OrderNumbers`), para a tela dizer `OS-0001` e nunca o identificador. */
    val orderNumber: Long? = null,
    /** A compra que gerou a entrada ([PurchaseOrigins]); nula na entrada manual e nos outros movimentos. */
    val purchase: PurchaseOrigin? = null,
    /** No estorno, a compra da entrada que ele desfaz, para a origem dizer a compra em qualquer página. */
    val sourcePurchase: PurchaseOrigin? = null,
)

/** A compra de uma entrada do estoque: [id] abre a compra em Compras; [date] é a data da compra, não a do lançamento. */
data class PurchaseOrigin(val id: UUID, val supplier: String, val date: LocalDate)

/**
 * Implementado por Compras (ADR 0002): a compra que gerou cada entrada entre [movements] (a chave do movimento no Estoque).
 * A entrada manual e a de outra fábrica ficam fora do mapa.
 */
fun interface PurchaseOrigins {
    fun of(plant: PlantId, movements: Collection<UUID>): Map<UUID, PurchaseOrigin>
}

/** A reserva que a OS [orderId] devolveu ao livre, com o [number] da OS para a tela (`OrderNumbers`). */
data class ReservationRelease(val orderId: UUID, val quantity: Quantity, val number: Long? = null)

/** Extrato de um material na fábrica: físico, reservado para OS e disponível. */
data class Balance(
    val physical: Quantity,
    val reserved: Quantity,
    val available: Quantity,
    val unitCode: String,
    /** Uma página do extrato, do mais recente para o mais antigo; [next] pede a anterior. */
    val movements: List<Movement>,
    /** Uma página das reservas liberadas, em ordem fixa; [releasesNext] pede a seguinte. */
    val releases: List<ReservationRelease>,
    /** Já houve lançamento do material na fábrica, em qualquer página: o inventário inicial só entra antes do primeiro. */
    val opened: Boolean = movements.isNotEmpty(),
    val next: String? = null,
    val releasesNext: String? = null,
    /** Preço em uso da matéria-prima em Compras, só para leitura e só para quem vê `stock.data.costs` ([showsCosts]). */
    val priceInUse: PriceInUse? = null,
    /** O físico ao preço em uso ([priceInUse]), em reais; nulo sem preço, no custo calculado ou sem `stock.data.costs`. */
    val stockValue: Money? = null,
    val showsCosts: Boolean = false,
)

/**
 * De onde vem o preço em uso de uma matéria-prima: da última compra ou do preço digitado em Compras. O produto intermediário com ficha
 * publicada tem o custo calculado em Custos, e nenhum preço de Compras vale para ele.
 */
enum class PriceSource(override val key: String) : Keyed {
    PURCHASE("purchase"),
    TYPED("typed"),
    CALCULATED("calculated"),
    ;

    override fun toString() = key
}

/**
 * Preço por unidade de uma matéria-prima, em reais, com a origem e o dia: o da compra ou o dia em que foi digitado. No custo
 * calculado ([PriceSource.CALCULATED]) não há valor nem dia em Compras: o valor sai da ficha publicada, em Custos.
 */
data class PriceInUse(
    val unitPrice: Money?,
    val source: PriceSource,
    val date: LocalDate?,
    /** O fornecedor da compra que define o preço; nulo no preço digitado e no custo calculado. */
    val supplier: String? = null,
) {
    companion object {
        val CALCULATED = PriceInUse(null, PriceSource.CALCULATED, null)
    }
}

/** Implementado por Compras: o preço em uso de um material na fábrica; nulo sem compra nem preço digitado. */
fun interface PricesInUse {
    fun inUse(group: GroupId, plant: PlantId, material: UUID): PriceInUse?
}

/** A unidade de cada um dos materiais na fábrica: a da conta aberta ou, sem conta, a do cadastro, ativo ou não. */
fun interface MaterialUnits {
    fun units(group: GroupId, plant: PlantId, materials: Set<UUID>): Map<UUID, UUID>
}

/** Contas de matéria-prima por fábrica. Cada lançamento devolve o extrato completo do material. */
interface MaterialStock {
    fun list(group: GroupId, plant: PlantId): List<StockMaterial>

    /** O [material] como a lista o mostra, lido sozinho; nulo quando nem o cadastro nem a fábrica o conhecem. */
    fun listed(group: GroupId, plant: PlantId, material: UUID): StockMaterial?

    /** O extrato a partir do [cursor] e as reservas liberadas a partir de [releasesAfter]; sem eles, a primeira página. */
    fun balance(group: GroupId, plant: PlantId, material: UUID, cursor: String? = null, releasesAfter: String? = null): Balance

    fun receive(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, quantity: Quantity, unit: UUID): Balance

    fun reverse(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, source: UUID): Balance

    /** Quais dos movimentos [among] da fábrica já foram estornados, pela chave da movimentação original. */
    fun reversedMovements(plant: PlantId, among: Collection<UUID>): Set<UUID>
}

/**
 * O saldo livre (o físico menos o reservado) de cada material na fábrica, para o aviso de falta da OS. Cada
 * material pedido vem no mapa; o que não tem conta na fábrica vem com zero.
 */
fun interface AvailableMaterials {
    fun available(plant: PlantId, materialIds: Collection<UUID>): Map<UUID, Quantity>
}

/**
 * Saldo de kits acabados de um produto na fábrica; [opened] diz se o inventário inicial já foi registrado, mesmo com 0. O
 * produto separado para um kit de produtos ([bundleSeparated], ADR 0028) sai do disponível; o usado na conferência do kit
 * ([bundleUsed]) sai também do físico.
 */
data class KitBalance(
    val opening: Long,
    val produced: Long,
    val sold: Long,
    val disputed: Long = 0,
    val reserved: Long = 0,
    val returned: Long = 0,
    val opened: Boolean = false,
    val bundleSeparated: Long = 0,
    val bundleUsed: Long = 0,
) {
    val physical get() = opening + produced - sold + returned - bundleUsed
    val available get() = (unreserved - disputed).coerceAtLeast(0)

    /** O físico que nenhuma venda reservou nem um kit separou; a recontagem pendente se resolve contra ele. */
    val unreserved get() = physical - reserved - bundleSeparated
}

/** Conta de acabados por produto. A linha da conta serializa recebimentos, vendas e inventário inicial entre OS. */
interface FinishedStock {
    fun balance(plant: PlantId, product: UUID): KitBalance

    /** O saldo de cada produto pedido numa leitura só; o que nunca teve kit aparece zerado. */
    fun balances(plant: PlantId, products: Collection<UUID>): Map<UUID, KitBalance>

    /** Trava as contas dos [products] em ordem crescente; a que ainda não existe nasce travada. */
    fun lock(plant: PlantId, products: Collection<UUID>)

    fun receive(plant: PlantId, product: UUID, quantity: Int)

    /** Retém os [kits] que uma recontagem reduziu e o disponível não absorve, até a resolução; negativo, devolve. */
    fun hold(plant: PlantId, product: UUID, kits: Int)

    /** Tira os [kits] que uma recontagem reduziu; recusa se o disponível não cobrir. */
    fun withdraw(plant: PlantId, product: UUID, kits: Int)

    /** Resolve a retenção tirando os [kits] retidos do físico; recusa se o físico sem reserva não cobrir. */
    fun settle(plant: PlantId, product: UUID, kits: Int)

    fun reserveSale(plant: PlantId, product: UUID, quantity: Int)

    fun dispatchSale(plant: PlantId, product: UUID, quantity: Int)

    fun cancelSale(plant: PlantId, product: UUID, quantity: Int)

    fun inspectReturn(plant: PlantId, product: UUID, good: Int)

    /** Tira os [good] kits que uma inspeção estornada tinha devolvido; recusa se o disponível não cobrir. */
    fun reverseInspection(plant: PlantId, product: UUID, good: Int)

    /** Devolve falso quando a mesma requisição já tinha aberto o estoque com a mesma quantidade. */
    fun open(plant: PlantId, product: UUID, request: UUID, quantity: Int, actor: Actor): Boolean

    /** Troca o inventário inicial já registrado; recusa se o disponível ficar negativo. Devolve o valor anterior. */
    fun correctOpening(plant: PlantId, product: UUID, quantity: Int): Long
}

/**
 * Separação de peças para [quantity] kits de uma OS, com os [consumed] que saíram dela: os que as conferências levaram e os
 * [lost], perdidos no roteiro do produto. Ela grava o que a OS tinha quando foi feita (fora da resposta da API):
 * [assembledBefore], os kits que a 1ª etapa do roteiro do produto já tinha tomado, e [held], por peça, as que ela tirou das
 * que a OS guardava; o resto saiu do livre. A separação antiga só gravou em [held] as prontas do estoque; as concluídas na
 * OS saem da hora em que foi feita ([madeAt], nula na que ainda não foi gravada).
 */
data class Separation(
    val id: UUID,
    val quantity: Int,
    val consumed: Int,
    val cancelled: Boolean,
    @get:JsonIgnore val assembledBefore: Int = 0,
    @get:JsonIgnore val held: Map<UUID, Int> = emptyMap(),
    val lost: Int = 0,
    @get:JsonIgnore val madeAt: Instant? = null,
) {
    /** Kits separados que ainda aguardam montagem. */
    fun outstanding() = if (cancelled) 0 else quantity - consumed
}

data class AssemblyEffect(val used: Long, val reserved: Long)

/**
 * Separações de peças para montagem e de produtos para o kit de produtos (ADR 0028). O bloqueio da OS precede os das contas
 * das peças e dos produtos. Em toda mudança das separações de uma OS de kit (criar, cancelar, encerrar, perder, conferir), o
 * que os produtos deixam de ter separado ou usado volta ao disponível de acabados, e o que passam a ter sai dele.
 */
interface AssemblyStock {
    /** O que as separações montaram e reservaram de cada peça; com [parts], só delas. As da OS que o [close] encerrou ficam fora. */
    fun effects(plant: PlantId, parts: Set<UUID>? = null): Map<UUID, AssemblyEffect>

    /** O que as separações da OS montaram de cada peça, também com ela encerrada: entra no total das OS encerradas (ADR 0045). */
    fun used(plant: PlantId, order: UUID): Map<UUID, Long>

    fun forOrder(plant: PlantId, order: UUID): List<Separation>

    fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<Separation>>

    fun lockParts(plant: PlantId, parts: Collection<UUID>)

    /** Grava a [separation] da OS com as peças por kit ([parts]). */
    fun create(plant: PlantId, order: UUID, separation: Separation, parts: Map<UUID, Int>, actor: Actor): Separation

    /**
     * Grava a [separation] da OS de kit de produtos com os produtos por unidade do kit ([products], ADR 0028), que saem do
     * disponível de acabados; recusa se o disponível de algum não cobrir.
     */
    fun createBundle(plant: PlantId, order: UUID, separation: Separation, products: Map<UUID, Int>, actor: Actor): Separation

    /** Trava as peças da separação, cancela-a e as oferece às OS que esperam (ADR 0044). */
    fun cancel(group: GroupId, plant: PlantId, order: UUID, key: UUID, actor: Actor)

    /**
     * Cancela as separações em aberto da OS, com as peças dela já travadas, e oferece o que soltaram às OS que esperam (ADR 0044);
     * dali em diante, o que todas usaram conta pelo total dela ([used]), e não no [effects].
     */
    fun close(group: GroupId, plant: PlantId, order: UUID)

    /** Grava, de cada separação ativa da OS em [lost], os kits perdidos no roteiro do produto, que ela dá por consumidos. */
    fun lose(plant: PlantId, order: UUID, lost: Map<UUID, Int>)

    /** A recontagem compromete apenas o acréscimo aprovado. Uma redução devolve até o volume que esta conferência consumiu. */
    fun receive(plant: PlantId, order: UUID, receipt: UUID, quantity: Int, changeInReceipt: Int = quantity)
}

data class InternalReceipt(val id: UUID, val quantity: Int, val lost: Int, val actor: String, val receivedAt: String)

/** Uma conferência de intermediário da OS: a chave da requisição, o material, as unidades aceitas e as perdas. */
data class InternalReceiving(val order: UUID, val request: UUID, val material: MaterialReference, val quantity: Int, val lost: Int)

data class InternalUse(val orderId: UUID, val reportId: UUID, val movementId: UUID, val quantity: Quantity)

/** Intermediários produzidos internamente: conferências, perdas e o uso de cada lote. */
interface InternalProductionStock {
    fun receipts(plant: PlantId, order: UUID): List<InternalReceipt>

    fun available(plant: PlantId, material: UUID): Quantity

    /** Na transação do chamador, que conferiu os saldos a receber e a perder da OS. */
    fun receive(plant: PlantId, receiving: InternalReceiving, actor: Actor, actorName: String)

    fun consumptions(plant: PlantId, order: UUID): List<InternalUse>

    /** O que cada OS de [orders] já resolveu na conferência (aprovadas e perdidas); a OS sem conferência fica fora. */
    fun settled(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long>
}

/** Uma abertura, entrada ou estorno foi lançado no razão de um material. */
data class MaterialPosted(override val plant: PlantId, val materialId: UUID) : PlantEvent

/** A baixa de um apontamento da OS [orderId] passou do saldo livre do material em [quantity]: o estoque ficou negativo. */
data class StockWentNegative(override val plant: PlantId, val materialId: UUID, val orderId: UUID, val quantity: Quantity) : PlantEvent

/** Um material com o saldo livre negativo; [orderId] é a OS da baixa mais recente dele. */
data class StockAlert(val materialId: UUID, val name: String, val unitCode: String, val free: Quantity, val orderId: UUID?)

/** Os alertas de estoque negativo da fábrica: o alerta fecha sozinho quando o livre volta a zero ou mais. */
fun interface NegativeStock {
    fun alerts(plant: PlantId): List<StockAlert>
}
