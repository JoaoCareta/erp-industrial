package erp.purchasing.application

import erp.access.api.AuditedOperation

/** As operações de Compras que vão para a auditoria do Acesso, pela chave gravada. */
enum class PurchasingOperation(override val key: String) : AuditedOperation {
    PURCHASE_REVERSAL("purchasing.reverse"),
    PURCHASE_PRICE_CHANGE("purchasing.price.change"),
}
