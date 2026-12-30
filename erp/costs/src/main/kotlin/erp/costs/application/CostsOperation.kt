package erp.costs.application

import erp.access.api.AuditedOperation

/** As operações de Custos que vão para a auditoria do Acesso, pela chave gravada. */
enum class CostsOperation(override val key: String) : AuditedOperation {
    CHANNEL_CHANGE("costs.channel.change"),
    LISTING_CHANGE("costs.listing.change"),
    STAGE_RATE_CHANGE("costs.stage-rate.change"),
    BASE_PRICE_CHANGE("costs.base-price.change"),
}
