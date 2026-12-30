package erp.stock.domain

import erp.access.api.AuditedOperation

/** Exemplo ruim do `HarnessSelfTest`: no Estoque, uma chave da Produção, uma do Acesso e uma que o próprio Estoque já declara. */
enum class OperationFixture(override val key: String) : AuditedOperation {
    RELEASE("production.release"),
    ACCOUNT("account.create"),
    REVERSAL("stock.reverse"),
}

/** Exemplo ruim do `HarnessSelfTest`: a operação solta, fora de um enum. */
class LooseOperationFixture(override val key: String) : AuditedOperation
