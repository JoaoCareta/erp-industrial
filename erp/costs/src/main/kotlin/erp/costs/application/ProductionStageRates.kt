package erp.costs.application

import erp.production.api.StageHourlyRates
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service

/** O R$/hora gravado de cada etapa, que a Produção usa no custo do excedente que entra no estoque de peças. */
@Service
class ProductionStageRates(private val rates: StageRateRepository) : StageHourlyRates {
    override fun rates(plant: PlantId): Map<String, Money> = rates.stored(plant).mapValues { Money.of(it.value) }
}
