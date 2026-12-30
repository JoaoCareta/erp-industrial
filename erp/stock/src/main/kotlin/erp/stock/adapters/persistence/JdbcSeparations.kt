package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.stock.api.Separation
import erp.stock.application.Separations
import erp.stock.domain.AssemblyEffect
import erp.stock.domain.BundleComponent
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcSeparations(private val db: JdbcTemplate) : Separations {
    private val named = NamedParameterJdbcTemplate(db)
    private val separation = RowMapper { row, _ ->
        Separation(
            row.getObject("id", UUID::class.java),
            row.getInt("quantity"),
            row.getInt("consumed"),
            row.getBoolean("cancelled"),
            row.getInt("assembled_before"),
            lost = row.getInt("lost"),
            madeAt = row.getObject("created_at", LocalDateTime::class.java).utc(),
        )
    }

    override fun effects(plant: PlantId, parts: Set<UUID>?): Map<UUID, AssemblyEffect> = named.query(
        """select c.part_id,sum(c.per_kit*s.consumed) used,
            sum(c.per_kit*case when s.cancelled then 0 else s.quantity-s.consumed end) reserved
        from (select b.plant_id,b.order_id,b.id,b.quantity,b.cancelled,b.lost+coalesce((select sum(r.quantity) from assembly_receipt r
            where r.plant_id=b.plant_id and r.order_id=b.order_id and r.separation_id=b.id),0) consumed
            from assembly_separation b where b.plant_id=:plant and b.settled=false) s
        join assembly_component c on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where :allParts or c.part_id in (:parts) group by c.part_id""",
        mapOf("plant" to plant.value, "allParts" to (parts == null), "parts" to parts.orEmpty().ifEmpty { setOf(UUID(0, 0)) }),
    ) { row, _ -> row.getObject("part_id", UUID::class.java) to AssemblyEffect(row.getLong("used"), row.getLong("reserved")) }.toMap()

    override fun used(plant: PlantId, order: UUID): Map<UUID, Long> = db.query(
        """select c.part_id,sum(c.per_kit*s.consumed) used from assembly_separation_balance s join assembly_component c
          on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where s.plant_id=? and s.order_id=? group by c.part_id""",
        { row, _ -> row.getObject("part_id", UUID::class.java) to row.getLong("used") },
        plant.value,
        order,
    ).toMap()

    /** As separações de cada OS, na ordem em que foram feitas, com as prontas que cada uma tirou da OS (`held`). */
    override fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<Separation>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { separations(plant, it).entries }.associate { it.toPair() }

    private fun separations(plant: PlantId, orders: List<UUID>): Map<UUID, List<Separation>> {
        val parameters = mapOf("plant" to plant.value, "orders" to orders)
        val held = named.query(
            """select order_id,separation_id,part_id,held from assembly_component
            where plant_id=:plant and order_id in (:orders) and held>0""",
            parameters,
        ) { row, _ ->
            val key = row.getObject("order_id", UUID::class.java) to row.getObject("separation_id", UUID::class.java)
            key to (row.getObject("part_id", UUID::class.java) to row.getInt("held"))
        }.groupBy({ it.first }, { it.second }).mapValues { (_, parts) -> parts.toMap() }
        return named.query(
            "select * from assembly_separation_balance where plant_id=:plant and order_id in (:orders) order by created_at,id",
            parameters,
        ) { row, index -> row.getObject("order_id", UUID::class.java) to separation.mapRow(row, index) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (order, list) -> list.map { it.copy(held = held[order to it.id].orEmpty()) } }
    }

    override fun touchParts(plant: PlantId, parts: List<UUID>) {
        for (part in parts) {
            db.update(
                "insert into piece_account(plant_id,part_id) values(?,?) on duplicate key update part_id=values(part_id)",
                plant.value,
                part,
            )
        }
    }

    override fun insert(plant: PlantId, order: UUID, separation: Separation, parts: Map<UUID, Int>, actor: Actor) {
        db.update(
            """insert into assembly_separation(plant_id,order_id,id,quantity,assembled_before,actor_issuer,actor_subject)
            values(?,?,?,?,?,?,?)""",
            plant.value,
            order,
            separation.id,
            separation.quantity,
            separation.assembledBefore,
            actor.issuer,
            actor.subject,
        )
        for ((part, perKit) in parts) {
            db.update(
                "insert into assembly_component(plant_id,order_id,separation_id,part_id,per_kit,held) values(?,?,?,?,?,?)",
                plant.value,
                order,
                separation.id,
                part,
                perKit,
                separation.held[part] ?: 0,
            )
        }
    }

    override fun insertBundle(plant: PlantId, order: UUID, separation: UUID, products: Map<UUID, Int>) {
        for ((product, perBundle) in products) {
            db.update(
                "insert into bundle_component(plant_id,order_id,separation_id,product_id,per_bundle) values(?,?,?,?,?)",
                plant.value,
                order,
                separation,
                product,
                perBundle,
            )
        }
    }

    override fun bundleComponents(plant: PlantId, order: UUID): List<BundleComponent> = db.query(
        "select separation_id,product_id,per_bundle from bundle_component where plant_id=? and order_id=?",
        { row, _ ->
            BundleComponent(
                row.getObject("separation_id", UUID::class.java),
                row.getObject("product_id", UUID::class.java),
                row.getInt("per_bundle"),
            )
        },
        plant.value,
        order,
    )

    override fun parts(plant: PlantId, order: UUID, key: UUID): List<UUID> = db.queryForList(
        "select part_id from assembly_component where plant_id=? and order_id=? and separation_id=?",
        UUID::class.java,
        plant.value,
        order,
        key,
    ).filterNotNull()

    override fun openParts(plant: PlantId, order: UUID): List<UUID> = db.queryForList(
        """select distinct c.part_id from assembly_separation_balance s join assembly_component c
          on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where s.plant_id=? and s.order_id=? and not s.cancelled and s.consumed<s.quantity""",
        UUID::class.java,
        plant.value,
        order,
    ).filterNotNull()

    override fun cancel(plant: PlantId, order: UUID, key: UUID, actor: Actor) {
        db.update(
            """update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6),cancelled_issuer=?,cancelled_by=?
            where plant_id=? and order_id=? and id=? and not cancelled""",
            actor.issuer,
            actor.subject,
            plant.value,
            order,
            key,
        )
    }

    /** A hora vem antes da marca no comando: o banco atribui na ordem, e a cancelada antes guarda a hora dela. */
    override fun settleAll(plant: PlantId, order: UUID) {
        db.update(
            """update assembly_separation set settled=true,cancelled_at=if(cancelled,cancelled_at,utc_timestamp(6)),cancelled=true
            where plant_id=? and order_id=?""",
            plant.value,
            order,
        )
    }

    override fun lose(plant: PlantId, order: UUID, lost: Map<UUID, Int>) {
        for ((separation, kits) in lost) {
            db.update(
                "update assembly_separation set lost=? where plant_id=? and order_id=? and id=? and not cancelled",
                kits,
                plant.value,
                order,
                separation,
            )
        }
    }

    override fun assigned(plant: PlantId, order: UUID, receipt: UUID): Map<UUID, Int> = db.query(
        "select separation_id,quantity from assembly_receipt where plant_id=? and order_id=? and receipt_id=?",
        { row, _ -> row.getObject("separation_id", UUID::class.java) to row.getInt("quantity") },
        plant.value,
        order,
        receipt,
    ).toMap()

    override fun assign(plant: PlantId, order: UUID, separation: UUID, receipt: UUID, quantity: Int) {
        db.update(
            """insert into assembly_receipt(plant_id,order_id,separation_id,receipt_id,quantity) values(?,?,?,?,?)
            on duplicate key update quantity=values(quantity)""",
            plant.value,
            order,
            separation,
            receipt,
            quantity,
        )
    }
}
