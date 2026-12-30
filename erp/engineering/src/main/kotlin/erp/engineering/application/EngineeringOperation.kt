package erp.engineering.application

import erp.access.api.AuditedOperation

/** As operações da Engenharia que vão para a auditoria do Acesso, pela chave gravada. */
enum class EngineeringOperation(override val key: String) : AuditedOperation {
    CATALOG_REMOVE("engineering.catalog.remove"),
    SHEET_REMOVE("engineering.sheet.remove"),
}
