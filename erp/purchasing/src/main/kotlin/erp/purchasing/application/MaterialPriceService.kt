package erp.purchasing.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.engineering.api.CompositionCatalog
import erp.purchasing.api.MaterialPriceChanged
import erp.purchasing.domain.MaterialPrice
import erp.purchasing.domain.PurchaseMath
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.PriceInUse
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** O preço digitado de uma matéria-prima em Compras; o subproduto com ficha publicada tem o custo calculado e não aceita. */
@Service
class MaterialPriceService(
    private val purchases: PurchaseService,
    private val prices: MaterialPriceRepository,
    private val plants: PlantLock,
    private val calendar: PlantDirectory,
    private val compositions: CompositionCatalog,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Grava o preço digitado sob o bloqueio da fábrica, que vem antes da leitura: dois pedidos iguais simultâneos gravam,
     * auditam e publicam uma vez só. Repetir o preço que já está em uso não grava, não audita e não publica
     * ([MaterialPrice.change]). Devolve o preço em uso, que pode continuar sendo o da compra (empate no mesmo dia).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun setPrice(group: GroupId, plant: PlantId, material: UUID, text: String, actor: Actor): PriceInUse {
        plants.lock(plant)
        val last = purchases.lastPurchase(group, plant, material)
        MaterialPrice.requireTypable(compositions.compositions(group, setOf(material)).isNotEmpty())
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
}
