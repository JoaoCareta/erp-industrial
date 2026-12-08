package erp.costs.domain

import erp.access.api.Permission
import erp.access.api.RecordScope

/** Campos protegidos de Custos que a pessoa enxerga: custos de produção, preços comerciais e margens (taxas do canal). */
data class CostFields(val costs: Boolean, val prices: Boolean, val margin: Boolean) {
    /** Um preço comercial, nulo para quem não vê preços. */
    fun price(value: Long?): Long? = value.takeIf { prices }

    companion object {
        val ALL = CostFields(costs = true, prices = true, margin = true)

        /** Conta sem política gerenciada (legado) enxerga todos os campos da ação concedida. */
        fun of(scope: RecordScope) = if (scope.legacy) {
            ALL
        } else {
            CostFields(
                scope.allowsField(Permission.COSTS_COSTS),
                scope.allowsField(Permission.COSTS_PRICES),
                scope.allowsField(Permission.COSTS_MARGIN),
            )
        }

        /** Os campos informados à tela: só a conta com política gerenciada os recebe; a legada vê todos sem precisar deles. */
        fun informed(scope: RecordScope): CostFields? = of(scope).takeUnless { scope.legacy }
    }
}
