package erp.production.application

import erp.access.api.AuditedOperation

/** As operações da Produção que vão para a auditoria do Acesso, pela chave gravada. */
enum class ProductionOperation(override val key: String) : AuditedOperation {
    ORDER_RELEASE("production.release"),
    ORDER_CLOSE("production.close"),
    STAGE_REPORT_REVERSAL("production.report.reverse"),
    STAGE_REPORT_WORKED_CORRECTION("production.report.worked"),

    /** A recontagem de uma conferência de kits, a divergência que a refeita substituiu e a conciliação (terceiro dia, T1-18). */
    KIT_RECOUNT("production.recount"),
    KIT_RECOUNT_REPLACE("production.recount.replace"),
    KIT_RECOUNT_RESOLVE("production.recount.resolve"),

    /** A perda da unidade que terminou o roteiro do produto sem conferência, apontada na conferência (A1). */
    ORDER_FINISHED_LOSS("production.finished.loss"),
}
