package erp.sales

import erp.access.Access
import erp.ScopedProjection
import erp.stock.FinishedStock
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

data class DispatchInput(val date: LocalDate, val quantity: JsonNode)
data class CancellationInput(val date: LocalDate)
data class AdjustmentInput(val date: LocalDate, val quantity: JsonNode, val reason: String)
data class InspectionInput(val date: LocalDate, val good: JsonNode, val damaged: JsonNode, val reason: String)
data class SaleDispatch(val id: UUID, val date: LocalDate, val quantity: Int, val adjusted: Int, val inspected: Int)
private data class ReturnRecord(val kind: String, val date: LocalDate, val quantity: Int, val damaged: Int, val reason: String)

/** Expedições, ajustes comerciais e inspeções usam livros distintos. A reserva existe da confirmação até a expedição ou o cancelamento. */
@RestController
@RequestMapping("/api/units/{plant}/sales/{id}")
class SaleFulfillment(private val access: Access, private val db: JdbcTemplate, private val stock: FinishedStock) {
    private fun sale(plant: String, id: UUID, lock: Boolean = false): Sale {
        val sql = "select * from product_sale where plant_id=? and request_id=?" + if(lock) " for update" else ""
        return db.query(sql,saleMapper,plant,id).singleOrNull() ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }

    private fun authorize(jwt: Jwt, plant: String, action: String = "sales.write") {
        access.check(jwt,"sales.read",plant)
        access.check(jwt,action,plant)
    }

    private fun conflict(): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT,"Confira a data, a quantidade e a situação da venda")

    private fun shipments(plant: String, id: UUID) = db.query("""select d.id,d.event_date,d.quantity,
        coalesce(sum(case when e.kind='adjustment' then e.quantity end),0) as adjusted,
        coalesce(sum(case when e.kind='inspection' then e.quantity end),0) as inspected
        from sale_dispatch d left join sale_return_event e on e.plant_id=d.plant_id and e.sale_id=d.sale_id and e.dispatch_id=d.id
        where d.plant_id=? and d.sale_id=? group by d.id,d.event_date,d.quantity order by d.event_date,d.id""",
        { row,_ -> SaleDispatch(row.getObject("id",UUID::class.java),row.getObject("event_date",LocalDate::class.java),
            row.getInt("quantity"),row.getInt("adjusted"),row.getInt("inspected")) },plant,id)

    @ScopedProjection
    @GetMapping("/dispatches")
    fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID): List<SaleDispatch> {
        access.check(jwt,"sales.read",plant)
        sale(plant,id)
        return shipments(plant,id)
    }

    @PutMapping("/dispatches/{event}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun dispatch(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID,
                 @PathVariable event: UUID, @RequestBody input: DispatchInput): Sale {
        authorize(jwt,plant)
        val order=sale(plant,id,lock=true)
        val quantity=input.quantity.quantity(1)
        shipments(plant,id).find { it.id==event }?.let {
            if(it.date!=input.date || it.quantity!=quantity) conflict()
            return order
        }
        if(order.status!="confirmed" || input.date<order.date || quantity>order.quantity-order.shipped) conflict()
        stock.dispatchSale(plant,order.productId,quantity)
        db.update("""insert into sale_dispatch(plant_id,sale_id,id,event_date,quantity,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?)""",plant,id,event,input.date,quantity,jwt.subject,jwt.issuer.toString())
        db.update("update product_sale set shipped=shipped+? where plant_id=? and request_id=?",quantity,plant,id)
        return sale(plant,id)
    }

    @PutMapping("/cancellation")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun cancel(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID,
               @RequestBody input: CancellationInput): Sale {
        authorize(jwt,plant)
        val order=sale(plant,id,lock=true)
        if(order.status=="cancelled") {
            if(db.queryForObject("select cancelled_on from product_sale where plant_id=? and request_id=?",
                    LocalDate::class.java,plant,id)!=input.date) conflict()
            return order
        }
        if(input.date<order.date || order.shipped!=0) conflict()
        stock.cancelSale(plant,order.productId,order.quantity)
        db.update("update product_sale set cancelled_on=?,cancelled_by=?,cancelled_issuer=? where plant_id=? and request_id=?",
            input.date,jwt.subject,jwt.issuer.toString(),plant,id)
        return sale(plant,id)
    }

    @PutMapping("/dispatches/{dispatch}/adjustments/{event}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun adjust(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID,
               @PathVariable dispatch: UUID, @PathVariable event: UUID, @RequestBody input: AdjustmentInput): Sale {
        authorize(jwt,plant)
        return recordReturn(plant,id,dispatch,event,ReturnRecord("adjustment",input.date,input.quantity.quantity(1),0,input.reason.trim()),jwt)
    }

    @PutMapping("/dispatches/{dispatch}/inspections/{event}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun inspect(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID,
                @PathVariable dispatch: UUID, @PathVariable event: UUID, @RequestBody input: InspectionInput): Sale {
        authorize(jwt,plant,"stock.write")
        val good=input.good.quantity(0)
        val damaged=input.damaged.quantity(0)
        val quantity=good.toLong()+damaged
        require(quantity in 1..Int.MAX_VALUE.toLong()) { "Quantidade devolvida inválida" }
        return recordReturn(plant,id,dispatch,event,ReturnRecord("inspection",input.date,quantity.toInt(),damaged,input.reason.trim()),jwt)
    }

    private fun recordReturn(plant: String, id: UUID, dispatch: UUID, event: UUID, record: ReturnRecord, jwt: Jwt): Sale {
        require(record.reason.length in 1..500) { "Informe o motivo" }
        val order=sale(plant,id,lock=true)
        val shipment=shipments(plant,id).find { it.id==dispatch } ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val previous=db.query("""select * from sale_return_event where plant_id=? and sale_id=?
            and dispatch_id=? and kind=? and id=?""",{ row,_ ->
            ReturnRecord(row.getString("kind"),row.getObject("event_date",LocalDate::class.java),row.getInt("quantity"),
                row.getInt("damaged"),row.getString("reason"))
        },plant,id,dispatch,record.kind,event).singleOrNull()
        if(previous!=null) {
            if(previous!=record) conflict()
            return order
        }
        val inspected=record.kind=="inspection"
        val already=if(inspected) shipment.inspected else shipment.adjusted
        if(record.date<shipment.date || record.quantity>shipment.quantity-already) conflict()
        db.update("""insert into sale_return_event(plant_id,sale_id,dispatch_id,id,kind,event_date,quantity,damaged,
            reason,actor_subject,actor_issuer) values(?,?,?,?,?,?,?,?,?,?,?)""",plant,id,dispatch,event,record.kind,
            record.date,record.quantity,record.damaged,record.reason,jwt.subject,jwt.issuer.toString())
        if(inspected) stock.inspectReturn(plant,order.productId,record.quantity-record.damaged)
        val column=if(inspected) "inspected" else "adjusted"
        db.update("update product_sale set $column=$column+? where plant_id=? and request_id=?",record.quantity,plant,id)
        return sale(plant,id)
    }
}
