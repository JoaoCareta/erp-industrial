package erp.sales.application

import erp.access.api.AuditedOperation

/** As operações de Vendas que vão para a auditoria do Acesso, pela chave gravada. */
enum class SalesOperation(override val key: String) : AuditedOperation {
    SALE_CANCEL("sales.cancel"),
}
