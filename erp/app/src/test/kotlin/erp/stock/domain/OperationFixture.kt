package erp.stock.domain

import erp.access.api.AuditedOperation

/** Exemplo ruim do `HarnessSelfTest`: no Estoque, uma chave da Produção e uma que o próprio Estoque já declara. */
enum class OperationFixture(override val key: String) : AuditedOperation {
    RELEASE("production.release"),
    REVERSAL("stock.reverse"),
}
