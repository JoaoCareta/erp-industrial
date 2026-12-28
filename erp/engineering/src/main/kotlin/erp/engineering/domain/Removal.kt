package erp.engineering.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict

/**
 * Excluir uma versão publicada da ficha (ADR 0020): ela some das listas, as OS criadas com ela continuam, e o número dela não
 * volta.
 */
object Removal {
    /**
     * A única versão da ficha citada em outra ficha ([cited]) fica: sem ela, o custo do produto intermediário sumiria das OS e o produto
     * não poderia ser publicado. A ficha que cita pode ser uma versão já excluída, guardada para as OS dela. [current] são as
     * versões em uso, com a que se quer excluir.
     */
    fun requireSparable(item: Item, current: List<Int>, cited: () -> Boolean) = ensureNoConflict(current.size > 1 || !cited()) {
        "Esta é a única versão da ficha de ${item.value.code}, usada em outras fichas ou em versões guardadas para as OS. " +
            "Publique outra antes de excluir esta"
    }

    /** A versão que volta a valer sem a [version]; nula quando a [version] não é a mais nova das [current], ou é a única. */
    fun returning(version: Int, current: List<Int>): Int? = current.filter { it != version }.maxOrNull()?.takeIf { it < version }

    /**
     * O cadastro de que se exclui uma versão. O produto intermediário que voltou a matéria-prima guarda a ficha sem uso, e nenhuma versão dela
     * sai: a que voltaria a valer não passaria pela conferência de ciclo (ADR 0027).
     */
    fun owner(item: Item): Item = if (item.kind == Kind.MATERIAL) item.asIntermediateProduct() else item

    /**
     * A ficha de produto ou de produto intermediário que volta a valer (a [returning]) passa pela mesma conferência de quem publica
     * ([check]): as outras fichas podem ter mudado enquanto a versão que sai valia. A recusa diz o que ela tem.
     */
    fun requirePublishable(version: Int, returning: Int, check: () -> Unit) = try {
        check()
    } catch (refused: DomainError.Conflict) {
        conflict(
            "Sem a V$version volta a valer a V$returning, que hoje não poderia ser publicada. ${refused.message}. " +
                "Publique outra versão antes de excluir a V$version",
        )
    }

    /** Versão excluída não vale para OS nova nem para consulta na Engenharia; a OS que já existe segue com a dela. */
    fun requireCurrent(version: Int, removed: Boolean) =
        ensureNoConflict(!removed) { "A V$version desta ficha foi excluída. Escolha outra versão" }

    /** O que a auditoria diz da exclusão: a versão usada por OS ([erased] falso) fica guardada para elas. */
    fun detail(item: Item, version: Int, erased: Boolean): String {
        val kept = if (erased) "" else " (guardada para as OS)"
        return "${item.value.code} · ${item.value.name} · V$version$kept"
    }
}
