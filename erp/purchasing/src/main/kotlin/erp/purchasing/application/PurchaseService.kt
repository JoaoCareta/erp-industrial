package erp.purchasing.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.access.api.auditSegment
import erp.engineering.api.PricedMaterials
import erp.engineering.api.StockCatalog
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.purchasing.api.PurchaseRecorded
import erp.purchasing.api.PurchaseReversed
import erp.purchasing.api.UnitPrice
import erp.purchasing.domain.MaterialPrice
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseMath
import erp.purchasing.domain.PurchaseOrder
import erp.purchasing.domain.PurchaseState
import erp.purchasing.domain.PurchaseSummary
import erp.shared.kernel.Actor
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import erp.stock.api.MaterialStock
import erp.stock.api.MaterialUnits
import erp.stock.api.PriceInUse
import erp.stock.api.PurchaseOrigin
import erp.stock.api.PurchaseOrigins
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
    val state: PurchaseState? = null,
)

interface PurchaseRepository {
    /** Compras dos [materials] na fábrica, da mais recente para a mais antiga, ainda sem a marca de estorno. */
    fun ofMaterials(plant: PlantId, materials: Set<UUID>): List<Purchase>

    /** A compra mais recente de cada um dos [materials], estornada ou não. */
    fun latest(plant: PlantId, materials: Set<UUID>): List<Purchase>

    /** Uma página do histórico, na ordem de [ofMaterials], só com as compras que atendem a [query]. */
    fun page(plant: PlantId, query: PurchaseQuery, cursor: String?): Page<Purchase>

    /** O nome de quem registrou cada compra dos [ids]; a sem conta conhecida fica fora. */
    fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String>

    fun find(plant: PlantId, id: UUID): Purchase?

    /** Compras de um material no período, na mesma ordem de [ofMaterials]; com [supplier], só as do fornecedor que o contém. */
    fun ofMaterial(plant: PlantId, material: UUID, from: LocalDate, until: LocalDate, supplier: String?): List<Purchase>

    fun insert(plant: PlantId, order: PurchaseOrder, movement: UUID, reversal: UUID, actor: Actor)

    /** As compras cuja entrada no estoque está entre [movements], em lotes. */
    fun byMovements(plant: PlantId, movements: Collection<UUID>): List<Purchase>
}

/** A compra de cada entrada que o extrato do Estoque mostra (Dia na fábrica, A1-23). */
@Service
class StockPurchaseOrigins(private val purchases: PurchaseRepository) : PurchaseOrigins {
    @Transactional(readOnly = true)
    override fun of(plant: PlantId, movements: Collection<UUID>): Map<UUID, PurchaseOrigin> =
        purchases.byMovements(plant, movements).associate { it.movementId to PurchaseOrigin(it.id, it.supplier, it.date) }
}

/** O preço digitado de cada matéria-prima, um por fábrica. */
interface MaterialPriceRepository {
    fun stored(plant: PlantId, materials: Set<UUID>): Map<UUID, MaterialPrice>

    /** O [material] tem preço digitado em alguma fábrica. */
    fun typed(material: UUID): Boolean

    /** Grava o [price] no instante atual, no lugar do anterior. */
    fun store(plant: PlantId, material: UUID, price: Money, actor: Actor)
}

/** O preço digitado vale por unidade do material; o Cadastro recusa trocá-la. */
@Service
class TypedMaterialPrices(private val prices: MaterialPriceRepository) : PricedMaterials {
    override fun priced(material: UUID) = prices.typed(material)
}

private const val PURCHASE_MISSING = "Compra ausente nesta fábrica"

/** A marca de estorno consulta só os movimentos das compras em mãos. */
private fun MaterialStock.markReversed(plant: PlantId, page: List<Purchase>): List<Purchase> {
    val reversed = reversedMovements(plant, page.map { it.movementId })
    return page.map { it.copy(reversed = it.movementId in reversed) }
}

/** O preço de Compras: o de cada método para os outros contextos e o em uso, pela compra não estornada e pelo preço digitado. */
@Service
class PurchasePriceQuery(
    private val purchases: PurchaseRepository,
    private val prices: MaterialPriceRepository,
    private val stock: MaterialStock,
    private val units: MaterialUnits,
    private val calendar: PlantDirectory,
) : PurchasePrices {
    override fun unitCosts(group: GroupId, plant: PlantId, method: PriceMethod, materials: Set<UUID>): Map<UUID, UnitPrice> {
        val typed = prices.stored(plant, materials)
        return PurchaseMath.unitCosts(
            if (method == PriceMethod.LAST) lastPurchases(plant, materials) else standing(plant, materials),
            method,
            typed,
            if (typed.isEmpty()) emptyMap() else units.units(group, plant, typed.keys),
            calendar.timeZone(plant),
        )
    }

    /** O preço em uso contra a última compra não estornada (o método LAST), com a origem. */
    fun inUse(plant: PlantId, material: UUID): PriceInUse? = PurchaseMath.inUse(
        lastPurchases(plant, setOf(material)).firstOrNull(),
        prices.stored(plant, setOf(material))[material],
        calendar.timeZone(plant),
    )

    /** A última compra não estornada de [material], que precisa estar na lista de materiais da fábrica. */
    fun lastPurchase(group: GroupId, plant: PlantId, material: UUID): Purchase? {
        stock.listed(group, plant, material) ?: notFound("Material ausente")
        return lastPurchases(plant, setOf(material)).firstOrNull()
    }

    /** A unidade em que o preço digitado de [material] vale na fábrica. */
    fun unit(group: GroupId, plant: PlantId, material: UUID): UUID = units.units(group, plant, setOf(material)).getValue(material)

    /** As compras não estornadas dos [materials], da mais recente para a mais antiga. */
    private fun standing(plant: PlantId, materials: Set<UUID>) =
        stock.markReversed(plant, purchases.ofMaterials(plant, materials)).filterNot { it.reversed }

    /** A última compra de cada material vem do banco; só o material cuja última foi estornada relê o histórico. */
    private fun lastPurchases(plant: PlantId, materials: Set<UUID>): List<Purchase> {
        val (reversed, kept) = stock.markReversed(plant, purchases.latest(plant, materials)).partition { it.reversed }
        return kept + standing(plant, reversed.map { it.materialId }.toSet())
    }
}

/** Compras de matéria-prima: cada compra gera uma entrada no estoque e pode ser estornada uma única vez. */
@Service
class PurchaseService(
    private val purchases: PurchaseRepository,
    private val stock: MaterialStock,
    private val catalog: StockCatalog,
    private val plants: PlantLock,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /** Com [people], cada compra diz quem a registrou (achado 18 do manual). */
    fun history(plant: PlantId, query: PurchaseQuery, cursor: String?, people: Boolean): Page<Purchase> {
        BusinessDate.ordered(query.from, query.until)
        return purchases.page(plant, query, cursor).map { page ->
            val authors = if (people) purchases.authors(plant, page.map { it.id }) else emptyMap()
            stock.markReversed(plant, page).map { it.copy(actorName = authors[it.id]) }
        }
    }

    /** Mostra preços a quem vê o campo de preços de Compras; conta sem política gerenciada vê todos os campos. */
    fun showsPrices(scope: RecordScope) = scope.shows(Permission.PURCHASES_PRICES)

    /** Os campos protegidos que o histórico omite de cada compra: o de preços, para quem não o vê. */
    fun hiddenFields(scope: RecordScope): Set<Permission> = if (showsPrices(scope)) emptySet() else setOf(Permission.PURCHASES_PRICES)

    fun summary(
        plant: PlantId,
        material: UUID,
        from: LocalDate,
        until: LocalDate,
        supplier: String?,
        scope: RecordScope,
        inUse: () -> PriceInUse?,
    ): PurchaseSummary {
        BusinessDate.ordered(from, until)
        return PurchaseMath.summary(
            stock.markReversed(plant, purchases.ofMaterial(plant, material, from, until, supplier)).filterNot { it.reversed },
            showsPrices(scope),
            inUse,
        )
    }

    /**
     * O bloqueio da fábrica reserva a chave antes de gerar a entrada no estoque; uma repetição concorrente lê a compra gravada.
     * Só matéria-prima se compra ([PurchaseOrder.requireRaw]), e a regra vale para todo caminho que registra compra.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun record(group: GroupId, plant: PlantId, order: PurchaseOrder, actor: Actor): Purchase {
        plants.lock(plant)
        order.requireRaw(catalog.intermediateProducts(group))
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
            val balance = stock.reverse(group, plant, purchase.materialId, purchase.reversalId, actor, purchase.movementId)
            // O histórico de acessos não lê o catálogo: o alvo leva o nome do material (dia na fábrica, R1-10).
            val material = catalog.find(group, purchase.materialId)?.name.orEmpty()
            audit.record(
                actor,
                AuditedOperation.PURCHASE_REVERSAL,
                "$plant/$id/${auditSegment(material)}",
                purchase.reversalReason(balance.unitCode),
            )
            events.publishEvent(PurchaseReversed(plant, id))
        }
        return stored(plant, id)
    }

    private fun find(plant: PlantId, id: UUID) = purchases.find(plant, id)?.let { stock.markReversed(plant, listOf(it)).single() }

    private fun stored(plant: PlantId, id: UUID) = find(plant, id) ?: notFound(PURCHASE_MISSING)
}
