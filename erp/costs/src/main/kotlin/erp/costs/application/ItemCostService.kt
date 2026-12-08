package erp.costs.application

import erp.costs.domain.CalculatedCost
import erp.costs.domain.CostFields
import erp.costs.domain.CostRollup
import erp.costs.domain.ItemCost
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Custo por unidade calculado da ficha do item (composição, decisão 6), pelo preço em uso no método da simulação. */
@Service
class ItemCostService(
    private val compositions: CompositionCatalog,
    private val prices: PurchasePrices,
    private val rates: StageRateRepository,
) {
    /**
     * O custo da última ficha publicada de [item] ou, com [draft], o do rascunho salvo, conferido com os cadastros de agora.
     * Na peça, o subproduto com ficha publicada entre os insumos entra pelo custo calculado dele. Quem não vê custos
     * ([visible]) recebe nulo, sem leitura de ficha nem de preço.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun itemCost(group: GroupId, plant: PlantId, item: UUID, method: String?, draft: UUID?, visible: CostFields): ItemCost? {
        val priceMethod = CostRollup.method(method)
        if (!visible.costs) return null
        val composition = composition(group, item, draft)
        val nested = compositions.compositions(group, composition.inputs.map { it.materialId }.toSet()).values
        val unitCosts = prices.unitCosts(plant, priceMethod, (nested + composition).flatMap { it.inputs }.map { it.materialId }.toSet())
        val stored = rates.stored(plant)
        val calculated = nested.map { CostRollup.calculated(it, unitCosts, stored) }
        return CostRollup.of(composition, priceMethod, unitCosts, stored, calculated)
    }

    /**
     * O custo calculado, com a precisão cheia, de cada subproduto com ficha publicada entre [items], que a simulação do kit
     * usa no lugar do preço de Compras; os demais ficam de fora. Os preços dos insumos de todas as fichas vêm numa leitura só.
     */
    fun calculated(group: GroupId, plant: PlantId, method: PriceMethod, items: Set<UUID>): List<CalculatedCost> {
        val found = compositions.compositions(group, items).values
        if (found.isEmpty()) return emptyList()
        val unitCosts = prices.unitCosts(plant, method, found.flatMap { it.inputs }.map { it.materialId }.toSet())
        val stored = rates.stored(plant)
        return found.map { CostRollup.calculated(it, unitCosts, stored) }
    }

    private fun composition(group: GroupId, item: UUID, draft: UUID?): ItemComposition = if (draft == null) {
        compositions.compositions(group, setOf(item))[item] ?: notFound("Ficha publicada ausente")
    } else {
        compositions.draft(group, item, draft)
    }
}
