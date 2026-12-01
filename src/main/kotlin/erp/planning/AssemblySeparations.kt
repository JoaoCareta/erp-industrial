package erp.planning

import erp.access.Access
import erp.engineering.ProductionCatalog
import erp.production.ProductionOrders
import erp.stock.AssemblyStock
import erp.stock.Separation
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import java.util.UUID

data class SeparateKits(val quantity:JsonNode)
data class AssemblyOrder(val orderId:UUID,val orderNumber:Long,val remaining:Int,val separations:List<Separation>)

@RestController
@RequestMapping("/api/units/{plant}/planning")
class AssemblySeparations(private val access:Access,private val orders:ProductionOrders,private val sheets:ProductionCatalog,
                          private val planning:FactoryPlanning,private val assembly:AssemblyStock,private val db:JdbcTemplate) {
    private fun conflict(reason:String):Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,reason)
    private fun authorize(jwt:Jwt,plant:String):String {
        access.check(jwt,"planning.read",plant)
        return access.check(jwt,"planning.write",plant)
    }
    private fun remaining(ordered:Int,received:Int,separations:List<Separation>) =
        ordered-received-separations.filterNot { it.cancelled }.sumOf { it.quantity-it.consumed }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    @erp.ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/orders")
    fun choices(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable product:UUID,@PathVariable version:Int):List<AssemblyOrder> {
        access.check(jwt,"planning.read",plant)
        val selections=assembly.choices(plant,product,version)
        return db.query("""select o.id,o.number,o.quantity,coalesce(sum(r.effective_quantity),0) received
            from production_order o left join finished_kit_receipt r on r.plant_id=o.plant_id and r.order_id=o.id
            where o.plant_id=? and o.product_id=? and o.version=? and o.released_at is not null and o.closed_at is null and o.stock_output is null
            group by o.id,o.number,o.quantity order by o.number desc""",{r,_ ->
            val id=r.getObject("id",UUID::class.java)
            val rows=selections[id].orEmpty()
            AssemblyOrder(id,r.getLong("number"),remaining(r.getInt("quantity"),r.getInt("received"),rows),rows)
        },plant,product,version)
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @erp.ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}")
    fun separate(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,
                 @PathVariable key:UUID,@RequestBody input:SeparateKits):Separation {
        val group=authorize(jwt,plant)
        val quantity=input.quantity
        require(quantity.isIntegralNumber && quantity.canConvertToInt() && quantity.intValue()>0)
        val kits=quantity.intValue()
        val order=orders.lock(plant,id)
        val selections=assembly.forOrder(plant,id)
        selections.firstOrNull { it.id==key }?.let {
            if(it.quantity!=kits) conflict("Chave já utilizada para outra quantidade")
            return it
        }
        val received=db.queryForObject("select coalesce(sum(effective_quantity),0) from finished_kit_receipt where plant_id=? and order_id=?",
            Int::class.java,plant,id)!!
        if(order.status!="released" || order.output!=null || kits>remaining(order.quantity,received,selections)) conflict("Confira o saldo a separar da OS")
        val legacy by lazy { sheets.sheet(group,order.productId,order.version).pieces }
        val parts=order.pieces.mapIndexed { index,piece ->
            val part=piece.partId ?: requireNotNull(legacy[index].partId)
            part to piece.perKit
        }.toMap()
        assembly.lockParts(plant,parts.keys)
        val balances=planning.balances(group,plant)
        for((index,entry) in parts.entries.withIndex()) {
            val free=balances[entry.key]?.free ?: 0
            if(free<kits.toLong()*entry.value) conflict("Saldo livre insuficiente para ${order.pieces[index].name}")
        }
        return assembly.create(plant,id,key,kits,parts,jwt.issuer.toString(),jwt.subject)
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @erp.ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}/cancellation")
    fun cancel(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,@PathVariable key:UUID):Separation {
        authorize(jwt,plant)
        orders.lock(plant,id)
        val row=assembly.forOrder(plant,id).find { it.id==key } ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if(!row.cancelled) assembly.cancel(plant,id,key,jwt.issuer.toString(),jwt.subject)
        return row.copy(cancelled=true)
    }
}
