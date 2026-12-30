package erp

import erp.access.api.PlantLock
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedProduct
import erp.production.application.NewOrder
import erp.production.application.OrderCreated
import erp.production.application.OrderCreation
import erp.production.application.OrderRepository
import erp.production.domain.ProductionOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.context.ApplicationEventPublisher
import java.lang.reflect.Proxy
import java.time.Instant
import java.util.UUID

/**
 * ADR 0010: a repetição da criação só lê a OS que já existe. Gravar de novo travaria a OS depois da fábrica, na ordem
 * contrária à da remessa a terceiros, que trava a OS e depois numera o lote na fábrica.
 */
@Tag("unit")
class OrderCreationTest {
    private val group = GroupId("grupo")
    private val plant = PlantId("fabrica")
    private val order = UUID.randomUUID()
    private val product = UUID.randomUUID()
    private val steps = mutableListOf<String>()
    private val stored = mutableMapOf<UUID, ProductionOrder>()

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    private val orders = object : OrderRepository by unused() {
        override fun find(plant: PlantId, id: UUID, lock: Boolean) = stored[id]

        override fun required(plant: PlantId, id: UUID, lock: Boolean) = checkNotNull(stored[id]) { "OS sem gravar" }

        override fun insertIfAbsent(order: NewOrder) {
            steps += "insert"
            stored[order.id] = with(order) {
                ProductionOrder(
                    id, 1, productId, productCode, productName, version, quantity, Instant.EPOCH, null, pieces, materials,
                )
            }
        }
    }

    private val catalog = object : ProductionCatalog by unused() {
        override fun lockSheet(group: GroupId, product: UUID, version: Int) =
            ProductionSheet(PublishedProduct(product, "CH", "Chalé", version), emptyList(), emptyList(), emptyMap())
    }

    private val creation = OrderCreation(
        orders,
        catalog,
        PlantLock { steps += "plant" },
        ApplicationEventPublisher { steps += (it as OrderCreated).javaClass.simpleName },
    )

    private fun create(quantity: Int = 10) = creation.create(group, plant, order, product, 1, quantity, Actor("emissor", "pessoa"))

    @Test fun repeatingTheCreationOnlyReadsTheOrder() {
        val created = create()
        assertEquals(listOf("plant", "insert", "OrderCreated"), steps)
        assertEquals(created, create())
        assertEquals(listOf("plant", "insert", "OrderCreated", "plant"), steps)
    }

    @Test fun anotherContentUnderTheSameKeyIsRefused() {
        create()
        steps.clear()
        val refused = assertThrows<DomainError.Conflict> { create(quantity = 11) }
        assertEquals("Esta chave de OS já foi usada com outros dados", refused.message)
        assertEquals(listOf("plant"), steps)
    }
}
