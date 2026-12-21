package erp.stock.domain

import erp.shared.kernel.ensureNoConflict
import erp.stock.api.KitBalance

/** Correção do inventário inicial de acabados, que só vale depois do registro e não tira kits já comprometidos. */
object FinishedOpening {
    /** O inventário inicial é registrado uma única vez; repetir a mesma requisição ([same]) é aceito. */
    fun registered(opened: Boolean, same: () -> Boolean) = ensureNoConflict(opened || same()) { "Inventário inicial já registrado" }

    /**
     * O físico com a nova abertura ainda cobre o que as vendas reservam, as recontagens retêm e os kits separaram (ADR 0028);
     * a recusa diz o mínimo da abertura (Dia na fábrica, R1-08).
     */
    fun requireCorrectable(current: KitBalance, opening: Int) {
        val least = current.opening - (current.unreserved - current.disputed)
        ensureNoConflict(opening >= least) {
            "As vendas já comprometem $least ${if (least == 1L) "unidade" else "unidades"}: o saldo inicial correto é de no mínimo $least"
        }
    }

    /** A gravação só acha a linha com o inventário inicial já registrado; sem ele, volta falsa e vira a recusa. */
    fun corrected(updated: Boolean) = ensureNoConflict(updated) { "Registre o inventário inicial antes de corrigi-lo" }
}
