package erp.stock

import erp.engineering.MaterialReference
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

data class InternalReceipt(val id: UUID, val quantity: Int, val lost: Int, val actor: String, val receivedAt: String)
data class InternalUse(val orderId: UUID, val reportId: UUID, val movementId: UUID, val quantity: BigDecimal)

/** Registra conferências de intermediários e vincula cada consumo físico aos lotes internos ainda disponíveis. */
@Service
class InternalProductionStock(private val db: JdbcTemplate) {
    fun receipts(plant: String, order: UUID): List<InternalReceipt> = db.query(
        """select request_id,accepted,lost,display_actor,received_at from internal_receipt_author
           where plant_id=? and order_id=? order by received_at,request_id""",{r,_ ->
            InternalReceipt(r.getObject(1,UUID::class.java),r.getInt(2),r.getInt(3),r.getString(4),
                r.getObject(5,LocalDateTime::class.java).toInstant(ZoneOffset.UTC).toString())
        },plant,order)

    fun available(plant: String, material: UUID): BigDecimal = db.queryForObject(
        """select (select coalesce(sum(quantity),0) from stock_movement where plant_id=? and material_id=?)
            - (select coalesce(sum(quantity-consumed-relinquished),0) from stock_reservation where plant_id=? and material_id=?)""",
        BigDecimal::class.java,plant,material,plant,material)!!

    /** The caller holds the producing order lock and has checked the outstanding good and lost quantities. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun receive(plant: String, order: UUID, request: UUID, material: MaterialReference, quantity: Int, lost: Int,
                issuer: String, subject: String, actor: String) {
        val now = LocalDateTime.now(ZoneOffset.UTC)
        val movement = if (quantity > 0) {
            db.update("""insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
                values(?,?,?,?,?,?) on duplicate key update material_id=values(material_id)""",
                plant,material.id,material.code,material.name,material.unitId,material.unitCode)
            val savedUnit = db.queryForObject("select unit_id from stock_account where plant_id=? and material_id=? for update",
                UUID::class.java,plant,material.id)
            if (material.unitId != savedUnit)
                throw ResponseStatusException(HttpStatus.CONFLICT,"A unidade de estoque difere da unidade da ficha publicada")
            UUID.randomUUID().also {
                db.update("""insert into stock_movement(plant_id,material_id,request_id,kind,quantity,actor_issuer,actor_subject,occurred_at)
                    values(?,?,?,'internal',?,?,?,?)""",plant,material.id,it,quantity,issuer,subject,now)
            }
        } else null
        db.update("""insert into internal_receipt(plant_id,order_id,request_id,material_id,unit_id,accepted,lost,movement_id,
            actor_name,actor_subject,actor_issuer,received_at) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant,order,request,material.id,material.unitId,quantity,lost,movement,actor,subject,issuer,now)
    }

    private fun remainingLots(plant: String,material: UUID) = db.query(
        """select r.movement_id,r.accepted-coalesce((select sum(c.quantity) from internal_consumption c
                where c.plant_id=r.plant_id and c.receipt_movement=r.movement_id),0) as remainder
            from internal_receipt r join stock_movement m on m.plant_id=r.plant_id and m.request_id=r.movement_id
            where r.plant_id=? and r.material_id=? having remainder>0 order by m.sequence_id""",
        {r,_ -> r.getObject(1,UUID::class.java) to r.getBigDecimal(2)},plant,material)

    internal fun unspent(plant: String,material: UUID): BigDecimal = remainingLots(plant,material).sumOf { it.second }

    /** Sob o bloqueio da conta, vincula primeiro as entradas internas na ordem física do extrato. */
    internal fun linkConsumption(plant: String,material: UUID,consumption: UUID,quantity: BigDecimal) {
        var pending = quantity
        for ((receipt,available) in remainingLots(plant,material)) {
            val used = pending.min(available)
            db.update("insert into internal_consumption(plant_id,receipt_movement,consumption_movement,quantity) values(?,?,?,?)",
                plant,receipt,consumption,used)
            pending -= used
            if (pending.signum() == 0) break
        }
    }

    fun consumptions(plant: String,order: UUID): List<InternalUse> = db.query(
        """select m.order_id,m.report_id,m.request_id,sum(c.quantity) from internal_receipt r
            join internal_consumption c on c.plant_id=r.plant_id and c.receipt_movement=r.movement_id
            join stock_movement m on m.plant_id=c.plant_id and m.request_id=c.consumption_movement
            where r.plant_id=? and r.order_id=? group by m.sequence_id,m.order_id,m.report_id,m.request_id order by m.sequence_id""",
        {r,_ -> InternalUse(r.getObject(1,UUID::class.java),r.getObject(2,UUID::class.java),r.getObject(3,UUID::class.java),r.getBigDecimal(4))},
        plant,order)
}
