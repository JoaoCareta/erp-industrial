package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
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
import erp.stock.application.ReportConsumption
import erp.stock.application.Reservations
import erp.stock.domain.ConsumptionDraw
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

/** O que uma baixa tirou além da reserva e do livre. */
private const val BEYOND_FREE = "-m.quantity-m.from_reserve-coalesce(m.from_free,0)"

/** O mesmo na conta da reserva inicial, sem a perda do encerramento. */
private const val BEYOND_FREE_BUT_CLOSURE = "case when m.report_id=m.order_id then -coalesce(m.from_free,0) else $BEYOND_FREE end"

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

    /** A reserva que só nasceu do livre (a quantidade toda veio dele) é apagada; a outra perde o livre e recupera o baixado. */
    override fun releaseDraw(plant: PlantId, material: UUID, order: UUID, draw: ConsumptionDraw): Boolean = db.update(
        "delete from stock_reservation where plant_id=? and material_id=? and order_id=? and quantity=? and consumed>=?",
        plant.value,
        material,
        order,
        draw.fromFree,
        draw.reserved,
    ) == 1 ||
        db.update(
            """update stock_reservation set quantity=quantity-?, consumed=consumed-?
            where plant_id=? and material_id=? and order_id=? and quantity>=? and consumed>=?""",
            draw.fromFree,
            draw.reserved,
            plant.value,
            material,
            order,
            draw.fromFree,
            draw.reserved,
        ) == 1

    override fun unreturned(plant: PlantId, order: UUID, report: UUID): List<ReportConsumption> = db.query(
        // A baixa de antes da V14 não guardou a origem: saiu inteira da reserva, a única forma aceita até a V13.
        """select m.request_id,m.material_id,-m.quantity,coalesce(m.from_reserve,-m.quantity),coalesce(m.from_free,0),
            -m.quantity-coalesce(m.from_reserve,-m.quantity)-coalesce(m.from_free,0) from stock_movement m
            where m.plant_id=? and m.order_id=? and m.report_id=? and m.kind='consumption' and not exists(
                select 1 from stock_movement x where x.plant_id=m.plant_id and x.material_id=m.material_id and x.source_id=m.request_id)""",
        { row, _ ->
            ReportConsumption(
                row.getObject(1, UUID::class.java),
                row.getObject(2, UUID::class.java),
                row.getBigDecimal(3),
                ConsumptionDraw(row.getBigDecimal(4), row.getBigDecimal(5), row.getBigDecimal(6)),
            )
        },
        plant.value,
        order,
        report,
    )

    override fun relinquishRemaining(plant: PlantId, material: UUID, order: UUID) {
        db.update(
            "update stock_reservation set relinquished=quantity-consumed where plant_id=? and material_id=? and order_id=?",
            plant.value,
            material,
            order,
        )
    }

    override fun relinquish(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal) = db.update(
        """update stock_reservation set relinquished=relinquished+?
            where plant_id=? and material_id=? and order_id=? and quantity-consumed-relinquished >= ?""",
        quantity,
        plant.value,
        material,
        order,
        quantity,
    ) == 1

    /** Lotes das OS dentro de lotes dos materiais: com poucas OS por chamada, uma leitura por lote de materiais. */
    override fun left(plant: PlantId, orders: Collection<UUID>, materials: Collection<UUID>): Map<UUID, Map<UUID, BigDecimal>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { owners ->
            materials.distinct().chunked(IN_CHUNK).flatMap { chunk ->
                db.query(
                    """select order_id,material_id,quantity-consumed-relinquished from stock_reservation
                        where plant_id=? and material_id in (${chunk.marks()}) and order_id in (${owners.marks()})""",
                    { row, _ -> Triple(row.getObject(1, UUID::class.java), row.getObject(2, UUID::class.java), row.getBigDecimal(3)) },
                    plant.value,
                    *chunk.toTypedArray(),
                    *owners.toTypedArray(),
                )
            }
        }.groupBy({ it.first }) { it.second to it.third }.mapValues { (_, rows) -> rows.toMap() }

    override fun add(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal) {
        db.update(
            """insert into stock_reservation(plant_id, material_id, order_id, quantity) values(?,?,?,?)
                on duplicate key update quantity=quantity+values(quantity)""",
            plant.value,
            material,
            order,
            quantity,
        )
    }

    override fun spare(plant: PlantId, material: UUID, order: UUID, quantity: BigDecimal) {
        db.update(
            """insert into stock_reservation(plant_id, material_id, order_id, quantity, relinquished, spared) values(?,?,?,?,?,?)
                on duplicate key update quantity=quantity+values(quantity), relinquished=relinquished+values(relinquished),
                    spared=spared+values(spared)""",
            plant.value,
            material,
            order,
            quantity,
            quantity,
            quantity,
        )
    }

    /**
     * A baixa anterior à V14 não guardou a origem: saiu inteira da reserva e não passou do livre (como em [unreturned]). A perda
     * do encerramento é a baixa com o id da OS: na conta [initial], o livre que ela tomou, que entrou na reserva, sai de novo.
     */
    override fun totals(plant: PlantId, orders: Collection<UUID>, initial: Boolean) = grouped(
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select order_id,material_id,sum(amount) from (
                    select order_id,material_id,${if (initial) "quantity-spared" else "quantity"} amount from stock_reservation where plant_id=? and order_id in (${chunk.marks()})
                    union all
                    select m.order_id,m.material_id,${if (initial) BEYOND_FREE_BUT_CLOSURE else BEYOND_FREE} from stock_movement m
                    where m.plant_id=? and m.order_id in (${chunk.marks()}) and m.kind='consumption' and m.from_reserve is not null
                        and not exists(select 1 from stock_movement x
                            where x.plant_id=m.plant_id and x.material_id=m.material_id and x.source_id=m.request_id)
                ) covered group by order_id,material_id""",
                triple,
                plant.value,
                *chunk.toTypedArray(),
                plant.value,
                *chunk.toTypedArray(),
            )
        },
    )

    override fun left(plant: PlantId, orders: Collection<UUID>) = byOrder(plant, orders, "quantity-consumed-relinquished")

    /** Uma quantidade da reserva ([amount], uma expressão fixa das colunas) de cada material de cada OS, em lotes. */
    private fun byOrder(plant: PlantId, orders: Collection<UUID>, amount: String): Map<UUID, Map<UUID, BigDecimal>> = grouped(
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                "select order_id,material_id,$amount from stock_reservation where plant_id=? and order_id in (${chunk.marks()})",
                triple,
                plant.value,
                *chunk.toTypedArray(),
            )
        },
    )

    /** OS, material e quantidade, nas três primeiras colunas. */
    private val triple = RowMapper { row, _ ->
        Triple(row.getObject(1, UUID::class.java), row.getObject(2, UUID::class.java), row.getBigDecimal(3))
    }

    private fun grouped(rows: List<Triple<UUID, UUID, BigDecimal>>): Map<UUID, Map<UUID, BigDecimal>> =
        rows.groupBy({ it.first }) { it.second to it.third }.mapValues { (_, found) -> found.toMap() }
}
