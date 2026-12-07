package erp.purchasing.adapters.persistence

import erp.purchasing.application.PurchaseQuery
import erp.purchasing.application.PurchaseRepository
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Search
import erp.shared.kernel.pageCursor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime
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

    override fun ofMaterials(plant: PlantId, materials: Set<UUID>): List<Purchase> = materials.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select * from material_purchase where plant_id=? and material_id in (${chunk.joinToString(",") { "?" }})" +
                " order by purchase_date desc,created_at desc,id desc",
            purchase,
            plant.value,
            *chunk.toTypedArray(),
        )
    }

    override fun latest(plant: PlantId, materials: Set<UUID>): List<Purchase> = materials.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select * from (select p.*,row_number() over (partition by material_id order by purchase_date desc,created_at desc,id desc) recency
                from material_purchase p where plant_id=? and material_id in (${chunk.joinToString(",") { "?" }})) p where recency=1""",
            purchase,
            plant.value,
            *chunk.toTypedArray(),
        )
    }

    override fun page(plant: PlantId, query: PurchaseQuery, cursor: String?): Page<Purchase> {
        val after = pageCursor(cursor, 3) { listOf(LocalDate.parse(it[0]), LocalDateTime.parse(it[1]), UUID.fromString(it[2])) }
        val sql = StringBuilder("select * from material_purchase where plant_id=?")
        val args = mutableListOf<Any>(plant.value)
        fun where(condition: String, value: Any?) {
            if (value == null) return
            sql.append(" and ").append(condition)
            args.add(value)
        }
        where("id=?", query.id)
        where("material_id=?", query.material)
        where("lower(supplier) like ?", query.supplier?.let { Search.contains(it.lowercase()) })
        where("purchase_date>=?", query.from)
        where("purchase_date<=?", query.until)
        if (after != null) {
            sql.append(" and (purchase_date,created_at,id)<(?,?,?)")
            args.addAll(after)
        }
        sql.append(" order by purchase_date desc,created_at desc,id desc limit ?")
        args.add(Page.SIZE + 1)
        val rows = db.query(
            sql.toString(),
            { row, n -> purchase.mapRow(row, n) to row.getObject("created_at", LocalDateTime::class.java) },
            *args.toTypedArray(),
        )
        return Page.ofKeyed(rows) { bought, created -> listOf(bought.date, created, bought.id) }
    }

    /** O fornecedor filtra como no histórico ([page]): sem diferenciar caixa e com `%` e `_` tratados como texto. */
    override fun ofMaterial(plant: PlantId, material: UUID, from: LocalDate, until: LocalDate, supplier: String?): List<Purchase> {
        val pattern = supplier?.let { Search.contains(it.lowercase()) }
        return db.query(
            """select * from material_purchase where plant_id=? and material_id=? and purchase_date between ? and ?
            and (? is null or lower(supplier) like ?) order by purchase_date desc,created_at desc,id desc""",
            purchase,
            plant.value,
            material,
            from,
            until,
            pattern,
            pattern,
        )
    }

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
