package erp.purchasing.adapters.persistence

import erp.purchasing.application.MaterialPriceRepository
import erp.purchasing.domain.MaterialPrice
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcMaterialPrices(private val db: JdbcTemplate) : MaterialPriceRepository {
    override fun stored(plant: PlantId, materials: Set<UUID>): Map<UUID, MaterialPrice> = materials.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select material_id,unit_price,set_at from material_price where plant_id=?" +
                " and material_id in (${chunk.joinToString(",") { "?" }})",
            { row, _ ->
                row.getObject("material_id", UUID::class.java) to
                    MaterialPrice(Money.of(row.getBigDecimal("unit_price")), row.getObject("set_at", LocalDateTime::class.java))
            },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun typed(material: UUID): Boolean =
        db.one("select exists(select 1 from material_price where material_id=?)", Boolean::class.java, material)

    /** O instante é o do banco, em UTC, como o `created_at` das compras. */
    override fun store(plant: PlantId, material: UUID, price: Money, actor: Actor) {
        db.update(
            """insert into material_price(plant_id,material_id,unit_price,set_at,actor_subject,actor_issuer)
            values(?,?,?,utc_timestamp(6),?,?) on duplicate key update unit_price=values(unit_price),set_at=values(set_at),
            actor_subject=values(actor_subject),actor_issuer=values(actor_issuer)""",
            plant.value,
            material,
            price.amount,
            actor.subject,
            actor.issuer,
        )
    }
}
