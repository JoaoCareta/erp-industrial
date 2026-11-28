package erp.stock

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

data class MaterialBalance(val materialId:UUID,val name:String,val unit:String,val physical:String,val reserved:String,
                           val available:String,val consumed:String) {
    val reorder get() = available.toBigDecimal() < consumed.toBigDecimal()
}
data class MaterialWindow(val rows:List<MaterialBalance>,val firstConsumptionAt:Instant?)
private data class LedgerSum(val physical:BigDecimal,val consumed:BigDecimal,val firstConsumptionAt:Instant?)

@Service
class MaterialBalances(private val stock:Stock,private val db:JdbcTemplate) {
    /** O físico inclui todo o extrato. Somente as baixas reais no intervalo (início, fim] compõem o consumo. */
    fun between(group:String,plant:String,start:Instant,end:Instant):MaterialWindow {
        val ledger=db.query("""select material_id,sum(quantity) physical,
                sum(case when consumption_at is not null then -quantity else 0 end) consumed,min(consumption_at) first_consumption_at
            from (select material_id,quantity,case when kind='consumption' and occurred_at>? and occurred_at<=?
                  then occurred_at end consumption_at from stock_movement where plant_id=?) movements group by material_id""",{r,_ ->
            r.getObject("material_id",UUID::class.java) to LedgerSum(r.getBigDecimal("physical"),r.getBigDecimal("consumed"),
                r.getObject("first_consumption_at",LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC))
        },LocalDateTime.ofInstant(start,ZoneOffset.UTC),LocalDateTime.ofInstant(end,ZoneOffset.UTC),plant).toMap()
        val held=db.query("""select material_id,sum(quantity-consumed-relinquished) reserved
            from stock_reservation where plant_id=? group by material_id""",{r,_ ->
            r.getObject("material_id",UUID::class.java) to r.getBigDecimal("reserved")
        },plant).toMap()
        fun display(n:BigDecimal)=n.stripTrailingZeros().toPlainString()
        val rows=stock.list(group,plant).map { item ->
            val physical=ledger[item.id]?.physical ?: BigDecimal.ZERO
            val consumed=ledger[item.id]?.consumed ?: BigDecimal.ZERO
            val reserved=held[item.id] ?: BigDecimal.ZERO
            MaterialBalance(item.id,item.name,item.unitCode,display(physical),display(reserved),display(physical-reserved),display(consumed))
        }
        return MaterialWindow(rows,ledger.values.mapNotNull { it.firstConsumptionAt }.minOrNull())
    }
}
