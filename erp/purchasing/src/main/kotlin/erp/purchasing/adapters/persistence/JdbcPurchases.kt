package erp.purchasing.adapters.persistence

import erp.purchasing.application.PurchaseQuery
import erp.purchasing.application.PurchaseRepository
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseOrder
import erp.purchasing.domain.PurchaseState
import erp.purchasing.domain.Purchased
import erp.shared.adapters.persistence.authors
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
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

/** A compra tem estorno: o mesmo de `Purchase.reversed`, pela visão `purchase_reversal`. */
private const val REVERSED =
    "exists(select 1 from purchase_reversal r where r.plant_id=material_purchase.plant_id and r.id=material_purchase.id)"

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

    /** Uma linha por material: a compra mais recente, com as somas de todas as efetivas dele ao lado. */
    override fun standing(plant: PlantId, materials: Set<UUID>): List<Purchased> = materials.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select * from (select material_purchase.*,
                row_number() over (partition by material_id order by purchase_date desc,created_at desc,id desc) recency,
                sum(quantity) over (partition by material_id) total_quantity,sum(amount) over (partition by material_id) total_amount
                from material_purchase where plant_id=? and material_id in (${chunk.joinToString(",") { "?" }}) and not $REVERSED) p
            where recency=1""",
            { row, n ->
                Purchased(
                    checkNotNull(purchase.mapRow(row, n)) { "Compra sem linha" },
                    Quantity.of(row.getBigDecimal("total_quantity")),
                    Money.of(row.getBigDecimal("total_amount")),
                )
            },
            plant.value,
            *chunk.toTypedArray(),
        )
    }

    override fun page(plant: PlantId, query: PurchaseQuery, cursor: String?): Page<Purchase> {
        val after = pageCursor(cursor, 3) { listOf(LocalDate.parse(it[0]), LocalDateTime.parse(it[1]), UUID.fromString(it[2])) }
        val (sql, args) = FilteredQuery("select * from material_purchase where plant_id=?", plant.value)
            .and("id=?", query.id)
            .and("material_id=?", query.material)
            .and(Search.like("supplier"), query.supplier?.let(Search::contains))
            .and("purchase_date>=?", query.from)
            .and("purchase_date<=?", query.until)
            .and("$REVERSED=?", query.state?.let { it == PurchaseState.REVERSED })
            .before("purchase_date,created_at,id", after)
            .page("purchase_date desc,created_at desc,id desc", Page.SIZE + 1)
        val rows = db.query(sql, { row, n -> purchase.mapRow(row, n) to row.getObject("created_at", LocalDateTime::class.java) }, *args)
        return Page.ofKeyed(rows) { bought, created -> listOf(bought.date, created, bought.id) }
    }

    /** O fornecedor filtra como no histórico ([page]): sem diferenciar caixa nem acento e com `%` e `_` tratados como texto. */
    override fun ofMaterial(plant: PlantId, material: UUID, from: LocalDate, until: LocalDate, supplier: String?): List<Purchase> {
        val pattern = supplier?.let(Search::contains)
        return db.query(
            """select * from material_purchase where plant_id=? and material_id=? and purchase_date between ? and ?
            and (? is null or ${Search.like("supplier")}) order by purchase_date desc,created_at desc,id desc""",
            purchase,
            plant.value,
            material,
            from,
            until,
            pattern,
            pattern,
        )
    }

    override fun byMovements(plant: PlantId, movements: Collection<UUID>): List<Purchase> =
        movements.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                "select * from material_purchase where plant_id=? and movement_id in (${chunk.joinToString(",") { "?" }})",
                purchase,
                plant.value,
                *chunk.toTypedArray(),
            )
        }

    override fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String> =
        db.authors("select id,display_actor from material_purchase_author", plant, ids)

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
