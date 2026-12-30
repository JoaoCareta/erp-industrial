package erp.productivity.application

import erp.access.api.AuditedOperation

/** As operações da Produtividade que vão para a auditoria do Acesso, pela chave gravada. */
enum class ProductivityOperation(override val key: String) : AuditedOperation {
    MAINTENANCE_REVERSAL("productivity.maintenance.reverse"),
}
