package erp.outsourcing.adapters.persistence

import erp.outsourcing.application.ExternalLotRepository
import erp.outsourcing.application.PendingBalance
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.shared.kernel.Actor
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcExternalLots(private val db: JdbcTemplate) : ExternalLotRepository {
    override fun lots(plant: PlantId, id: UUID?): List<ExternalLot> {
        val lot = if (id == null) "" else " and id=?"
        val event = if (id == null) "" else " and shipment_id=?"
        val args = listOfNotNull<Any>(plant.value, id).toTypedArray()
        val deliveries = db.query("select * from external_return where plant_id=?$event order by received,id", { row, _ ->
            row.getObject("shipment_id", UUID::class.java) to Delivery(
                row.getObject("id", UUID::class.java),
                row.getObject("received", LocalDate::class.java),
                row.getInt("returned"),
                row.getInt("lost"),
                row.getString("note"),
                row.getObject("kit_receipt_id", UUID::class.java),
            )
        }, *args).groupBy({ it.first }, { it.second })
        val supplements = db.query("select * from external_supplement where plant_id=?$event order by supplied,id", { row, _ ->
            row.getObject("shipment_id", UUID::class.java) to Supplement(
                row.getObject("id", UUID::class.java),
                row.getObject("supplied", LocalDate::class.java),
                row.getInt("quantity"),
                row.getString("note"),
            )
        }, *args).groupBy({ it.first }, { it.second })
        return db.query("select * from external_shipment where plant_id=?$lot order by shipped desc,lot_number desc", { row, _ ->
            val key = row.getObject("id", UUID::class.java)
            val material = row.getObject("material_id", UUID::class.java)
            val unit = row.getObject("material_unit", UUID::class.java)
            ExternalLot(
                key, row.getObject("order_id", UUID::class.java), row.getInt("piece_index"), row.getString("partner"),
                row.getObject("shipped", LocalDate::class.java), row.getInt("quantity"), Money.of(row.getBigDecimal("unit_price")),
                stored<ContractUnit>(row.getString("contract_unit")), row.getObject("release_date", LocalDate::class.java),
                deliveries[key].orEmpty(), supplements[key].orEmpty(), row.getLong("lot_number"), row.getBoolean("release_on_completion"),
                if (material != null && unit != null) ReturnTarget(material, unit) else null,
            )
        }, *args)
    }

    override fun orderOf(plant: PlantId, shipment: UUID): UUID? = db.queryForList(
        "select order_id from external_shipment where plant_id=? and id=?",
        UUID::class.java,
        plant.value,
        shipment,
    ).singleOrNull()

    override fun pendingKits(plant: PlantId, order: UUID): Long = db.queryForObject(
        "select coalesce(sum(pending),0) from external_lot_balance where plant_id=? and order_id=? and contract_unit='kit'",
        Long::class.java,
        plant.value,
        order,
    )!!

    override fun returnedKits(plant: PlantId, order: UUID): Long = db.queryForObject(
        "select coalesce(sum(returned),0) from external_return where plant_id=? and kit_order_id=? and kit_receipt_id is not null",
        Long::class.java,
        plant.value,
        order,
    )!!

    override fun pendingPieces(plant: PlantId, order: UUID, pieceIndex: Int): Long = db.queryForObject(
        """select coalesce(sum(b.pending),0) from external_lot_balance b join external_shipment s
        on s.plant_id=b.plant_id and s.id=b.id where s.plant_id=? and s.order_id=? and s.piece_index=?""",
        Long::class.java,
        plant.value,
        order,
        pieceIndex,
    )!!

    override fun pending(plant: PlantId): List<PendingBalance> =
        db.query("select * from external_lot_balance where plant_id=? and pending>0", {
                row,
                _,
            ->
            PendingBalance(
                row.getObject("id", UUID::class.java),
                row.getLong("lot_number"),
                row.getObject("order_id", UUID::class.java),
                row.getString("partner"),
                stored<ContractUnit>(row.getString("contract_unit")),
                row.getInt("quantity"),
                row.getInt("pending"),
            )
        }, plant.value)

    override fun insert(plant: PlantId, id: UUID, dispatch: Dispatch, target: ReturnTarget?, actor: Actor) {
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,actor_subject,
            actor_issuer,material_id,material_unit,contract_unit) values(?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, dispatch.orderId, dispatch.pieceIndex, dispatch.partner, dispatch.date, dispatch.quantity,
            dispatch.unitPrice.amount, actor.subject, actor.issuer, target?.material, target?.unit, dispatch.unit.key,
        )
    }

    override fun insert(plant: PlantId, shipment: UUID, delivery: Delivery, movement: UUID?, kitOrder: UUID?, actor: Actor) {
        db.update(
            """insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer,
            stock_movement_id,kit_order_id,kit_receipt_id) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, shipment, delivery.id, delivery.date, delivery.returned, delivery.lost, delivery.note, actor.subject, actor.issuer,
            movement, kitOrder, delivery.kitReceiptId,
        )
    }

    override fun release(plant: PlantId, shipment: UUID, on: LocalDate, event: UUID) {
        db.update(
            "update external_shipment set release_date=?,release_event=? where plant_id=? and id=? and release_event is null",
            on,
            event,
            plant.value,
            shipment,
        )
    }

    override fun insert(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor) {
        db.update(
            """insert into external_supplement(plant_id,shipment_id,id,supplied,quantity,note,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",
            plant.value, shipment, supplement.id, supplement.date, supplement.quantity, supplement.note,
            actor.subject, actor.issuer,
        )
    }
}
