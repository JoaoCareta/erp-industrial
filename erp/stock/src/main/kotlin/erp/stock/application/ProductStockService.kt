package erp.stock.application

import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.CatalogLookup
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockItemReference
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import erp.stock.domain.FinishedAdjustment
import erp.stock.domain.FinishedAdjustmentEntry
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Produto da lista do estoque com o saldo dele na fábrica, o mesmo de [InventoryProduct]. */
data class ListedProduct(@get:JsonUnwrapped val item: StockItemReference, @get:JsonUnwrapped val balance: KitBalance)

/** O saldo do produto, os produtos intermediários da ficha vigente dele e uma página dos ajustes do estoque. */
data class InventoryProduct(
    @get:JsonUnwrapped val balance: KitBalance,
    val intermediateProducts: List<StockItemReference>,
    val adjustments: Page<FinishedAdjustmentEntry>,
)

/** As leituras do produto acabado na tela do Estoque. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class ProductStockQuery(
    private val finished: FinishedStock,
    private val accounts: FinishedAccounts,
    private val adjustments: FinishedAdjustments,
    private val catalog: StockCatalog,
) {
    fun products(group: GroupId, plant: PlantId): List<ListedProduct> {
        val listed = references(group, plant)
        val balances = finished.balances(plant, listed.map { it.id })
        return listed.map { ListedProduct(it, balances.getValue(it.id)) }
    }

    private fun references(group: GroupId, plant: PlantId, product: UUID? = null): List<StockItemReference> =
        catalog.finishedProducts(group, accounts.products(plant, product), product)

    /** O nome de quem ajustou só aparece para quem vê `stock.data.people`. */
    fun balance(scope: RecordScope, plant: PlantId, product: UUID, after: String?): InventoryProduct {
        if (references(scope.group, plant, product).isEmpty()) notFound("Produto ausente")
        val intermediate = catalog.intermediateProducts(scope.group)
        val used = catalog.materialUses(scope.group, product).map { it.input }.filter { it.id in intermediate }
        val people = scope.shows(Permission.STOCK_PEOPLE)
        val shown = adjustments.page(plant, product, after).map { page -> page.map { it.copy(actorName = it.actorName.takeIf { people }) } }
        return InventoryProduct(finished.balance(plant, product), used, shown)
    }
}

/** O ajuste do produto acabado pelo administrador (ADR 0055). */
@Service
class FinishedAdjustmentService(
    private val catalog: CatalogLookup,
    private val stock: FinishedStock,
    private val adjustments: FinishedAdjustments,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /** Com a conta travada: a repetição da mesma chave não grava, e o físico que já mudou recusa. O inventário inicial não muda. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun adjust(group: GroupId, plant: PlantId, adjustment: FinishedAdjustment, actor: Actor) {
        val product = catalog.product(group, adjustment.productId)
        stock.lock(plant, listOf(product.id))
        if (adjustment.repeats(adjustments.find(plant, adjustment.id))) return
        adjustment.to.requireSeen(stock.balance(plant, product.id).physical)
        adjustments.insert(plant, adjustment, actor)
        audit.record(actor, StockOperation.STOCK_ADJUST, "$plant/${product.id}/${adjustment.id}", adjustment.detail(product.name))
        events.publishEvent(FinishedAdjusted(plant, product.id))
    }
}
