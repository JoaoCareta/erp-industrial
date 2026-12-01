package erp.outsourcing

import erp.access.Access
import erp.ScopedProjection
import erp.production.ProductionOrders
import erp.production.KitReceipts
import erp.production.OrderActor
import erp.engineering.StockCatalog
import erp.stock.Stock
import erp.stock.Actor
import erp.stock.MovementKind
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

data class ShipmentInput(val orderId:UUID,val pieceIndex:JsonNode? = null,val partner:String,val date:LocalDate,val quantity:JsonNode,
                         val unitPrice:String,val contractUnit:String="piece")
data class ReturnInput(val date:LocalDate,val returned:JsonNode,val lost:JsonNode,val note:String)
data class SupplementInput(val date:LocalDate,val quantity:JsonNode,val note:String)
data class DispatchPiece(val name:String)
data class DispatchOrder(val id:UUID,val number:Long,val productName:String,val pieces:List<DispatchPiece>)
data class Delivery(val id:UUID,val date:LocalDate,val returned:Int,val lost:Int,val note:String,val kitReceiptId:UUID?=null)
data class Supplement(val id:UUID,val date:LocalDate,val quantity:Int,val note:String)
/** O saldo físico acompanha perdas e complementos. A obrigação dos novos contratos se encerra após receber todas as unidades contratadas. */
data class Shipment(val id:UUID,val orderId:UUID,val pieceIndex:Int,val piece:String,val number:Long,val partner:String,val date:LocalDate,
                    val quantity:Int,val unitPrice:String?,val deliveries:List<Delivery>,val contractUnit:String,
                    val releasedOn:LocalDate?,val supplements:List<Supplement>,val lotNumber:Long,val releaseOnCompletion:Boolean) {
    val delivered get()=deliveries.sumOf { it.returned }
    val withPartner get()=quantity.toLong()-delivered-deliveries.sumOf { it.lost.toLong() }+supplements.sumOf { it.quantity.toLong() }
    val pending get()=if(releaseOnCompletion) quantity.toLong()-delivered else withPartner
    val remaining get()=withPartner
    val serviceOnReturned get()=unitPrice?.toBigDecimal()?.multiply(delivered.toBigDecimal())?.toPlainString()
}
private fun JsonNode.count(min:Int):Int {
    require(isIntegralNumber && canConvertToInt() && intValue()>=min)
    return intValue()
}
@RestController
@RequestMapping("/api/units/{plant}/outsourcing")
class Outsourcing(private val access:Access,private val orders:ProductionOrders,private val db:JdbcTemplate,
                  private val catalog:StockCatalog,private val stock:Stock,private val receipts:KitReceipts) {
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"Confira a remessa, a data e a quantidade pendente")
    private fun records(plant:String,id:UUID?=null):List<Shipment> {
        val where=if(id==null) "" else " and s.id=?"
        val events=if(id==null) "" else " and shipment_id=?"
        val args=if(id==null) arrayOf<Any>(plant) else arrayOf<Any>(plant,id)
        val deliveries=db.query("select * from external_return where plant_id=?"+events+" order by received,id",{row,_->
            row.getObject("shipment_id",UUID::class.java) to Delivery(row.getObject("id",UUID::class.java),
                row.getObject("received",LocalDate::class.java),row.getInt("returned"),row.getInt("lost"),
                row.getString("note"),row.getObject("kit_receipt_id",UUID::class.java))
        },*args).groupBy({it.first},{it.second})
        val supplements=db.query("select * from external_supplement where plant_id=?"+events+" order by supplied,id",{row,_->
            row.getObject("shipment_id",UUID::class.java) to Supplement(row.getObject("id",UUID::class.java),
                row.getObject("supplied",LocalDate::class.java),row.getInt("quantity"),row.getString("note"))
        },*args).groupBy({it.first},{it.second})
        val orderIndex=if(id==null) orders.list(plant).associateBy { it.id } else emptyMap()
        return db.query("select s.* from external_shipment s where s.plant_id=?"+where+" order by s.shipped desc,s.lot_number desc",{r,_->
            val key=r.getObject("id",UUID::class.java)
            val orderId=r.getObject("order_id",UUID::class.java)
            val order=orderIndex[orderId] ?: orders.get(plant,orderId)
            val index=r.getInt("piece_index")
            val unit=r.getString("contract_unit")
            val name=if(unit=="kit") order.productName else order.pieces[index].name
            Shipment(key,orderId,index,name,order.number,r.getString("partner"),r.getObject("shipped",LocalDate::class.java),r.getInt("quantity"),
                r.getBigDecimal("unit_price").toPlainString(),deliveries[key].orEmpty(),unit,
                r.getObject("release_date",LocalDate::class.java),supplements[key].orEmpty(),r.getLong("lot_number"),r.getBoolean("release_on_completion"))
        },*args)
    }
    @ScopedProjection
    @GetMapping("/orders") fun choices(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):List<DispatchOrder> {
        authorize(jwt,plant)
        return orders.list(plant).filter { it.status=="released" }.map { o ->
            DispatchOrder(o.id,o.number,o.productName,o.pieces.map { DispatchPiece(it.name) })
        }
    }
    @ScopedProjection
    @GetMapping @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun list(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):List<Shipment> {
        val scope=access.unitScope(jwt,"outsourcing.read",plant)
        // Unit price and recognized service value reveal each other for a known quantity.
        val money=scope.legacy || (scope.allowsField("outsourcing.data.costs") && scope.allowsField("outsourcing.data.prices"))
        return records(plant).map { if (money) it else it.copy(unitPrice=null) }
    }
    private fun authorize(jwt:Jwt,plant:String):String {
        access.check(jwt,"outsourcing.read",plant)
        return access.check(jwt,"outsourcing.write",plant)
    }
    @PutMapping("/{key}") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun dispatch(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable key:UUID,@RequestBody input:ShipmentInput):Shipment {
        val group=authorize(jwt,plant)
        val order=orders.lock(plant,input.orderId)
        require(input.contractUnit in setOf("piece","kit")) { "Unidade de contrato inválida" }
        val kit=input.contractUnit=="kit"
        val index=if(kit) -1 else requireNotNull(input.pieceIndex) { "Selecione a peça" }.count(0)
        val piece=if(kit) null else order.pieces.getOrNull(index) ?: throw IllegalArgumentException("Peça ausente da OS")
        val qty=input.quantity.count(1)
        val partner=input.partner.trim()
        require(partner.length in 1..160 && input.unitPrice.matches(Regex("""\d{1,13}(\.\d{1,2})?""")))
        val price=input.unitPrice.toBigDecimal().setScale(2).toPlainString()
        records(plant,key).singleOrNull()?.let {
            if(it.orderId!=order.id || it.pieceIndex!=index || it.quantity!=qty || it.date!=input.date ||
                it.partner!=partner || it.unitPrice!=price || it.contractUnit!=input.contractUnit) conflict()
            return it
        }
        val capacity=if(kit) {
            val pending=db.queryForObject("select coalesce(sum(pending),0) from external_lot_balance where plant_id=? and order_id=? and contract_unit='kit'",
                Long::class.java,plant,order.id)!!
            receipts.balance(plant,order).remaining-pending
        } else {
            val outstanding=db.queryForObject("""select coalesce(sum(b.pending),0) from external_lot_balance b join external_shipment s
                on s.plant_id=b.plant_id and s.id=b.id where s.plant_id=? and s.order_id=? and s.piece_index=?""",
                Long::class.java,plant,order.id,index)!!
            order.quantity.toLong()*requireNotNull(piece).perKit-outstanding
        }
        if(order.status!="released" || qty>capacity || (kit && order.output!=null)) conflict()
        // Keep the material identity stable through catalog renames and partial returns.
        val matches=if(piece==null) emptyList() else catalog.list(group).filter { it.name.equals(piece.name,ignoreCase=true) }
        if(matches.size>1) throw ResponseStatusException(HttpStatus.CONFLICT,"Há materiais homônimos para esta peça")
        val material=matches.singleOrNull()
        db.update("insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,actor_subject,actor_issuer,material_id,material_unit,contract_unit) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            plant,key,order.id,index,partner,input.date,qty,price,jwt.subject,jwt.issuer.toString(),material?.id,material?.unitId,input.contractUnit)
        return records(plant,key).single()
    }
    @PutMapping("/{key}/returns/{event}") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun receive(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable key:UUID,@PathVariable event:UUID,@RequestBody input:ReturnInput):Shipment {
        val group=authorize(jwt,plant)
        val s=lockedShipment(plant,key)
        val row=Delivery(event,input.date,input.returned.count(0),input.lost.count(0),input.note.trim())
        require(row.note.length in 1..500 && row.returned.toLong()+row.lost>0)
        s.deliveries.find { it.id==event }?.let { if(it.copy(kitReceiptId=null)!=row) conflict();return s }
        if(row.date<s.date || !covers(s,row.date,row.returned.toLong()+row.lost,physical=true)) conflict()
        val kit=s.contractUnit=="kit"
        val movement = if(row.returned>0 && !kit) {
            db.query("select material_id,material_unit from external_shipment where plant_id=? and id=? and material_id is not null",
                { r,_ -> r.getObject(1,UUID::class.java) to r.getObject(2,UUID::class.java) },plant,key).singleOrNull()?.let { (material,unit) ->
                val id=UUID.randomUUID()
                stock.record(group,plant,material,id,MovementKind.receipt,Actor(jwt.issuer.toString(),jwt.subject),row.returned.toBigDecimal(),unit)
                id
            }
        } else null
        val receipt = if(kit && row.returned>0) {
            val receiptId=UUID.randomUUID()
            receipts.receiveKits(plant,s.orderId,receiptId,row.returned,OrderActor(jwt.issuer.toString(),jwt.subject),
                access.actorName(jwt,"outsourcing.write",plant))
            receiptId
        } else null
        db.update("""insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer,
            stock_movement_id,kit_order_id,kit_receipt_id) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant,key,event,row.date,row.returned,row.lost,row.note,jwt.subject,jwt.issuer.toString(),movement,receipt?.let { s.orderId },receipt)
        if(s.delivered+row.returned==s.quantity) {
            val completed=maxOf(row.date,s.deliveries.filter { it.returned>0 }.maxOfOrNull { it.date } ?: row.date)
            db.update("""update external_shipment set release_date=?,release_event=? where plant_id=? and id=?
                and release_on_completion and release_event is null""",completed,event,plant,key)
        }
        return records(plant,key).single()
    }

    private fun lockedShipment(plant:String,key:UUID):Shipment {
        val orderId=db.queryForList("select order_id from external_shipment where plant_id=? and id=?",UUID::class.java,plant,key).singleOrNull()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        orders.lock(plant,orderId)
        return records(plant,key).single()
    }

    /** Um lançamento retroativo preserva, em cada dia, tanto o físico com o terceiro como as perdas ainda a repor. */
    private fun covers(s:Shipment,date:LocalDate,quantity:Long,physical:Boolean):Boolean {
        val changes=sortedMapOf<LocalDate,Long>()
        fun add(day:LocalDate,delta:Long) { changes[day]=(changes[day] ?: 0L)+delta }
        s.deliveries.forEach { add(it.date,if(physical) -it.returned.toLong()-it.lost else it.lost.toLong()) }
        s.supplements.forEach { add(it.date,if(physical) it.quantity.toLong() else -it.quantity.toLong()) }
        add(date,-quantity)
        var balance=if(physical) s.quantity.toLong() else 0L
        return changes.values.all { change -> balance+=change; balance>=0 }
    }

    @PutMapping("/{key}/supplements/{event}") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun supplement(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable key:UUID,@PathVariable event:UUID,
                   @RequestBody input:SupplementInput):Shipment {
        authorize(jwt,plant)
        val s=lockedShipment(plant,key)
        val row=Supplement(event,input.date,input.quantity.count(1),input.note.trim())
        require(row.note.length in 1..500)
        s.supplements.find { it.id==event }?.let { if(it!=row) conflict();return s }
        if(!s.releaseOnCompletion || row.date<s.date || !covers(s,row.date,row.quantity.toLong(),physical=false)) conflict()
        db.update("""insert into external_supplement(plant_id,shipment_id,id,supplied,quantity,note,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",plant,key,event,input.date,row.quantity,row.note,jwt.subject,jwt.issuer.toString())
        return records(plant,key).single()
    }
}
