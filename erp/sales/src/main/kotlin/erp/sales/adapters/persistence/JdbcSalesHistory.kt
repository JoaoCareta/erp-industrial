package erp.sales.adapters.persistence

import erp.planning.api.DaySale
import erp.planning.api.SalesHistory
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

/** As unidades vendidas por produto e data comercial, sem a venda cancelada (a convenção do Painel, `sales_shift_event`). */
@Repository
class JdbcSalesHistory(private val db: JdbcTemplate) : SalesHistory {
    override fun sold(plant: PlantId, from: LocalDate, until: LocalDate): List<DaySale> = db.query(
        """select product_id,sale_date,sum(quantity) units from product_sale
            where plant_id=? and sale_date between ? and ? and cancelled_on is null group by product_id,sale_date""",
        { row, _ ->
            DaySale(row.getObject("product_id", UUID::class.java), row.getObject("sale_date", LocalDate::class.java), row.getLong("units"))
        },
        plant.value,
        from,
        until,
    )
}
