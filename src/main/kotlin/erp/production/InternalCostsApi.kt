package erp.production

import erp.access.Access
import erp.ScopedProjection
import erp.costs.InternalEstimate
import erp.costs.InternalOrderCosts
import erp.costs.InternalValuation
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@RestController
@RequestMapping("/api/units/{plant}/costs/internal-orders/{id}")
class InternalCostsApi(private val access: Access,private val orders: ProductionOrders,private val costs: InternalOrderCosts) {
    private fun requireInternal(order: ProductionOrder) {
        if (order.output == null) throw ResponseStatusException(HttpStatus.NOT_FOUND,"A OS não abastece um intermediário")
    }

    private fun authorize(jwt:Jwt,plant:String) {
        if (!access.managed(jwt,plant)) { access.check(jwt,"costs.read",plant); return }
        val scope = access.unitScope(jwt,"orders.open",plant)
        if (!scope.allowsField("orders.data.costs")) throw ResponseStatusException(HttpStatus.FORBIDDEN)
    }
    @ScopedProjection
    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun read(@AuthenticationPrincipal jwt: Jwt,@PathVariable plant: String,@PathVariable id: UUID): InternalValuation {
        authorize(jwt,plant)
        requireInternal(orders.get(plant,id))
        return costs.value(plant,id)
    }

    @ScopedProjection
    @PutMapping("/estimate")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun estimate(@AuthenticationPrincipal jwt: Jwt,@PathVariable plant: String,@PathVariable id: UUID,
                 @RequestBody input: InternalEstimate): InternalValuation {
        authorize(jwt,plant)
        access.check(jwt,"production.close",plant)
        val order = orders.lock(plant,id)
        requireInternal(order)
        costs.estimate(plant,id,input,order.closedAt != null,jwt.issuer.toString(),jwt.subject)
        return costs.value(plant,id)
    }
}
