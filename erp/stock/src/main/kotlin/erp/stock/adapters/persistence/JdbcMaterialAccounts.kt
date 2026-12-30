package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.adapters.persistence.one
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.stored
import erp.stock.application.MaterialAccounts
import erp.stock.application.NewMovement
import erp.stock.domain.LedgerEntry
import erp.stock.domain.Movement
import erp.stock.domain.MovementKind
import erp.stock.domain.ReservableAccount
import erp.stock.domain.ReservationRelease
import erp.stock.domain.StockAccount
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcMaterialAccounts(private val db: JdbcTemplate) : MaterialAccounts {
    private val account = RowMapper { row, _ ->
        StockAccount(
            row.getObject("material_id", UUID::class.java),
            row.getString("material_code"),
            row.getString("material_name"),
            row.getObject("unit_id", UUID::class.java),
            row.getString("unit_code"),
        )
    }

    override fun find(plant: PlantId, material: UUID) =
        db.query("select * from stock_account where plant_id=? and material_id=?", account, plant.value, material).singleOrNull()

    override fun opened(material: UUID): Boolean =
        db.queryForObject("select exists(select 1 from stock_account where material_id=?)", Boolean::class.java, material) == true

    override fun all(plant: PlantId): List<StockAccount> = db.query("select * from stock_account where plant_id=?", account, plant.value)

    override fun open(plant: PlantId, reference: MaterialReference): StockAccount {
        db.update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            values(?,?,?,?,?,?) on duplicate key update material_id=values(material_id)""",
            plant.value,
            reference.id,
            reference.code,
            reference.name,
            reference.unitId,
            reference.unitCode,
        )
        return db.one("select * from stock_account where plant_id=? and material_id=? for update", account, plant.value, reference.id)
    }

    override fun lock(plant: PlantId, material: UUID) =
        db.query("select * from stock_account where plant_id=? and material_id=? for update", account, plant.value, material).singleOrNull()

    override fun lockForReservation(plant: PlantId, materials: Collection<UUID>): Map<UUID, ReservableAccount> =
        materials.sorted().chunked(IN_CHUNK).flatMap { chunk ->
            val units = db.query(
                "select material_id,unit_id from stock_account where plant_id=? and material_id in (${chunk.marks()}) order by material_id for update",
                { row, _ -> row.getObject(1, UUID::class.java) to row.getObject(2, UUID::class.java) },
                plant.value,
                *chunk.toTypedArray(),
            )
            val free = db.freeBalances(plant, chunk)
            units.map { (material, unit) -> material to ReservableAccount(unit, free[material] ?: BigDecimal.ZERO) }
        }.toMap()

    override fun keyed(plant: PlantId, material: UUID, keys: Collection<UUID>): List<LedgerEntry> {
        val marks = keys.joinToString(",") { "?" }
        return db.query(
            """select request_id,kind,quantity,source_id from stock_movement where plant_id=? and material_id=?
                and (request_id in ($marks) or source_id in ($marks))""",
            { row, _ ->
                LedgerEntry(
                    row.getObject("request_id", UUID::class.java),
                    stored<MovementKind>(row.getString("kind")),
                    Quantity.of(row.getBigDecimal("quantity")),
                    row.getObject("source_id", UUID::class.java),
                )
            },
            plant.value,
            material,
            *keys.toTypedArray(),
            *keys.toTypedArray(),
        )
    }

    override fun movementPage(plant: PlantId, material: UUID, before: Long?, limit: Int): List<Pair<Long, Movement>> = db.query(
        """select m.sequence_id,m.request_id,m.quantity,m.occurred_at,m.kind,m.source_id,
            coalesce(r.order_id,m.order_id) as order_id,m.report_id,r.request_id as receipt_id,w.display_actor as actor_name,
            x.request_id is not null as reversed,s.kind as source_kind,s.occurred_at as source_at
            from stock_movement m left join internal_receipt_author r on r.plant_id=m.plant_id and r.movement_id=m.request_id
            left join stock_movement x on x.plant_id=m.plant_id and x.material_id=m.material_id and x.source_id=m.request_id
            left join stock_movement s on s.plant_id=m.plant_id and s.material_id=m.material_id and s.request_id=m.source_id
            left join stock_movement_author w on w.plant_id=m.plant_id and w.material_id=m.material_id and w.request_id=m.request_id
            where m.plant_id=? and m.material_id=? and m.sequence_id<? order by m.sequence_id desc limit ?""",
        { row, _ ->
            row.getLong("sequence_id") to Movement(
                row.getObject("request_id", UUID::class.java), Quantity.of(row.getBigDecimal("quantity")),
                row.getObject("occurred_at", LocalDateTime::class.java).utc(), stored<MovementKind>(row.getString("kind")),
                row.getObject("source_id", UUID::class.java), row.getObject("order_id", UUID::class.java),
                row.getObject("report_id", UUID::class.java), row.getObject("receipt_id", UUID::class.java), row.getString("actor_name"),
                row.getBoolean("reversed"), row.getString("source_kind")?.let { stored<MovementKind>(it) },
                row.getObject("source_at", LocalDateTime::class.java)?.utc(),
            )
        },
        plant.value,
        material,
        before ?: Long.MAX_VALUE,
        limit,
    )

    override fun moved(plant: PlantId, material: UUID): Boolean = db.one(
        "select exists(select 1 from stock_movement where plant_id=? and material_id=?)",
        Boolean::class.java,
        plant.value,
        material,
    )

    override fun releases(plant: PlantId, material: UUID, after: UUID?, limit: Int): List<ReservationRelease> = db.query(
        """select order_id,relinquished-spared returned from stock_reservation
            where plant_id=? and material_id=? and order_id>? and relinquished-spared>0 order by order_id limit ?""",
        { row, _ -> ReservationRelease(row.getObject("order_id", UUID::class.java), Quantity.of(row.getBigDecimal("returned"))) },
        plant.value,
        material,
        after ?: UUID(0, 0),
        limit,
    )

    override fun reserved(plant: PlantId, material: UUID): Map<UUID, BigDecimal> = db.query(
        "select order_id,remaining from stock_reservation where plant_id=? and material_id=? and remaining>0",
        { row, _ -> row.getObject("order_id", UUID::class.java) to row.getBigDecimal("remaining") },
        plant.value,
        material,
    ).toMap()

    override fun physical(plant: PlantId, material: UUID): BigDecimal = db.queryForList(
        "select physical from stock_account where plant_id=? and material_id=?",
        BigDecimal::class.java,
        plant.value,
        material,
    ).singleOrNull() ?: BigDecimal.ZERO

    override fun requestUsedByOtherMaterial(plant: PlantId, request: UUID, material: UUID) = db.one(
        "select exists(select 1 from stock_movement where plant_id=? and request_id=? and material_id<>?)",
        Boolean::class.java,
        plant.value,
        request,
        material,
    )

    /** O estorno é do material do movimento que ele desfaz: é com o material que a chave única dele começa. */
    override fun reversedSources(plant: PlantId, among: Collection<UUID>): Set<UUID> = among.chunked(IN_CHUNK).flatMap { ids ->
        db.queryForList(
            """select r.source_id from stock_movement m
            join stock_movement r on r.plant_id=m.plant_id and r.material_id=m.material_id and r.source_id=m.request_id
            where m.plant_id=? and m.request_id in (${ids.joinToString(",") { "?" }})""",
            UUID::class.java,
            plant.value,
            *ids.toTypedArray(),
        )
    }.filterNotNull().toSet()

    /** O gatilho `stock_movement_physical` soma o lançamento no físico da conta, na mesma instrução (ADR 0046). */
    override fun append(movement: NewMovement) = with(movement) {
        db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,
            actor_issuer,actor_subject,occurred_at,from_reserve,from_free) values(?,?,?,?,?,?,?,?,?,?,coalesce(?,utc_timestamp(6)),?,?)""",
            plant.value, material, request, kind.key, quantity, source, order, report, actor.issuer, actor.subject, occurredAt,
            draw?.fromReserve, draw?.fromFree,
        )
        Unit
    }
}
