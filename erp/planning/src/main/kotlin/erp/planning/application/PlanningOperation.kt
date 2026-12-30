package erp.planning.application

import erp.access.api.AuditedOperation

/** As operações do Planejamento que vão para a auditoria do Acesso, pela chave gravada. */
enum class PlanningOperation(override val key: String) : AuditedOperation {
    SEPARATION_CANCEL("planning.separation.cancel"),
}
