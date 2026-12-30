package erp.stock.domain

import erp.shared.kernel.ensureNoConflict

/** O inventário inicial de acabados; depois dele, ou do primeiro ajuste do estoque (ADR 0055), quem corrige o saldo é o ajuste. */
object FinishedOpening {
    /** O inventário inicial é registrado uma única vez, e só no produto nunca ajustado; repetir a mesma requisição ([same]) é aceito. */
    fun registered(opened: Boolean, same: () -> Boolean) = ensureNoConflict(opened || same()) { "Inventário inicial já registrado" }
}
