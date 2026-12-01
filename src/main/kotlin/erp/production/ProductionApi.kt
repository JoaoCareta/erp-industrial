package erp.production

import erp.ScopedProjection
import erp.access.Access
import erp.engineering.ProductionCatalog
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.JsonNode
import java.util.UUID

data class CreateOrder(val productId: UUID, val version: JsonNode, val quantity: JsonNode)
data class CloseOrder(val reason: String, val totalCost: String? = null)

internal fun JsonNode.integerAtLeast(minimum: Int): Int {
    require(isIntegralNumber && canConvertToInt() && intValue() >= minimum) { "Informe um número inteiro a partir de $minimum" }
    return intValue()
}
internal fun Jwt.orderActor() = OrderActor(issuer.toString(),subject)

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ProductionApi(private val access: Access, private val orders: ProductionOrders, private val catalog: ProductionCatalog, private val visibility:ProductionVisibility) {
    @ScopedProjection
    @GetMapping("/products") fun products(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String) =
        catalog.products(access.check(jwt,"production.read",plant))

    @ScopedProjection
    @GetMapping fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String): List<ProductionOrder> {
        val filter = visibility.projection(plant,access.scope(jwt,"orders.open",plant),"orders")
        return orders.list(plant).mapNotNull(filter::order)
    }
    @ScopedProjection
    @GetMapping("/{id}") fun detail(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID): ProductionOrder {
        val filter = visibility.projection(plant,access.scope(jwt,"orders.open",plant),"orders")
        return filter.order(orders.get(plant,id)) ?: unavailableOrder()
    }
    @ScopedProjection
    @PutMapping("/{id}") fun create(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String,
                                    @PathVariable id: UUID, @RequestBody input: CreateOrder): ProductionOrder {
        val filter = visibility.projection(plant,access.unitScope(jwt,"orders.open",plant),"orders")
        val group = access.check(jwt,"production.create",plant)
        return filter.fullOrder(orders.create(group,plant,id,input.productId,input.version.integerAtLeast(1),input.quantity.integerAtLeast(1),jwt.orderActor()))
    }
    @ScopedProjection
    @PutMapping("/{id}/closure") fun close(@AuthenticationPrincipal jwt: Jwt,@PathVariable plant: String,
        @PathVariable id: UUID,@RequestBody input: CloseOrder): ProductionOrder {
        val reading = access.unitScope(jwt,"orders.open",plant)
        access.check(jwt,"production.close",plant)
        if (orders.get(plant,id).output != null && !reading.allowsField("orders.data.costs")) unavailableStage()
        val filter = visibility.projection(plant,reading,"orders")
        return filter.fullOrder(orders.close(plant,id,jwt.orderActor(),Reason(input.reason).checked(),input.totalCost))
    }
    @ScopedProjection
    @PutMapping("/{id}/release") fun release(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID): ProductionOrder {
        val filter = visibility.projection(plant,access.unitScope(jwt,"orders.open",plant),"orders")
        access.check(jwt,"production.release",plant)
        return filter.fullOrder(orders.release(plant,id,jwt.orderActor()))
    }
}
