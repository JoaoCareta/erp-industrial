package erp.production.adapters.persistence

import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.util.UUID

@Repository
class JdbcOrders(private val db: JdbcTemplate, private val json: ObjectMapper) : OrderRepository {
    private val order = RowMapper { row, _ ->
        ProductionOrder(
            row.getObject("id", UUID::class.java), row.getLong("plant_number"), row.getObject("product_id", UUID::class.java),
            row.getString("product_code"), row.getString("product_name"), row.getInt("version"), row.getInt("quantity"),
            row.moment("created_at"), row.instant("released_at"),
            json.readValue<List<OrderPiece>>(row.getString("pieces")), json.readValue<List<OrderMaterial>>(row.getString("materials")),
            row.instant("closed_at"), row.getString("closure_reason"),
            row.getString("stock_output")?.let {
                json.readValue<OrderOutput>(it)
            },
            row.getString("shortage")?.let { json.readValue<List<MaterialShortage>>(it) }.orEmpty(),
            row.getString("product_steps")?.let { json.readValue<List<RouteStep>>(it) }.orEmpty(),
        )
    }

    override fun page(plant: PlantId, before: Long?, limit: Int): List<ProductionOrder> = db.query(
        "select * from production_order where plant_id=? and plant_number<? order by plant_number desc limit ?",
        order,
        plant.value,
        before ?: Long.MAX_VALUE,
        limit,
    )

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

    override fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<ProductionOrder> = db.query(
        """select * from production_order where plant_id=? and released_at is not null and closed_at is null and stock_output is null
            and product_id=? and version=? order by plant_number desc""",
        order,
        plant.value,
        product,
        version,
    )

    override fun assemblyOrders(plant: PlantId, ids: Collection<UUID>): List<ProductionOrder> = ids.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select * from production_order where plant_id=? and released_at is not null and stock_output is null
                and id in (${chunk.joinToString(",") { "?" }})""",
            order,
            plant.value,
            *chunk.toTypedArray(),
        )
    }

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
            materials,pieces,created_by,created_issuer,stock_output,product_steps) values(?,?,?,?,?,?,?,?,?,?,?,?,?)
            on duplicate key update id=values(id)""",
            plant.value, id, productId, version, quantity, productCode, productName,
            json.writeValueAsString(materials), json.writeValueAsString(pieces), actor.subject, actor.issuer,
            output?.let(json::writeValueAsString), productSteps.takeIf { it.isNotEmpty() }?.let(json::writeValueAsString),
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
