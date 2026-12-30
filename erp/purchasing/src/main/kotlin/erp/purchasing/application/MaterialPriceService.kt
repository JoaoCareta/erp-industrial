package erp.purchasing.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.StockCatalog
import erp.purchasing.api.MaterialPriceChanged
import erp.purchasing.domain.MaterialPrice
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseMath
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import erp.stock.api.PriceInUse
import erp.stock.api.PricesInUse
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * O preço em uso que Compras e o Estoque mostram. O produto intermediário com ficha publicada tem o custo calculado em Custos: não aceita
 * preço digitado nem mostra um preço de Compras em uso.
 */
@Service
class MaterialPriceQuery(private val purchases: PurchasePriceQuery, private val compositions: CompositionCatalog) : PricesInUse {
    override fun inUse(group: GroupId, plant: PlantId, material: UUID): PriceInUse? =
        MaterialPrice.inUse(calculated(group, material)) { purchases.inUse(plant, material) }

    private fun calculated(group: GroupId, material: UUID) = compositions.compositions(group, setOf(material)).isNotEmpty()

    /** A última compra não estornada do [material], que precisa aceitar preço digitado e estar na [unit] do pedido. */
    fun typable(group: GroupId, plant: PlantId, material: UUID, unit: UUID): Purchase? {
        val last = purchases.lastPurchase(group, plant, material)
        MaterialPrice.requireTypable(calculated(group, material))
        MaterialPrice.requireUnit(unit, purchases.unit(group, plant, material))
        return last
    }
}

/** O preço digitado de uma matéria-prima em Compras. */
@Service
class MaterialPriceService(
    private val query: MaterialPriceQuery,
    private val prices: MaterialPriceRepository,
    private val plants: PlantLock,
    private val calendar: PlantDirectory,
    private val catalog: StockCatalog,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Grava o preço digitado sob o bloqueio da fábrica, que vem antes da leitura: dois pedidos iguais simultâneos gravam,
     * auditam e publicam uma vez só. Repetir o preço que já está em uso não grava, não audita e não publica
     * ([MaterialPrice.change]). Devolve o preço em uso, que pode continuar sendo o da compra (empate no mesmo dia).
     * O preço vale por [unit], a unidade que a tela mostrava. O cadastro fica travado antes de conferi-la, como na entrada do
     * estoque: a troca da unidade espera o preço gravado e é recusada, ou termina antes e recusa o preço.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun setPrice(group: GroupId, plant: PlantId, material: UUID, unit: UUID, text: String, actor: Actor): PriceInUse {
        plants.lock(plant)
        // O histórico de acessos não lê o catálogo: o motivo leva o nome do material. Material fora do cadastro não ganha preço.
        val name = catalog.lockForReceipt(group, material)?.name ?: notFound("Material ausente")
        val last = query.typable(group, plant, material, unit)
        val zone = calendar.timeZone(plant)
        val current = prices.stored(plant, setOf(material))[material]
        MaterialPrice.change(current, text, last, zone)?.let { price ->
            prices.store(plant, material, price, actor)
            audit.record(actor, AuditedOperation.PURCHASE_PRICE_CHANGE, "$plant/$material", MaterialPrice.audited(name, current, price))
            events.publishEvent(MaterialPriceChanged(plant, material))
        }
        val price = PurchaseMath.inUse(last, prices.stored(plant, setOf(material))[material], zone)
        return checkNotNull(price) { "Preço gravado sem preço em uso" }
    }
}
