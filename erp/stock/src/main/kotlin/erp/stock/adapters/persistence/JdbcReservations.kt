package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalUse
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.ReservationRelease
import erp.stock.application.InternalLots
import erp.stock.application.LedgerTotals
import erp.stock.application.MaterialAccounts
import erp.stock.application.MaterialWindows
import erp.stock.application.NewMovement
import erp.stock.application.Reservations
import erp.stock.domain.InternalLot
import erp.stock.domain.StockAccount
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcReservations(private val db: JdbcTemplate) : Reservations {
    override fun insert(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal) {
        db.update(
            "insert into stock_reservation(plant_id, material_id, order_id, quantity) values(?,?,?,?)",
            plant.value,
            material,
            order,
            quantity,
        )
    }

    override fun consume(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal) = db.update(
        """update stock_reservation set consumed=consumed+?
            where plant_id=? and material_id=? and order_id=? and quantity-consumed-relinquished >= ?""",
        quantity,
        plant.value,
        material,
        order,
        quantity,
    ) > 0

    override fun relinquishRemaining(plant: PlantId, material: UUID, order: UUID) {
        db.update(
            "update stock_reservation set relinquished=quantity-consumed where plant_id=? and material_id=? and order_id=?",
            plant.value,
            material,
            order,
        )
    }
}
