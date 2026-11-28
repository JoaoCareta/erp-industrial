package erp.planning

import erp.engineering.ProductionCatalog
import erp.engineering.ProductionSheet
import erp.production.ProductionOrders
import erp.stock.AssemblyStock
import erp.stock.MaterialBalance
import erp.stock.MaterialBalances
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

data class AssemblyOption(val productId:UUID,val productName:String,val version:Int,val kits:Long,val limitingParts:List<String>)
data class PartBalance(val physical:Long=0,val reserved:Long=0) {
    val free get() = physical-reserved
}
data class PlanningWeek(val asOf:Instant,val rows:List<MaterialBalance>,val expiresAt:Instant?)

@Service
class FactoryPlanning(private val sheets:ProductionCatalog,private val orders:ProductionOrders,private val assembly:AssemblyStock,
                      private val materials:MaterialBalances,private val db:JdbcTemplate) {
    fun week(group:String,plant:String,at:Instant):PlanningWeek {
        val usage=materials.between(group,plant,at.minus(168,ChronoUnit.HOURS),at)
        return PlanningWeek(at,usage.rows,usage.firstConsumptionAt?.plus(168,ChronoUnit.HOURS))
    }

    fun balances(group:String,plant:String):Map<UUID,PartBalance> {
        val completed=orders.completedParts(group,plant)
        val manual=db.query("""select part_id,sum(physical_delta) physical,sum(reserved_delta) reserved
            from piece_movement where plant_id=? group by part_id""",{r,_ ->
            r.getObject("part_id",UUID::class.java) to PartBalance(r.getLong("physical"),r.getLong("reserved"))
        },plant).toMap()
        val separations=assembly.effects(plant)
        return (completed.keys+manual.keys+separations.keys).associateWith { part ->
            val current=manual[part] ?: PartBalance()
            val separated=separations[part]
            PartBalance(completed.getOrDefault(part,0)+current.physical-(separated?.used ?: 0),
                current.reserved+(separated?.reserved ?: 0))
        }
    }

    fun capacity(group:String,plant:String,product:UUID,version:Int):Capacity =
        capacity(sheets.sheet(group,product,version),balances(group,plant))

    private fun capacity(sheet:ProductionSheet,balances:Map<UUID,PartBalance>):Capacity {
        val parts=sheet.pieces.map { piece ->
            val part=requireNotNull(piece.partId)
            val balance=balances[part] ?: PartBalance()
            PartCapacity(part,piece.name,piece.perKit,balance.physical,balance.reserved,balance.free,balance.free/piece.perKit)
        }
        return Capacity(parts.minOf { it.kits },parts)
    }

    /** Cada versão usa o mesmo saldo da fábrica. Somar os máximos contaria o estoque compartilhado mais de uma vez. */
    fun assembly(group:String,plant:String):List<AssemblyOption> {
        val balances=balances(group,plant)
        return sheets.sheets(group).filter { it.output==null }.map { sheet ->
            val capacity=capacity(sheet,balances)
            val product=sheet.product
            AssemblyOption(product.productId,product.name,product.version,capacity.kits,
                capacity.parts.filter { it.kits==capacity.kits }.map { it.name })
        }.sortedWith(compareBy({it.productName},{it.productId},{-it.version}))
    }
}
