package erp.engineering.application

import erp.engineering.api.SheetVersion
import erp.productivity.api.OrderSheet
import erp.productivity.api.StageKey
import erp.productivity.api.StageTimes
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import org.springframework.stereotype.Service
import java.math.BigDecimal

/** Os minutos das etapas para a Produtividade: os das fichas de produto, com as peças congeladas, e os das de produto intermediário. */
@Service
class PublishedStageTimes(private val products: SheetRepository, private val intermediateProducts: IntermediateProductSheetRepository) :
    StageTimes {
    override fun minutes(group: GroupId, sheets: Set<OrderSheet>): Map<StageKey, Quantity> {
        val versions = sheets.map { SheetVersion(it.product, it.version) }
        val kits = products.publications(group, versions).map { keyed(it, it.snapshot.stepMinutes()) }
        val items = intermediateProducts.publications(group, versions).map { keyed(it, it.snapshot.stepMinutes()) }
        return (kits + items).flatten().toMap()
    }

    private fun keyed(stored: StoredPublication<*>, minutes: List<List<BigDecimal>>): List<Pair<StageKey, Quantity>> {
        val sheet = OrderSheet(stored.product, stored.version)
        return minutes.flatMapIndexed { piece, steps ->
            steps.mapIndexed { step, time -> StageKey(sheet, piece, step) to Quantity.of(time) }
        }
    }
}
