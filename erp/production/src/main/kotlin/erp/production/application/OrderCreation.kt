package erp.production.application

import erp.access.api.PlantLock
import erp.engineering.api.ProductionCatalog
import erp.production.api.OrderView
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Criação da OS a partir da ficha publicada. */
@Service
class OrderCreation(
    private val orders: OrderRepository,
    private val catalog: ProductionCatalog,
    private val plants: PlantLock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * A chave de criação é o UUID escolhido pelo cliente. A OS fixa materiais e roteiro antes da liberação. O bloqueio
     * da fábrica (o mesmo da numeração) vem antes de procurar a OS: duas criações iguais publicam `OrderCreated` uma vez. Só a
     * OS nova lê a ficha, recusa a versão excluída ([ProductionCatalog.lockSheet]) e grava: a repetição só lê a que já existe,
     * porque gravar de novo travaria a OS depois da fábrica, na ordem contrária à da remessa a terceiros (ADR 0010).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(group: GroupId, plant: PlantId, id: UUID, productId: UUID, version: Int, quantity: Int, actor: Actor): OrderView {
        plants.lock(plant)
        val created = orders.find(plant, id, lock = false) == null
        if (created) {
            val sheet = catalog.lockSheet(group, productId, version)
            orders.insertIfAbsent(
                NewOrder(
                    plant, id, productId, version, quantity, sheet.product.code, sheet.product.name, sheet.orderMaterials(quantity),
                    sheet.orderPieces(), sheet.orderOutput(), actor, sheet.productSteps, sheet.orderBundleLines(),
                ),
            )
        }
        val order = orders.required(plant, id)
        order.requireCreatedWith(productId, version, quantity)
        if (created) events.publishEvent(OrderCreated(plant, id))
        return order.view()
    }
}
