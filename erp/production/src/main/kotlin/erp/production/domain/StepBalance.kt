package erp.production.domain

/**
 * Saldo numérico de uma etapa, do lote e do excedente ([ExcessRules]); o contrato o leva como texto para não perder precisão no
 * navegador.
 */
internal data class StepBalance(
    val available: Long,
    val done: Long,
    val lost: Long,
    val excessAvailable: Long = 0,
    val excessDone: Long = 0,
    val excessLost: Long = 0,
    val fromStock: Long = 0,
    val withPartner: Long = 0,
)
