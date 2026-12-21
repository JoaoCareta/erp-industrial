package erp.stock.domain

import erp.shared.kernel.ensureNoConflict

/**
 * As baixas da conta de acabados (`finished_stock`) são condicionais no banco, `where saldo >= ?`: a gravação que não achou
 * saldo volta falsa, e aqui ela vira a recusa. Sob a trava da venda isso não acontece; a recusa protege o saldo de uma
 * corrida ou de uma correção que a trava não previu, em vez de deixar o `CHECK` do banco estourar.
 */
object FinishedDebit {
    fun reserved(debited: Boolean) = ensureNoConflict(debited) { "Saldo de acabados insuficiente" }

    fun dispatched(debited: Boolean) = ensureNoConflict(debited) { "Saldo físico comprometido pela recontagem" }

    fun cancelled(debited: Boolean) = ensureNoConflict(debited) { "A reserva de unidades é menor que a venda cancelada" }

    fun returned(debited: Boolean) = ensureNoConflict(debited) { "A devolução passa das unidades vendidas" }

    fun inspectionReversed(debited: Boolean) =
        ensureNoConflict(debited) { "As unidades aproveitáveis da inspeção já saíram do disponível de acabados" }

    fun withdrawn(debited: Boolean) = ensureNoConflict(debited) { "Saldo de acabados insuficiente" }

    fun settled(debited: Boolean) = ensureNoConflict(debited) { "Saldo físico comprometido pelas vendas" }

    /** A separação do kit (ADR 0028) não acha o produto no disponível, ou devolve mais do que tinha separado ou usado. */
    fun bundled(debited: Boolean) = ensureNoConflict(debited) { "Saldo de acabados insuficiente para o kit" }
}
