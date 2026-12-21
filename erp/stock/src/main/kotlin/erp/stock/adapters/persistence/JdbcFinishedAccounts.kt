package erp.stock.adapters.persistence

import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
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
    override fun balances(plant: PlantId, products: Collection<UUID>): Map<UUID, KitBalance> = products.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select product_id,opening,produced,sold+sale_returned,disputed,sale_reserved,sale_returned,
                opening_request is not null,bundle_separated,bundle_used from finished_stock
                where plant_id=? and product_id in (${chunk.joinToString(",") { "?" }})""",
            { row, _ ->
                row.getObject(1, UUID::class.java) to
                    KitBalance(
                        row.getLong(2),
                        row.getLong(3),
                        row.getLong(4),
                        row.getLong(5),
                        row.getLong(6),
                        row.getLong(7),
                        row.getBoolean(8),
                        row.getLong(9),
                        row.getLong(10),
                    )
            },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun products(plant: PlantId, product: UUID?): Set<UUID> = db.queryForList(
        "select product_id from finished_stock where plant_id=? and (? is null or product_id=?)",
        UUID::class.java,
        plant.value,
        product,
        product,
    ).filterNotNull().toSet()

    override fun lock(plant: PlantId, product: UUID) {
        db.update(
            "insert into finished_stock(plant_id,product_id) values(?,?) on duplicate key update product_id=values(product_id)",
            plant.value,
            product,
        )
    }

    override fun addProduced(plant: PlantId, product: UUID, quantity: Int) {
        db.update("update finished_stock set produced=produced+? where plant_id=? and product_id=?", quantity, plant.value, product)
    }

    override fun hold(plant: PlantId, product: UUID, kits: Int) {
        db.update("update finished_stock set disputed=disputed+? where plant_id=? and product_id=?", kits, plant.value, product)
    }

    override fun withdraw(plant: PlantId, product: UUID, kits: Int) = db.update(
        """update finished_stock set produced=produced-? where plant_id=? and product_id=?
            and produced>=? and opening+produced-sold-bundle_used-sale_reserved-bundle_separated-disputed>=?""",
        kits,
        plant.value,
        product,
        kits,
        kits,
    ) == 1

    override fun settle(plant: PlantId, product: UUID, kits: Int) = db.update(
        """update finished_stock set produced=produced-?,disputed=disputed-? where plant_id=? and product_id=?
            and produced>=? and disputed>=? and opening+produced-sold-bundle_used-sale_reserved-bundle_separated>=?""",
        kits,
        kits,
        plant.value,
        product,
        kits,
        kits,
        kits,
    ) == 1

    override fun reserveSale(plant: PlantId, product: UUID, quantity: Int) = db.update(
        """update finished_stock set sale_reserved=sale_reserved+? where plant_id=? and product_id=?
            and opening+produced-sold-bundle_used-sale_reserved-bundle_separated-disputed>=?""",
        quantity,
        plant.value,
        product,
        quantity,
    ) == 1

    override fun dispatchSale(plant: PlantId, product: UUID, quantity: Int) = db.update(
        """update finished_stock set sale_reserved=sale_reserved-?,sold=sold+?
            where plant_id=? and product_id=? and sale_reserved>=? and opening+produced-sold-bundle_used-bundle_separated-disputed>=?""",
        quantity,
        quantity,
        plant.value,
        product,
        quantity,
        quantity,
    ) == 1

    override fun cancelSale(plant: PlantId, product: UUID, quantity: Int) = db.update(
        "update finished_stock set sale_reserved=sale_reserved-? where plant_id=? and product_id=? and sale_reserved>=?",
        quantity,
        plant.value,
        product,
        quantity,
    ) == 1

    override fun inspectReturn(plant: PlantId, product: UUID, good: Int) = db.update(
        "update finished_stock set sold=sold-?,sale_returned=sale_returned+? where plant_id=? and product_id=? and sold>=?",
        good,
        good,
        plant.value,
        product,
        good,
    ) == 1

    /** Desfaz a [inspectReturn]: os kits voltam a contar como vendidos, desde que ainda estejam no disponível. */
    override fun reverseInspection(plant: PlantId, product: UUID, good: Int) = db.update(
        """update finished_stock set sold=sold+?,sale_returned=sale_returned-? where plant_id=? and product_id=?
            and sale_returned>=? and opening+produced-sold-bundle_used-sale_reserved-bundle_separated-disputed>=?""",
        good,
        good,
        plant.value,
        product,
        good,
        good,
    ) == 1

    override fun separateBundle(plant: PlantId, product: UUID, kits: Long) = db.update(
        """update finished_stock set bundle_separated=bundle_separated+? where plant_id=? and product_id=?
            and $AVAILABLE>=?""",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    override fun releaseBundle(plant: PlantId, product: UUID, kits: Long) = db.update(
        """update finished_stock set bundle_separated=bundle_separated-? where plant_id=? and product_id=?
            and bundle_separated>=?""",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    /** A conferência do kit tira os produtos do físico; a soltura da separação, feita antes, devolveu-os ao disponível. */
    override fun useBundle(plant: PlantId, product: UUID, kits: Long) = db.update(
        "update finished_stock set bundle_used=bundle_used+? where plant_id=? and product_id=? and $AVAILABLE>=?",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    override fun restoreBundle(plant: PlantId, product: UUID, kits: Long) = db.update(
        "update finished_stock set bundle_used=bundle_used-? where plant_id=? and product_id=? and bundle_used>=?",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    override fun open(plant: PlantId, product: UUID, request: UUID, quantity: Int, actor: Actor) = db.update(
        """update finished_stock set opening=?,opening_request=?,opening_actor=?,opening_issuer=?,
            opened_at=utc_timestamp(6) where plant_id=? and product_id=? and opening_request is null""",
        quantity,
        request,
        actor.subject,
        actor.issuer,
        plant.value,
        product,
    ) > 0

    override fun correctOpening(plant: PlantId, product: UUID, quantity: Int) = db.update(
        "update finished_stock set opening=? where plant_id=? and product_id=? and opening_request is not null",
        quantity,
        plant.value,
        product,
    ) > 0

    override fun openedWith(plant: PlantId, product: UUID, request: UUID, quantity: Int) = db.one(
        "select count(*) from finished_stock where plant_id=? and product_id=? and opening_request=? and opening=?",
        Int::class.java,
        plant.value,
        product,
        request,
        quantity,
    ) == 1
}

/** O disponível da conta de acabados em SQL, o mesmo de `KitBalance.available` (ADR 0028). */
private const val AVAILABLE = "opening+produced-sold-bundle_used-sale_reserved-bundle_separated-disputed"
