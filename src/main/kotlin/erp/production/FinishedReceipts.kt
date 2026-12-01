package erp.production

import erp.access.Access
import erp.costs.InternalOrderCosts
import erp.engineering.MaterialReference
import erp.stock.AssemblyStock
import erp.stock.FinishedStock
import erp.stock.InternalProductionStock
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.util.UUID

data class CheckedKits(val quantity: JsonNode,val lost: JsonNode? = null)
data class FinishedBalance(val received: Int,val remaining: Int,val stock: BigDecimal,val lost: Int = 0)
private fun receiptConflict(): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT,"Confira a liberação, o saldo da OS e o lote informado")

@Service
class KitReceipts(private val orders: ProductionOrders,private val finished: FinishedStock,
                  private val db: JdbcTemplate,private val assembly: AssemblyStock) {
    fun balance(plant: String,order: ProductionOrder): FinishedBalance {
        val received = db.queryForObject("select coalesce(sum(effective_quantity),0) from finished_kit_receipt where plant_id=? and order_id=?",
            Int::class.java,plant,order.id)!!
        return FinishedBalance(received,order.quantity-received,finished.balance(plant,order.productId).available.toBigDecimal())
    }

    /** Entradas internas e entregas externas de kits compartilham o mesmo limite e bloqueio da OS. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun receiveKits(plant: String,id: UUID,requestId: UUID,quantity: Int,actor: OrderActor,actorName: String,
                    fromExternalReturn: Boolean = true): FinishedBalance {
        val order = orders.lock(plant,id)
        if (order.output != null || quantity < 1) receiptConflict()
        val current = balance(plant,order)
        val previous = db.queryForList("select quantity from finished_kit_receipt where plant_id=? and order_id=? and request_id=?",
            Int::class.java,plant,id,requestId).singleOrNull()
        if (previous == quantity) return current
        if (previous != null || order.status != "released" || quantity > current.remaining) receiptConflict()
        if (!fromExternalReturn && quantity > current.remaining - orders.outstandingExternalKits(plant,id)) receiptConflict()
        db.update("""insert into finished_kit_receipt(plant_id,order_id,request_id,quantity,effective_quantity,actor_name,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",plant,id,requestId,quantity,quantity,actorName,actor.subject,actor.issuer)
        assembly.receive(plant,id,requestId,quantity)
        finished.receive(plant,order.productId,quantity)
        return balance(plant,order)
    }
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders/{id}/finished-receipts")
class FinishedReceipts(private val access: Access,private val orders: ProductionOrders,private val kits: KitReceipts,
                       private val stock: InternalProductionStock,private val costs: InternalOrderCosts) {
    private fun balance(plant: String,order: ProductionOrder): FinishedBalance {
        val output = order.output ?: return kits.balance(plant,order)
        val receipts = stock.receipts(plant,order.id)
        val received = receipts.sumOf { it.quantity }
        val lost = receipts.sumOf { it.lost }
        return FinishedBalance(received,order.quantity-received-lost,stock.available(plant,output.materialId),lost)
    }

    @erp.ScopedProjection
    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun get(@AuthenticationPrincipal jwt: Jwt,@PathVariable plant: String,@PathVariable id: UUID): FinishedBalance {
        access.check(jwt,"production.read",plant)
        return balance(plant,orders.get(plant,id))
    }

    /** A ficha fixada na OS define o destino da conferência. Apenas unidades aprovadas entram no estoque. */
    @erp.ScopedProjection
    @PutMapping("/{requestId}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun receive(@AuthenticationPrincipal jwt: Jwt,@PathVariable plant: String,@PathVariable id: UUID,
                @PathVariable requestId: UUID,@RequestBody input: CheckedKits): FinishedBalance {
        access.check(jwt,"production.read",plant)
        val actor = access.actorName(jwt,"production.receive",plant)
        val order = orders.lock(plant,id)
        val lost = input.lost?.integerAtLeast(0) ?: 0
        val output = order.output
        if (output == null) {
            require(lost == 0) { "Perdas nesta conferência exigem um intermediário na ficha" }
            return kits.receiveKits(plant,id,requestId,input.quantity.integerAtLeast(1),jwt.orderActor(),actor,fromExternalReturn=false)
        }
        val quantity = input.quantity.integerAtLeast(0)
        val checked = quantity.toLong() + lost
        require(checked > 0) { "Informe a quantidade aprovada ou a perda da conferência" }
        val entries = stock.receipts(plant,id)
        entries.find { it.id == requestId }?.let {
            if (it.quantity != quantity || it.lost != lost) receiptConflict()
            return balance(plant,order)
        }
        if (order.status != "released" || checked + entries.sumOf { it.quantity.toLong()+it.lost } > order.quantity) receiptConflict()
        costs.requireEstimate(plant,id)
        val material = MaterialReference(output.materialId,output.materialCode,output.materialName,output.unitId,output.unitCode)
        stock.receive(plant,id,requestId,material,quantity,lost,jwt.issuer.toString(),jwt.subject,actor)
        return balance(plant,order)
    }
}
