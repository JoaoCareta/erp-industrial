package erp.stock.domain

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.stock.api.PriceInUse

/**
 * Preço total do estoque de uma matéria-prima (decisão de 11/12/2026): o físico ao preço por unidade em uso de Compras,
 * arredondado aos centavos. Sem preço em uso, ou com o custo calculado pela ficha publicada do produto intermediário, não há valor.
 */
object StockValue {
    fun of(physical: Quantity, price: PriceInUse?): Money? = price?.unitPrice?.let { it * physical }
}
