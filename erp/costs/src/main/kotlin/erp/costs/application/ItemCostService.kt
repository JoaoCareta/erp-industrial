package erp.costs.application

import erp.costs.domain.CalculatedCost
import erp.costs.domain.CostFields
import erp.costs.domain.CostRollup
import erp.costs.domain.ItemCost
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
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
     * O produto intermediário com ficha publicada entre os insumos, do produto intermediário ou da peça, entra pelo custo calculado dele, que soma os
     * níveis de baixo (ADR 0027); no kit, cada peça entra pela ficha congelada na versão, sobre os produtos intermediários dela
     * ([CostRollup.of]). Quem não vê custos ([visible]) recebe nulo, sem leitura de ficha nem de preço.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun itemCost(group: GroupId, plant: PlantId, item: UUID, method: String?, draft: UUID?, visible: CostFields): ItemCost? {
        val priceMethod = CostRollup.method(method)
        if (!visible.costs) return null
        val composition = compositions.composition(group, item, draft)
        val basis = basis(group, plant, priceMethod, listOf(composition) + composition.products.mapNotNull { it.sheet })
        return CostRollup.of(composition, priceMethod, basis.prices, basis.rates, basis.calculated)
    }

    /**
     * O custo calculado, com a precisão cheia, de cada produto do kit [kit] (ADR 0028), pela última ficha publicada dele, que a
     * simulação usa no lugar do preço; sem produtos, nada se lê.
     */
    fun products(group: GroupId, plant: PlantId, method: PriceMethod, kit: ItemComposition): List<CalculatedCost> {
        if (kit.products.isEmpty()) return emptyList()
        val basis = basis(group, plant, method, kit.products.mapNotNull { it.sheet })
        return CostRollup.products(kit, basis.prices, basis.rates, basis.calculated)
    }

    /**
     * Os preços dos insumos das fichas [sheets] e das peças congeladas nelas, numa leitura, as taxas da fábrica e o custo calculado
     * dos produtos intermediários que elas alcançam (ADR 0027).
     */
    private fun basis(group: GroupId, plant: PlantId, method: PriceMethod, sheets: List<ItemComposition>): Basis {
        val frozen = sheets.flatMap { it.parts }
        val used = (frozen + sheets).flatMap { it.inputs }.map { it.materialId }.toSet() - frozen.map { it.itemId }.toSet()
        val nested = compositions.nested(group, used)
        val unitCosts = prices.unitCosts(group, plant, method, used + nested.flatMap { it.inputs }.map { it.materialId })
        val stored = rates.stored(plant)
        return Basis(unitCosts, stored, CostRollup.calculated(nested, unitCosts, stored))
    }

    private class Basis(val prices: Map<UUID, UnitPrice>, val rates: Map<String, BigDecimal>, val calculated: List<CalculatedCost>)

    /**
     * O custo calculado, com a precisão cheia, de cada produto intermediário com ficha publicada entre [items], que a simulação do kit
     * usa no lugar do preço de Compras, com os níveis de baixo somados; os demais ficam de fora. Os preços dos insumos de todas
     * as fichas vêm numa leitura só.
     */
    fun calculated(group: GroupId, plant: PlantId, method: PriceMethod, items: Set<UUID>): List<CalculatedCost> {
        val found = compositions.nested(group, items)
        if (found.isEmpty()) return emptyList()
        val unitCosts = prices.unitCosts(group, plant, method, found.flatMap { it.inputs }.map { it.materialId }.toSet())
        val stored = rates.stored(plant)
        return CostRollup.calculated(found, unitCosts, stored).filter { it.itemId in items }
    }
}
