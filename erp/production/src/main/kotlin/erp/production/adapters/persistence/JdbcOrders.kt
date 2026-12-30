package erp.production.adapters.persistence

import erp.production.api.MaterialShortage
import erp.production.api.OrderStatus
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.domain.OrderFilter
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * A situação da OS em SQL, a mesma de `ProductionOrder.status`. Escrita pelas colunas, e não por um `case`, para o índice das
 * abertas (`ix_production_order_open`) atendê-la: pedir as liberadas não lê as encerradas. Sem situação, todas.
 */
private val OrderStatus?.condition get() = when (this) {
    null -> "true"
    OrderStatus.DRAFT -> "closed_at is null and released_at is null"
    OrderStatus.RELEASED -> "closed_at is null and released_at is not null"
    OrderStatus.CLOSED -> "closed_at is not null"
}

/** A numeração da fábrica começa em 1: a busca que não é número de OS não acha nenhuma por ele. */
private const val NO_NUMBER = 0L

@Repository
class JdbcOrders(private val db: JdbcTemplate, private val json: ObjectMapper) : OrderRepository {
    private val order = orderRows(json)

    override fun page(plant: PlantId, filter: OrderFilter, before: Long?, limit: Int): List<ProductionOrder> {
        val found = filter.search?.let { listOf(filter.number ?: NO_NUMBER, Search.contains(it), Search.contains(it)) }
        val (sql, args) = FilteredQuery("select * from production_order where plant_id=? and ${filter.status.condition}", plant.value)
            .and("plant_number<?", before)
            .andAll("(plant_number=? or ${Search.like("product_name")} or ${Search.like("product_code")})", found)
            .page("plant_number desc", limit)
        return db.query(sql, order, *args)
    }

    override fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long> = ids.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select id,plant_number from production_order where plant_id=? and id in (${chunk.joinToString(",") { "?" }})",
            { row, _ -> row.getObject("id", UUID::class.java) to row.getLong("plant_number") },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun orders(plant: PlantId, ids: Collection<UUID>): List<ProductionOrder> = ids.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select * from production_order where plant_id=? and id in (${chunk.joinToString(",") { "?" }})",
            order,
            plant.value,
            *chunk.toTypedArray(),
        )
    }

    override fun released(plant: PlantId): List<ProductionOrder> = db.query(
        "select * from production_order where plant_id=? and released_at is not null and closed_at is null order by plant_number desc",
        order,
        plant.value,
    )

    override fun unsettled(plant: PlantId): List<ProductionOrder> = db.query(
        """select * from production_order where plant_id=? and parts_settled_at is null and released_at is not null
            and stock_output is null order by plant_number desc""",
        order,
        plant.value,
    )

    override fun open(plant: PlantId, product: UUID): List<ProductionOrder> = db.query(
        "select * from production_order where plant_id=? and product_id=? and closed_at is null order by plant_number desc",
        order,
        plant.value,
        product,
    )

    override fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<ProductionOrder> = db.query(
        """select * from production_order where plant_id=? and released_at is not null and closed_at is null and stock_output is null
            and product_id=? and version=? order by plant_number desc""",
        order,
        plant.value,
        product,
        version,
    )

    override fun waiting(plant: PlantId, materials: Collection<UUID>): List<ProductionOrder> =
        materials.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select * from production_order where plant_id=? and released_at is not null and closed_at is null
                    and shortage is not null and (${chunk.joinToString(" or ") {
                    "json_contains(shortage,json_object('materialId',?))"
                }})""",
                order,
                plant.value,
                *chunk.map(UUID::toString).toTypedArray(),
            )
        }.distinctBy { it.id }.sortedWith(compareBy({ it.releasedAt }, { it.number }))

    override fun find(plant: PlantId, id: UUID, lock: Boolean): ProductionOrder? = db.query(
        "select * from production_order where plant_id=? and id=?" + if (lock) " for update" else "",
        order,
        plant.value,
        id,
    ).singleOrNull()

    override fun insertIfAbsent(order: NewOrder) = with(order) {
        db.update(
            """insert into production_order(plant_id,id,product_id,version,quantity,product_code,product_name,
            materials,pieces,created_by,created_issuer,stock_output,product_steps,bundle_lines) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, productId, version, quantity, productCode, productName,
            json.writeValueAsString(materials), json.writeValueAsString(pieces), actor.subject, actor.issuer,
            output?.let(json::writeValueAsString), productSteps.takeIf { it.isNotEmpty() }?.let(json::writeValueAsString),
            bundleLines.takeIf { it.isNotEmpty() }?.let(json::writeValueAsString),
        )
        Unit
    }

    override fun markReleased(plant: PlantId, id: UUID, actor: Actor, shortages: List<MaterialShortage>) {
        db.update(
            "update production_order set released_at=utc_timestamp(6),released_by=?,released_issuer=?,shortage=? where plant_id=? and id=?",
            actor.subject,
            actor.issuer,
            shortages.takeIf { it.isNotEmpty() }?.let(json::writeValueAsString),
            plant.value,
            id,
        )
    }

    override fun markClosed(plant: PlantId, id: UUID, actor: Actor, reason: String) {
        db.update(
            """update production_order set closed_at=utc_timestamp(6),closed_by=?,closed_issuer=?,closure_reason=?
            where plant_id=? and id=?""",
            actor.subject,
            actor.issuer,
            reason,
            plant.value,
            id,
        )
    }

    override fun insertClosure(plant: PlantId, id: UUID, lines: List<ReportMaterial>) {
        db.batchUpdate(
            "insert into production_closure_material(plant_id,order_id,material_id,planned,actual,unit_cost) values(?,?,?,?,?,?)",
            lines.map { arrayOf<Any?>(plant.value, id, it.materialId, it.planned.value, it.actual.value, it.unitCost?.amount) },
        )
    }

    override fun closure(plant: PlantId, id: UUID): List<ReportMaterial> = db.query(
        "select material_id,planned,actual,unit_cost from production_closure_material where plant_id=? and order_id=? order by material_id",
        { row, _ -> row.reportMaterial() },
        plant.value,
        id,
    )
}
