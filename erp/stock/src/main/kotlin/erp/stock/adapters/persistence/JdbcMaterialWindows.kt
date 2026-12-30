package erp.stock.adapters.persistence

import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.StockAlert
import erp.stock.api.planning.ItemUse
import erp.stock.application.LedgerTotals
import erp.stock.application.MaterialWindows
import erp.stock.domain.MaterialTotals
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * As baixas (`m`) de uma janela (início, fim], cada uma com a devolução dela (`r`): há no máximo uma por baixa, e ela desconta no
 * instante da baixa, não no do estorno (Economia). O apontamento estornado sai da janela em que foi baixado.
 */
private const val USES_IN_THE_WINDOW = """stock_movement m left join stock_movement r on r.plant_id=m.plant_id
    and r.material_id=m.material_id and r.source_id=m.request_id and r.kind='return'
    where m.plant_id=? and m.kind='consumption' and m.occurred_at>? and m.occurred_at<=?"""

@Repository
class JdbcMaterialWindows(private val db: JdbcTemplate) : MaterialWindows {
    override fun totals(plant: PlantId, start: Instant, end: Instant, material: UUID?): Map<UUID, LedgerTotals> = db.query(
        """select a.material_id,a.physical,coalesce(u.consumed,0) consumed from stock_account a left join (
                select m.material_id,-sum(m.quantity+coalesce(r.quantity,0)) consumed from $USES_IN_THE_WINDOW
                and (? or m.material_id=?) group by m.material_id) u on u.material_id=a.material_id
            where a.plant_id=? and (? or a.material_id=?)""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to LedgerTotals(
                row.getBigDecimal("physical"),
                row.getBigDecimal("consumed"),
            )
        },
        plant.value,
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
        material == null,
        material,
        plant.value,
        material == null,
        material,
    ).toMap()

    override fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse> = db.query(
        "select m.material_id,m.occurred_at,-(m.quantity+coalesce(r.quantity,0)) quantity from $USES_IN_THE_WINDOW",
        { row, _ ->
            ItemUse(
                row.getObject("material_id", UUID::class.java),
                row.getObject("occurred_at", LocalDateTime::class.java).utc(),
                Quantity.of(row.getBigDecimal("quantity")),
            )
        },
        plant.value,
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
    )

    override fun reservedByMaterial(plant: PlantId, material: UUID?): Map<UUID, BigDecimal> = db.query(
        """select material_id,sum(remaining) reserved from stock_reservation
        where plant_id=? and remaining>0 and (? or material_id=?) group by material_id""",
        { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("reserved") },
        plant.value,
        material == null,
        material,
    ).toMap()

    /** O `limit` da existência do lançamento mantém a busca por conta: sem ele, o banco poderia ler o razão inteiro de uma vez. */
    override fun current(plant: PlantId): Map<UUID, MaterialTotals> = db.query(
        """select a.material_id,a.physical,coalesce(r.reserved,0) reserved,(select 1 from stock_movement m
                where m.plant_id=a.plant_id and m.material_id=a.material_id limit 1) is not null opened
            from stock_account a left join (select material_id,sum(remaining) reserved from stock_reservation
                where plant_id=? and remaining>0 group by material_id) r on r.material_id=a.material_id
            where a.plant_id=?""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to MaterialTotals(
                Quantity.of(row.getBigDecimal("physical")),
                Quantity.of(row.getBigDecimal("reserved")),
                row.getBoolean("opened"),
            )
        },
        plant.value,
        plant.value,
    ).toMap()

    override fun free(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal> =
        materials.distinct().chunked(IN_CHUNK).flatMap { db.freeBalances(plant, it).toList() }.toMap()

    override fun units(plant: PlantId, materials: Collection<UUID>): Map<UUID, UUID> = materials.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select material_id,unit_id from stock_account where plant_id=? and material_id in (${chunk.marks()})",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getObject(2, UUID::class.java) },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    /**
     * A OS é a da última baixa sem devolução. O índice é dirigido porque, sem ele, o banco segue a ordem da chave primária e percorre o
     * razão de todas as fábricas, do fim para o começo, até achar uma baixa do material (ADR 0046).
     */
    override fun negative(plant: PlantId): List<StockAlert> = db.query(
        """select a.material_id,a.material_name,a.unit_code,b.free,(select m.order_id
                from stock_movement m force index (stock_movement_page)
                where m.plant_id=a.plant_id and m.material_id=a.material_id and m.kind='consumption'
                and not exists (select 1 from stock_movement r where r.plant_id=m.plant_id and r.material_id=m.material_id
                    and r.kind='return' and r.source_id=m.request_id)
                order by m.sequence_id desc limit 1) order_id
            from (select material_id,sum(quantity) free from (
                select material_id,physical quantity from stock_account where plant_id=?
                union all
                select material_id,-remaining from stock_reservation where plant_id=? and remaining>0
            ) balance group by material_id having free<0) b
            join stock_account a on a.plant_id=? and a.material_id=b.material_id order by a.material_name,a.material_id""",
        { row, _ ->
            StockAlert(
                row.getObject("material_id", UUID::class.java),
                row.getString("material_name"),
                row.getString("unit_code"),
                Quantity.of(row.getBigDecimal("free")),
                row.getObject("order_id", UUID::class.java),
            )
        },
        plant.value,
        plant.value,
        plant.value,
    )
}
