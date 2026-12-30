package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import erp.shared.kernel.pageCursor
import erp.shared.kernel.stored
import erp.stock.api.planning.PartBalance
import erp.stock.application.PieceMovements
import erp.stock.domain.PartEntry
import erp.stock.domain.PartEvent
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartMoveTotal
import erp.stock.domain.PartStage
import erp.stock.domain.PartStageTotal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDateTime
import java.util.UUID

/**
 * Os movimentos de peças. As somas saem de `piece_movement_total` (ADR 0045), que o gatilho do banco mantém a cada movimento e que
 * ninguém mais grava (`partTotalsHaveOneWriter`): nela a etapa vazia é a pronta.
 */
@Repository
class JdbcPieceMovements(private val db: JdbcTemplate, private val named: NamedParameterJdbcTemplate) : PieceMovements {
    private companion object {
        /** As que os ajustes tiraram: a quantidade soma as diferenças sem o sinal, e o físico, com ele. */
        const val WRITTEN_OFF = "sum(case when kind=:adjust then quantity-physical else 0 end) div 2 written_off"

        /** SQL fixo: a peça e o cursor entram só como parâmetros; com quem lançou e o tipo do movimento que o estorno desfaz. */
        const val PAGE = """select m.*,exists(select 1 from piece_movement r where r.plant_id=m.plant_id and r.origin=m.id) reversed,
            (select o.kind from piece_movement o where o.plant_id=m.plant_id and o.id=m.origin) origin_kind
            from piece_movement_author m where m.plant_id=:plant and m.part_id=:part
            and (:first or m.created_at<=:at and (m.created_at,m.id)<(:at,:id)) order by m.created_at desc,m.id desc limit :size"""
    }

    private val event = RowMapper { row, _ ->
        PartEvent(
            row.getObject("id", UUID::class.java),
            row.getObject("part_id", UUID::class.java),
            stored<PartMoveKind>(row.getString("kind")),
            row.getInt("quantity"),
            row.getInt("physical_delta"),
            row.getInt("reserved_delta"),
            row.getString("reason"),
            row.getObject("origin", UUID::class.java),
            row.getString("stage"),
            row.getBigDecimal("unit_cost")?.let(UnitCost::of),
            row.getObject("order_id", UUID::class.java),
            row.getBigDecimal("average_cost")?.let(UnitCost::of),
        )
    }

    /** Cada `select` usa uma chave única. O estorno pedido pela própria chave e pela da origem vem duas vezes, o que não muda a conta. */
    override fun keyed(plant: PlantId, keys: Collection<UUID>): List<PartEvent> = keys.distinct().chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select * from piece_movement where plant_id=? and id in (${chunk.marks()})
            union all select * from piece_movement where plant_id=? and origin in (${chunk.marks()})""",
            event,
            plant.value,
            *chunk.toTypedArray(),
            plant.value,
            *chunk.toTypedArray(),
        )
    }

    override fun page(plant: PlantId, part: UUID, cursor: String?): Page<PartEntry> {
        val after = pageCursor(cursor, 2) { listOf(LocalDateTime.parse(it[0]), UUID.fromString(it[1])) }
        val rows = named.query(PAGE, pageArgs(plant, part, after)) { row, n ->
            entry(row, n) to
                row.getObject("created_at", LocalDateTime::class.java)
        }
        return Page.ofKeyed(rows) { entry, created -> listOf(created, entry.id) }
    }

    /** Sem cursor, `first`. */
    private fun pageArgs(plant: PlantId, part: UUID, after: List<Any>?) = mapOf(
        "plant" to plant.value,
        "part" to part,
        "first" to (after == null),
        "at" to after?.get(0),
        "id" to after?.get(1),
        "size" to Page.SIZE + 1,
    )

    private fun entry(row: ResultSet, n: Int) = with(event.mapRow(row, n)) {
        val cost = unitCost?.let { Money.of(it.amount) }
        PartEntry(
            id, partId, kind, quantity, physical, reserved, reason, origin, row.getBoolean("reversed"), stage, cost, orderId,
            createdAt = row.getObject("created_at", LocalDateTime::class.java).utc(),
            actorName = row.getString("display_actor"),
            originKind = row.originKind(),
        )
    }

    private fun ResultSet.originKind() = getString("origin_kind")?.let { stored<PartMoveKind>(it) }

    /** A fábrica e, com [parts], só as peças delas: `:allParts` sem filtro. */
    private fun partArgs(plant: PlantId, parts: Set<UUID>?) =
        mapOf("plant" to plant.value, "allParts" to (parts == null), "parts" to parts.orEmpty().ifEmpty { setOf(UUID(0, 0)) })

    override fun totals(plant: PlantId, parts: Set<UUID>?): Map<UUID, PartBalance> = named.query(
        """select part_id,sum(physical) physical,sum(reserved) reserved,$WRITTEN_OFF from piece_movement_total
            where plant_id=:plant and (:allParts or part_id in (:parts)) and stage='' group by part_id""",
        partArgs(plant, parts) + ("adjust" to PartMoveKind.ADJUST.key),
    ) { row, _ ->
        row.getObject("part_id", UUID::class.java) to
            PartBalance(row.getLong("physical"), row.getLong("reserved"), writtenOff = row.getLong("written_off"))
    }.toMap()

    override fun stages(plant: PlantId, parts: Set<UUID>?): List<PartStageTotal> = named.query(
        """select t.part_id,nullif(t.stage,'') stage,sum(t.physical) physical,sum(t.reserved) reserved,
            sum(case t.kind when :allocate then t.quantity when :leftover then -t.quantity else 0 end) allocated,
            max(t.kind=:opening) opened,$WRITTEN_OFF
            from piece_movement_total t where t.plant_id=:plant and (:allParts or t.part_id in (:parts)) group by t.part_id,t.stage""",
        partArgs(plant, parts) + ("allocate" to PartMoveKind.ALLOCATE.key) + ("leftover" to PartMoveKind.LEFTOVER.key) +
            ("opening" to PartMoveKind.OPENING.key) + ("adjust" to PartMoveKind.ADJUST.key),
    ) { row, _ ->
        PartStageTotal(
            row.getObject("part_id", UUID::class.java),
            row.getString("stage"),
            row.getLong("physical"),
            row.getLong("reserved"),
            row.getLong("allocated"),
            row.getBoolean("opened"),
            row.getLong("written_off"),
        )
    }

    override fun averages(plant: PlantId, parts: Set<UUID>?): Map<PartStage, UnitCost> = named.query(
        """select part_id,nullif(stage,'') stage,average_cost from (select t.part_id,t.stage,
            (select m.average_cost from piece_movement m where m.plant_id=t.plant_id and m.part_id=t.part_id
                and m.stage<=>nullif(t.stage,'') order by m.created_at desc,m.id desc limit 1) average_cost
            from (select distinct plant_id,part_id,stage from piece_movement_total
                where plant_id=:plant and (:allParts or part_id in (:parts))) t) latest where average_cost is not null""",
        partArgs(plant, parts),
    ) { row, _ ->
        PartStage(row.getObject("part_id", UUID::class.java), row.getString("stage")) to UnitCost.of(row.getBigDecimal("average_cost"))
    }.toMap()

    override fun byKind(plant: PlantId, part: UUID): List<PartMoveTotal> = db.query(
        """select kind,nullif(reverses,'') origin_kind,physical,reserved from piece_movement_total
            where plant_id=? and part_id=? and stage=''""",
        { row, _ ->
            PartMoveTotal(
                stored(row.getString("kind")),
                row.getString("origin_kind")?.let { stored<PartMoveKind>(it) },
                row.getLong("physical"),
                row.getLong("reserved"),
            )
        },
        plant.value,
        part,
    )

    override fun insert(plant: PlantId, event: PartEvent, actor: Actor) = with(event) {
        db.update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,origin,actor_subject,
            actor_issuer,stage,unit_cost,average_cost,order_id) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, partId, id, kind.key, quantity, physical, reserved, reason, origin, actor.subject, actor.issuer,
            stage, unitCost?.amount, average?.amount, orderId,
        )
        Unit
    }
}
