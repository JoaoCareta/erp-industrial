package erp.purchasing.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.purchasing.api.MaterialPriceChanged
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.purchasing.api.PurchaseRecorded
import erp.purchasing.api.PurchaseReversed
import erp.purchasing.domain.MaterialPrice
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseMath
import erp.purchasing.domain.PurchaseOrder
import erp.purchasing.domain.PurchaseSummary
import erp.shared.kernel.Actor
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import erp.shared.kernel.notFound
import erp.stock.api.MaterialStock
import erp.stock.api.PriceInUse
import erp.stock.api.PricesInUse
import erp.stock.api.StockMaterial
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Filtros do histórico de compras; nulos não filtram. [supplier] acha o texto em qualquer parte do fornecedor. */
data class PurchaseQuery(
    val id: UUID? = null,
    val material: UUID? = null,
    val supplier: String? = null,
    val from: LocalDate? = null,
    val until: LocalDate? = null,
)

interface PurchaseRepository {
    /** Compras dos [materials] na fábrica, da mais recente para a mais antiga, ainda sem a marca de estorno. */
    fun ofMaterials(plant: PlantId, materials: Set<UUID>): List<Purchase>

    /** A compra mais recente de cada um dos [materials], estornada ou não. */
    fun latest(plant: PlantId, materials: Set<UUID>): List<Purchase>

    /** Uma página do histórico, na ordem de [ofMaterials], só com as compras que atendem a [query]. */
    fun page(plant: PlantId, query: PurchaseQuery, cursor: String?): Page<Purchase>

    fun find(plant: PlantId, id: UUID): Purchase?

    /** Compras de um material no período, na mesma ordem de [ofMaterials]; com [supplier], só as do fornecedor que o contém. */
    fun ofMaterial(plant: PlantId, material: UUID, from: LocalDate, until: LocalDate, supplier: String?): List<Purchase>

    fun insert(plant: PlantId, order: PurchaseOrder, movement: UUID, reversal: UUID, actor: Actor)
}

/** O preço digitado de cada matéria-prima, um por fábrica. */
interface MaterialPriceRepository {
    fun stored(plant: PlantId, materials: Set<UUID>): Map<UUID, MaterialPrice>

    /** Grava o [price] no instante atual, no lugar do anterior. */
    fun store(plant: PlantId, material: UUID, price: Money, actor: Actor)
}

private const val PURCHASE_MISSING = "Compra ausente nesta fábrica"

/** Compras de matéria-prima: cada compra gera uma entrada no estoque e pode ser estornada uma única vez. */
@Service
class PurchaseService(
    private val purchases: PurchaseRepository,
    private val prices: MaterialPriceRepository,
    private val stock: MaterialStock,
    private val plants: PlantLock,
    private val calendar: PlantDirectory,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) : PurchasePrices,
    PricesInUse {
    fun history(plant: PlantId, query: PurchaseQuery, cursor: String?): Page<Purchase> {
        BusinessDate.ordered(query.from, query.until)
        return purchases.page(plant, query, cursor).map { markReversed(plant, it) }
    }

    /** A marca de estorno consulta só os movimentos das compras em mãos. */
    private fun markReversed(plant: PlantId, page: List<Purchase>): List<Purchase> {
        val reversed = stock.reversedMovements(plant, page.map { it.movementId })
        return page.map { it.copy(reversed = it.movementId in reversed) }
    }

    fun materials(group: GroupId, plant: PlantId): List<StockMaterial> = stock.list(group, plant)

    /** Mostra preços a quem vê o campo de preços de Compras; conta sem política gerenciada vê todos os campos. */
    fun showsPrices(scope: RecordScope) = scope.shows(Permission.PURCHASES_PRICES)

    /** Membros que o histórico omite de cada compra: sem o campo de preços, o valor (`amount`). */
    fun hiddenMembers(scope: RecordScope): List<String> = if (showsPrices(scope)) emptyList() else listOf("amount")

    fun summary(
        plant: PlantId,
        material: UUID,
        from: LocalDate,
        until: LocalDate,
        supplier: String?,
        scope: RecordScope,
    ): PurchaseSummary {
        BusinessDate.ordered(from, until)
        return PurchaseMath.summary(
            markReversed(plant, purchases.ofMaterial(plant, material, from, until, supplier)).filterNot { it.reversed },
            showsPrices(scope),
        ) { inUse(plant, material) }
    }

    override fun unitCosts(plant: PlantId, method: PriceMethod, materials: Set<UUID>): Map<UUID, UnitCost> = PurchaseMath.unitCosts(
        if (method == PriceMethod.LAST) lastPurchases(plant, materials) else standing(plant, materials),
        method,
        prices.stored(plant, materials),
        calendar.timeZone(plant),
    )

    /** O preço em uso contra a última compra não estornada (o método LAST), com a origem. */
    override fun inUse(plant: PlantId, material: UUID): PriceInUse? = PurchaseMath.inUse(
        lastPurchases(plant, setOf(material)).firstOrNull(),
        prices.stored(plant, setOf(material))[material],
        calendar.timeZone(plant),
    )

    /**
     * Grava o preço digitado sob o bloqueio da fábrica, que vem antes da leitura: dois pedidos iguais simultâneos gravam,
     * auditam e publicam uma vez só. Repetir o preço que já está em uso não grava, não audita e não publica
     * ([MaterialPrice.change]). Devolve o preço em uso, que pode continuar sendo o da compra (empate no mesmo dia).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun setPrice(group: GroupId, plant: PlantId, material: UUID, text: String, actor: Actor): PriceInUse {
        plants.lock(plant)
        stock.listed(group, plant, material) ?: notFound("Material ausente")
        val last = lastPurchases(plant, setOf(material)).firstOrNull()
        val zone = calendar.timeZone(plant)
        val current = prices.stored(plant, setOf(material))[material]
        MaterialPrice.change(current, text, last, zone)?.let { price ->
            prices.store(plant, material, price, actor)
            audit.record(actor, AuditedOperation.PURCHASE_PRICE_CHANGE, "$plant/$material", MaterialPrice.audited(current, price))
            events.publishEvent(MaterialPriceChanged(plant, material))
        }
        val price = PurchaseMath.inUse(last, prices.stored(plant, setOf(material))[material], zone)
        return checkNotNull(price) { "Preço gravado sem preço em uso" }
    }

    /** As compras não estornadas dos [materials], da mais recente para a mais antiga. */
    private fun standing(plant: PlantId, materials: Set<UUID>) =
        markReversed(plant, purchases.ofMaterials(plant, materials)).filterNot { it.reversed }

    /** A última compra de cada material vem do banco; só o material cuja última foi estornada relê o histórico. */
    private fun lastPurchases(plant: PlantId, materials: Set<UUID>): List<Purchase> {
        val (reversed, kept) = markReversed(plant, purchases.latest(plant, materials)).partition { it.reversed }
        return kept + standing(plant, reversed.map { it.materialId }.toSet())
    }

    /** O bloqueio da fábrica reserva a chave antes de gerar a entrada no estoque; uma repetição concorrente lê a compra gravada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun record(group: GroupId, plant: PlantId, order: PurchaseOrder, actor: Actor): Purchase {
        plants.lock(plant)
        find(plant, order.id)?.let {
            order.requireSameAs(it)
            return it
        }
        val movement = UUID.randomUUID()
        stock.receive(group, plant, order.materialId, movement, actor, order.quantity, order.unitId)
        purchases.insert(plant, order, movement, UUID.randomUUID(), actor)
        events.publishEvent(PurchaseRecorded(plant, order.id))
        return stored(plant, order.id)
    }

    /** O bloqueio da fábrica vem antes da leitura: dois estornos simultâneos auditam e publicam uma vez só. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverse(group: GroupId, plant: PlantId, id: UUID, actor: Actor): Purchase {
        plants.lock(plant)
        val purchase = stored(plant, id)
        if (!purchase.reversed) {
            stock.reverse(group, plant, purchase.materialId, purchase.reversalId, actor, purchase.movementId)
            audit.record(
                actor,
                AuditedOperation.PURCHASE_REVERSAL,
                "$plant/$id",
                "${purchase.quantity.value.toPlainString()} de ${purchase.supplier}",
            )
            events.publishEvent(PurchaseReversed(plant, id))
        }
        return stored(plant, id)
    }

    private fun find(plant: PlantId, id: UUID) = purchases.find(plant, id)?.let { markReversed(plant, listOf(it)).single() }

    private fun stored(plant: PlantId, id: UUID) = find(plant, id) ?: notFound(PURCHASE_MISSING)
}
