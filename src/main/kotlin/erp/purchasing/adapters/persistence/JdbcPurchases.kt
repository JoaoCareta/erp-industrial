package erp.purchasing.adapters.persistence

import erp.purchasing.application.PurchaseRepository
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcPurchases(private val db: JdbcTemplate) : PurchaseRepository {
    private val purchase = RowMapper { row, _ ->
        Purchase(
            id = row.getObject("id", UUID::class.java),
            materialId = row.getObject("material_id", UUID::class.java),
            unitId = row.getObject("unit_id", UUID::class.java),
            quantity = Quantity.of(row.getBigDecimal("quantity")),
            amount = Money.of(row.getBigDecimal("amount")),
            date = row.getObject("purchase_date", LocalDate::class.java),
            supplier = row.getString("supplier"),
            movementId = row.getObject("movement_id", UUID::class.java),
            reversalId = row.getObject("reversal_id", UUID::class.java),
            reversed = false,
        )
    }

    override fun all(plant: PlantId): List<Purchase> =
        db.query("select * from material_purchase where plant_id=? order by purchase_date desc,created_at desc,id", purchase, plant.value)

    override fun ofMaterial(plant: PlantId, material: UUID, from: LocalDate, until: LocalDate): List<Purchase> = db.query(
        """select * from material_purchase where plant_id=? and material_id=? and purchase_date between ? and ?
        order by purchase_date desc,created_at desc,id""",
        purchase,
        plant.value,
        material,
        from,
        until,
    )

    override fun find(plant: PlantId, id: UUID): Purchase? =
        db.query("select * from material_purchase where plant_id=? and id=?", purchase, plant.value, id).singleOrNull()

    override fun insert(plant: PlantId, order: PurchaseOrder, movement: UUID, reversal: UUID, actor: Actor) = with(order) {
        db.update(
            """insert into material_purchase(plant_id,id,material_id,unit_id,movement_id,reversal_id,purchase_date,supplier,
            quantity,amount,actor_subject,actor_issuer) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, materialId, unitId, movement, reversal,
            date, supplier, quantity.value, amount.amount, actor.subject, actor.issuer,
        )
        Unit
    }
}
