package erp.costs

import java.math.BigDecimal
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service

data class BoardAmount(val permission:String,val label:String,val value:String)

/** Reports recorded unit estimates and published channel settings for the requested orders, without assuming a sales channel. */
@Service
class BoardFinances(private val db:JdbcTemplate) {
    fun values(plant:String,orders:Map<UUID,UUID>):Map<UUID,List<BoardAmount>> {
        val amounts = mutableMapOf<UUID,MutableList<BoardAmount>>()
        fun add(id:UUID,key:String,label:String,value:String) {
            amounts.getOrPut(id) { mutableListOf() }.add(BoardAmount(key,label,value))
        }
        for (ids in orders.keys.chunked(250)) {
            val args = listOf<Any>(plant) + ids
            val slots = ids.joinToString(",") { "?" }
            val estimates = db.query("select order_id,estimated_unit_cost from internal_order_cost where plant_id=? and order_id in ($slots)",
                { row,_ -> row.getObject(1,UUID::class.java) to row.getBigDecimal(2) },*args.toTypedArray())
            for ((id,value) in estimates) add(id,"costs","Custo unitário estimado",currency(value.stripTrailingZeros().let { if(it.scale()<2) it.setScale(2) else it }))
        }
        val ordersByProduct = orders.entries.groupBy({ it.value },{ it.key })
        for (products in ordersByProduct.keys.chunked(250)) {
            val slots = products.joinToString(",") { "?" }
            val args = listOf<Any>(plant) + products
            val channels = db.query("""select p.product_id,c.name,p.reference_cents,c.commission_bp from product_channel_price p
                join sales_channel c on c.plant_id=p.plant_id and c.channel_id=p.channel_id
                where p.plant_id=? and p.product_id in ($slots) and c.active order by c.name,c.channel_id""",
                { row,_ -> Channel(row.getObject(1,UUID::class.java),row.getString(2),row.getBigDecimal(3),row.getBigDecimal(4)) },*args.toTypedArray())
            for (channel in channels) for (id in ordersByProduct.getValue(channel.product)) {
                channel.price?.let { add(id,"prices","Preço de referência · "+channel.name,currency(it.movePointLeft(2))) }
                channel.commission?.let { add(id,"margin","Comissão · "+channel.name,it.movePointLeft(2).stripTrailingZeros().toPlainString().replace('.',',')+"%") }
            }
        }
        return amounts
    }
    private fun currency(value:BigDecimal)="R$ "+value.toPlainString().replace('.',',')
    private data class Channel(val product:UUID,val name:String,val price:BigDecimal?,val commission:BigDecimal?)
}
