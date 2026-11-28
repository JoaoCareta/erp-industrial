package erp.outsourcing

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.util.UUID

data class PendingLot(val shipmentId:UUID,val lotNumber:Long,val orderId:UUID,val orderNumber:Long,val quantity:Int,val pending:Int)
data class ServiceGroup(val partner:String,val unit:String,val lots:List<PendingLot>) {
    val openLots get() = lots.size
    val pending get() = lots.sumOf { it.pending.toLong() }
}

@Service
class PendingServices(private val db:JdbcTemplate) {
    fun rows(plant:String):List<ServiceGroup> {
        val shipments=db.query("""select b.*,o.number from external_lot_balance b join production_order o
            on o.plant_id=b.plant_id and o.id=b.order_id where b.plant_id=? and b.pending>0
            order by b.partner,b.contract_unit,o.number,b.id""",{r,_ ->
            val unit=if(r.getString("contract_unit")=="kit") "kit" else "peça"
            (r.getString("partner") to unit) to PendingLot(r.getObject("id",UUID::class.java),r.getLong("lot_number"),
                r.getObject("order_id",UUID::class.java),r.getLong("number"),r.getInt("quantity"),r.getInt("pending"))
        },plant)
        return shipments.groupBy({it.first},{it.second}).map { (group,lots) -> ServiceGroup(group.first,group.second,lots) }
    }
}
