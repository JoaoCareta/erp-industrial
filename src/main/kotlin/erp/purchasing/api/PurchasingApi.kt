package erp.purchasing.api

import java.math.BigDecimal
import java.util.UUID

@Suppress("EnumEntryName")
enum class PriceMethod { last, average }

/** Preço das compras efetivas da fábrica, usado pela simulação de custos. */
fun interface PurchasePrices {
    fun unitCosts(plant: String, method: PriceMethod): Map<UUID, BigDecimal>
}
