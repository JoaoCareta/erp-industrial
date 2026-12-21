package erp.stock.adapters.persistence

import erp.shared.kernel.PlantId
import erp.stock.application.BundleAccounts
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** As colunas de kit de produtos da conta de acabados (ADR 0028); cada uma tem o seu teto no próprio `update`. */
@Repository
class JdbcBundleAccounts(private val db: JdbcTemplate) : BundleAccounts {
    override fun separate(plant: PlantId, product: UUID, kits: Long) = db.update(
        """update finished_stock set bundle_separated=bundle_separated+? where plant_id=? and product_id=?
            and $AVAILABLE>=?""",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    override fun release(plant: PlantId, product: UUID, kits: Long) = db.update(
        """update finished_stock set bundle_separated=bundle_separated-? where plant_id=? and product_id=?
            and bundle_separated>=?""",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    /** A conferência do kit tira os produtos do físico; a soltura da separação, feita antes, devolveu-os ao disponível. */
    override fun use(plant: PlantId, product: UUID, kits: Long) = db.update(
        "update finished_stock set bundle_used=bundle_used+? where plant_id=? and product_id=? and $AVAILABLE>=?",
        kits,
        plant.value,
        product,
        kits,
    ) == 1

    override fun restore(plant: PlantId, product: UUID, kits: Long) = db.update(
        "update finished_stock set bundle_used=bundle_used-? where plant_id=? and product_id=? and bundle_used>=?",
        kits,
        plant.value,
        product,
        kits,
    ) == 1
}
