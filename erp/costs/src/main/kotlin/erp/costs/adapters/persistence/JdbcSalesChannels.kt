package erp.costs.adapters.persistence

import erp.costs.application.ChannelTerms
import erp.costs.application.SalesChannelRepository
import erp.costs.domain.ChannelRates
import erp.costs.domain.ChannelSettings
import erp.costs.domain.SalesChannels
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

private fun ResultSet.amount(column: String) = getLong(column).takeUnless { wasNull() }

private fun ResultSet.rate(column: String) = amount(column)?.let(::BasisPoints)

private fun ResultSet.channel() = ChannelSettings(
    getString("channel_id"),
    getString("name"),
    getBoolean("active"),
    ChannelRates(rate("commission_bp"), amount("fixed_cents"), rate("payment_bp"), rate("tax_bp")),
    amount("reference_cents"),
    amount("fixed_override_cents"),
)

@Repository
class JdbcSalesChannels(private val db: JdbcTemplate) : SalesChannelRepository {
    override fun stored(plant: PlantId, product: UUID?): List<ChannelSettings> = db.query(
        """select c.*,p.reference_cents,p.fixed_override_cents from sales_channel c
        left join product_channel_price p on p.plant_id=c.plant_id and p.channel_id=c.channel_id and p.product_id=?
        where c.plant_id=? order by c.name_key,c.channel_id""",
        { row, _ -> row.channel() },
        product,
        plant.value,
    )

    override fun listed(plant: PlantId, products: Collection<UUID>): Map<UUID, List<ChannelSettings>> =
        products.chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select p.product_id,c.*,p.reference_cents,p.fixed_override_cents from product_channel_price p
                join sales_channel c on c.plant_id=p.plant_id and c.channel_id=p.channel_id
                where p.plant_id=? and p.product_id in (${chunk.joinToString(",") { "?" }})""",
                { row, _ -> row.getObject("product_id", UUID::class.java) to row.channel() },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }, { it.second })

    override fun lockState(plant: PlantId, channelId: String): Pair<String, Boolean>? = db.query(
        "select name,active from sales_channel where plant_id=? and channel_id=? for update",
        { row, _ -> row.getString("name") to row.getBoolean("active") },
        plant.value,
        channelId,
    ).singleOrNull()

    override fun store(plant: PlantId, channel: ChannelSettings) {
        val rates = channel.rates
        db.update(
            """insert into sales_channel(plant_id,channel_id,name,name_key,active,commission_bp,fixed_cents,payment_bp,tax_bp)
            values(?,?,?,?,?,?,?,?,?) on duplicate key update name=values(name),name_key=values(name_key),active=values(active),
            commission_bp=values(commission_bp),fixed_cents=values(fixed_cents),payment_bp=values(payment_bp),tax_bp=values(tax_bp)""",
            plant.value, channel.id, channel.name, SalesChannels.nameKey(channel.name), channel.active,
            rates.commission?.value, rates.fixed, rates.payment?.value, rates.tax?.value,
        )
    }

    override fun storeListing(group: GroupId, plant: PlantId, product: UUID, channel: ChannelSettings) {
        db.update(
            """insert into product_channel_price(group_id,plant_id,product_id,channel_id,reference_cents,fixed_override_cents)
            values(?,?,?,?,?,?) on duplicate key update reference_cents=values(reference_cents),
            fixed_override_cents=values(fixed_override_cents)""",
            group.value,
            plant.value,
            product,
            channel.id,
            channel.ref,
            channel.fixedOverride,
        )
    }

    override fun basePrice(plant: PlantId, product: UUID): Long? = db.query(
        "select price_cents from product_base_price where plant_id=? and product_id=?",
        { row, _ -> row.getLong(1) },
        plant.value,
        product,
    ).singleOrNull()

    override fun basePrices(plant: PlantId, products: Collection<UUID>): Map<UUID, Long> = products.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select product_id,price_cents from product_base_price where plant_id=? and product_id in (${chunk.joinToString(",") { "?" }})",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getLong(2) },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun storeBasePrice(group: GroupId, plant: PlantId, product: UUID, cents: Long?) {
        if (cents == null) {
            db.update("delete from product_base_price where plant_id=? and product_id=?", plant.value, product)
        } else {
            db.update(
                """insert into product_base_price(group_id,plant_id,product_id,price_cents) values(?,?,?,?)
                on duplicate key update price_cents=values(price_cents)""",
                group.value,
                plant.value,
                product,
                cents,
            )
        }
    }

    override fun activeTerms(plant: PlantId, products: Collection<UUID>): List<ChannelTerms> = products.chunked(IN_CHUNK).flatMap { ids ->
        db.query(
            """select p.product_id,c.name,p.reference_cents,c.commission_bp from product_channel_price p
            join sales_channel c on c.plant_id=p.plant_id and c.channel_id=p.channel_id
            where p.plant_id=? and p.product_id in (${ids.joinToString(",") { "?" }}) and c.active order by c.name,c.channel_id""",
            { row, _ -> ChannelTerms(row.getObject(1, UUID::class.java), row.getString(2), row.getBigDecimal(3), row.getBigDecimal(4)) },
            plant.value,
            *ids.toTypedArray(),
        )
    }
}
