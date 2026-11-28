package erp.stock

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Service
import java.util.UUID

data class Separation(val id:UUID,val quantity:Int,val consumed:Int,val cancelled:Boolean) {
    internal fun outstanding() = if(cancelled) 0 else quantity-consumed
}
data class AssemblyEffect(val used:Long,val reserved:Long)

/** O bloqueio da OS precede os das contas das peças. Toda modificação de uma separação participa da transação de origem. */
@Service
class AssemblyStock(private val db:JdbcTemplate) {
    private val mapper=RowMapper { r,_ -> Separation(r.getObject("id",UUID::class.java),r.getInt("quantity"),r.getInt("consumed"),r.getBoolean("cancelled")) }

    fun effects(plant:String):Map<UUID,AssemblyEffect> = db.query("""select c.part_id,sum(c.per_kit*s.consumed) used,
            sum(c.per_kit*case when s.cancelled then 0 else s.quantity-s.consumed end) reserved
        from assembly_separation_balance s join assembly_component c
          on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where s.plant_id=? group by c.part_id""",{r,_ ->
        r.getObject("part_id",UUID::class.java) to AssemblyEffect(r.getLong("used"),r.getLong("reserved"))
    },plant).toMap()

    fun forOrder(plant:String,order:UUID):List<Separation> =
        db.query("select * from assembly_separation_balance where plant_id=? and order_id=? order by created_at,id",mapper,plant,order)

    fun choices(plant:String,product:UUID,version:Int):Map<UUID,List<Separation>> =
        db.query("""select s.* from assembly_separation_balance s join production_order o
            on s.plant_id=o.plant_id and s.order_id=o.id where o.plant_id=? and o.product_id=? and o.version=?
            and o.closed_at is null order by s.created_at,s.id""",{r,n ->
            r.getObject("order_id",UUID::class.java) to mapper.mapRow(r,n)
        },plant,product,version).groupBy({it.first},{it.second})

    fun lockParts(plant:String,parts:Collection<UUID>) {
        for(part in parts.sorted()) db.update("""insert into piece_account(plant_id,part_id) values(?,?)
            on duplicate key update part_id=values(part_id)""",plant,part)
    }

    fun create(plant:String,order:UUID,key:UUID,quantity:Int,parts:Map<UUID,Int>,issuer:String,subject:String):Separation {
        db.update("insert into assembly_separation(plant_id,order_id,id,quantity,actor_issuer,actor_subject) values(?,?,?,?,?,?)",
            plant,order,key,quantity,issuer,subject)
        for((id,perKit) in parts) db.update("""insert into assembly_component(plant_id,order_id,separation_id,part_id,per_kit)
            values(?,?,?,?,?)""",plant,order,key,id,perKit)
        return Separation(key,quantity,0,false)
    }

    fun cancel(plant:String,order:UUID,key:UUID,issuer:String,subject:String) {
        db.update("""update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6),cancelled_issuer=?,cancelled_by=?
            where plant_id=? and order_id=? and id=? and not cancelled""",issuer,subject,plant,order,key)
    }

    fun close(plant:String,order:UUID) {
        db.update("""update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6)
            where plant_id=? and order_id=? and not cancelled""",plant,order)
    }

    /** A recontagem compromete apenas o acréscimo aprovado. Uma redução devolve até o volume que esta conferência consumiu das separações. */
    fun receive(plant:String,order:UUID,receipt:UUID,quantity:Int,changeInReceipt:Int=quantity) {
        val separations=forOrder(plant,order)
        if(separations.isEmpty()) return
        val assigned=db.query("""select separation_id,quantity from assembly_receipt where plant_id=? and order_id=? and receipt_id=?""",
            {r,_ -> r.getObject("separation_id",UUID::class.java) to r.getInt("quantity")},plant,order,receipt).toMap()
        val linked=assigned.values.sum()
        var delta=if(changeInReceipt<0) maxOf(changeInReceipt,-linked) else minOf(changeInReceipt,quantity-linked)
        val ordered=if(delta<0) separations.asReversed() else separations
        for(separation in ordered) {
            if(delta==0) break
            val before=assigned[separation.id] ?: 0
            val change=delta.coerceIn(-before,separation.outstanding())
            if(change!=0) {
                db.update("""insert into assembly_receipt(plant_id,order_id,separation_id,receipt_id,quantity) values(?,?,?,?,?)
                    on duplicate key update quantity=values(quantity)""",plant,order,separation.id,receipt,before+change)
                delta-=change
            }
        }
    }
}
