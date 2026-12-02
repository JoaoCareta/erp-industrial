package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.stock.api.AssemblyEffect
import erp.stock.api.KitBalance
import erp.stock.api.Separation
import erp.stock.application.FinishedAccounts
import erp.stock.application.Separations
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcFinishedAccounts(private val db: JdbcTemplate) : FinishedAccounts {
    override fun balance(plant: String, product: UUID): KitBalance? = db.query(
        "select opening,produced,sold+sale_returned,disputed,sale_reserved,sale_returned from finished_stock where plant_id=? and product_id=?",
        { row, _ -> KitBalance(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6)) },
        plant,
        product,
    ).singleOrNull()

    override fun products(plant: String, product: UUID?): Set<UUID> = db.queryForList(
        "select product_id from finished_stock where plant_id=? and (? is null or product_id=?)",
        UUID::class.java,
        plant,
        product,
        product,
    ).filterNotNull().toSet()

    override fun lock(plant: String, product: UUID) {
        db.update(
            "insert into finished_stock(plant_id,product_id) values(?,?) on duplicate key update product_id=values(product_id)",
            plant,
            product,
        )
    }

    override fun addProduced(plant: String, product: UUID, quantity: Int) {
        db.update("update finished_stock set produced=produced+? where plant_id=? and product_id=?", quantity, plant, product)
    }

    override fun adjust(plant: String, product: UUID, delta: Int, disputedChange: Int) {
        db.update(
            "update finished_stock set produced=produced+?,disputed=disputed+? where plant_id=? and product_id=?",
            delta,
            disputedChange,
            plant,
            product,
        )
    }

    override fun reserveSale(plant: String, product: UUID, quantity: Int) = db.update(
        """update finished_stock set sale_reserved=sale_reserved+? where plant_id=? and product_id=?
            and opening+produced-sold-sale_reserved-disputed>=?""",
        quantity,
        plant,
        product,
        quantity,
    ) == 1

    override fun dispatchSale(plant: String, product: UUID, quantity: Int) = db.update(
        """update finished_stock set sale_reserved=sale_reserved-?,sold=sold+?
            where plant_id=? and product_id=? and sale_reserved>=? and opening+produced-sold-disputed>=?""",
        quantity,
        quantity,
        plant,
        product,
        quantity,
        quantity,
    ) == 1

    override fun cancelSale(plant: String, product: UUID, quantity: Int) {
        db.update("update finished_stock set sale_reserved=sale_reserved-? where plant_id=? and product_id=?", quantity, plant, product)
    }

    override fun inspectReturn(plant: String, product: UUID, good: Int) {
        db.update(
            "update finished_stock set sold=sold-?,sale_returned=sale_returned+? where plant_id=? and product_id=?",
            good,
            good,
            plant,
            product,
        )
    }

    override fun open(plant: String, product: UUID, request: UUID, quantity: Int, actor: Actor) = db.update(
        """update finished_stock set opening=?,opening_request=?,opening_actor=?,opening_issuer=?,
            opened_at=utc_timestamp(6) where plant_id=? and product_id=? and opening_request is null""",
        quantity,
        request,
        actor.subject,
        actor.issuer,
        plant,
        product,
    ) > 0

    override fun openedWith(plant: String, product: UUID, request: UUID, quantity: Int) = db.queryForObject(
        "select count(*) from finished_stock where plant_id=? and product_id=? and opening_request=? and opening=?",
        Int::class.java,
        plant,
        product,
        request,
        quantity,
    ) == 1
}

@Repository
class JdbcSeparations(private val db: JdbcTemplate) : Separations {
    private val named = NamedParameterJdbcTemplate(db)
    private val separation = RowMapper { row, _ ->
        Separation(row.getObject("id", UUID::class.java), row.getInt("quantity"), row.getInt("consumed"), row.getBoolean("cancelled"))
    }

    override fun effects(plant: String): Map<UUID, AssemblyEffect> = db.query(
        """select c.part_id,sum(c.per_kit*s.consumed) used,
            sum(c.per_kit*case when s.cancelled then 0 else s.quantity-s.consumed end) reserved
        from assembly_separation_balance s join assembly_component c
          on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where s.plant_id=? group by c.part_id""",
        { row, _ -> row.getObject("part_id", UUID::class.java) to AssemblyEffect(row.getLong("used"), row.getLong("reserved")) },
        plant,
    ).toMap()

    override fun forOrders(plant: String, orders: Collection<UUID>): Map<UUID, List<Separation>> {
        if (orders.isEmpty()) return emptyMap()
        return named.query(
            "select * from assembly_separation_balance where plant_id=:plant and order_id in (:orders) order by created_at,id",
            mapOf("plant" to plant, "orders" to orders),
        ) { row, index -> row.getObject("order_id", UUID::class.java) to separation.mapRow(row, index) }
            .groupBy({ it.first }, { it.second })
    }

    override fun touchParts(plant: String, parts: List<UUID>) {
        for (part in parts) {
            db.update(
                "insert into piece_account(plant_id,part_id) values(?,?) on duplicate key update part_id=values(part_id)",
                plant,
                part,
            )
        }
    }

    override fun insert(plant: String, order: UUID, key: UUID, quantity: Int, parts: Map<UUID, Int>, actor: Actor) {
        db.update(
            "insert into assembly_separation(plant_id,order_id,id,quantity,actor_issuer,actor_subject) values(?,?,?,?,?,?)",
            plant,
            order,
            key,
            quantity,
            actor.issuer,
            actor.subject,
        )
        for ((part, perKit) in parts) {
            db.update(
                "insert into assembly_component(plant_id,order_id,separation_id,part_id,per_kit) values(?,?,?,?,?)",
                plant,
                order,
                key,
                part,
                perKit,
            )
        }
    }

    override fun cancel(plant: String, order: UUID, key: UUID, actor: Actor) {
        db.update(
            """update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6),cancelled_issuer=?,cancelled_by=?
            where plant_id=? and order_id=? and id=? and not cancelled""",
            actor.issuer,
            actor.subject,
            plant,
            order,
            key,
        )
    }

    override fun cancelAll(plant: String, order: UUID) {
        db.update(
            "update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6) where plant_id=? and order_id=? and not cancelled",
            plant,
            order,
        )
    }

    override fun assigned(plant: String, order: UUID, receipt: UUID): Map<UUID, Int> = db.query(
        "select separation_id,quantity from assembly_receipt where plant_id=? and order_id=? and receipt_id=?",
        { row, _ -> row.getObject("separation_id", UUID::class.java) to row.getInt("quantity") },
        plant,
        order,
        receipt,
    ).toMap()

    override fun assign(plant: String, order: UUID, separation: UUID, receipt: UUID, quantity: Int) {
        db.update(
            """insert into assembly_receipt(plant_id,order_id,separation_id,receipt_id,quantity) values(?,?,?,?,?)
            on duplicate key update quantity=values(quantity)""",
            plant,
            order,
            separation,
            receipt,
            quantity,
        )
    }
}
