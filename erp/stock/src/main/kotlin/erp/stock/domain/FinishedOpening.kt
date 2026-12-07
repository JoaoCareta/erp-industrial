package erp.stock.domain

import erp.shared.kernel.ensureNoConflict
import erp.stock.api.KitBalance

/** Correção do inventário inicial de acabados, que só vale depois do registro e não tira kits já comprometidos. */
object FinishedOpening {
    /** O inventário inicial é registrado uma única vez; repetir a mesma requisição ([same]) é aceito. */
    fun registered(opened: Boolean, same: () -> Boolean) = ensureNoConflict(opened || same()) { "Inventário inicial já registrado" }

    /** O físico com a nova abertura ainda cobre o que as vendas reservam e as recontagens retêm. */
    fun requireCorrectable(current: KitBalance, opening: Int) {
        val after = current.copy(opening = opening.toLong())
        ensureNoConflict(after.physical - after.reserved - after.disputed >= 0) {
            "As vendas já comprometem mais kits do que a correção deixa"
        }
    }

    /** A gravação só acha a linha com o inventário inicial já registrado; sem ele, volta falsa e vira a recusa. */
    fun corrected(updated: Boolean) = ensureNoConflict(updated) { "Registre o inventário inicial antes de corrigi-lo" }
}
