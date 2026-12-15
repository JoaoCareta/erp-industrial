package erp.engineering.domain

import erp.shared.kernel.ensureNoConflict

/**
 * Excluir uma versão publicada da ficha (ADR 0020): ela some das listas, as OS criadas com ela continuam, e o número dela não
 * volta.
 */
object Removal {
    /**
     * A única versão da ficha citada em outra ficha ([cited]) fica: sem ela, o custo do subproduto sumiria das OS e o produto
     * não poderia ser publicado. [current] são as versões em uso, com a que se quer excluir.
     */
    fun requireSparable(item: Item, current: List<Int>, cited: () -> Boolean) = ensureNoConflict(current.size > 1 || !cited()) {
        "Esta é a única versão da ficha de ${item.value.code}, usada em outras fichas. Publique outra antes de excluir esta"
    }

    /** A OS nova não usa versão excluída; a que já existe segue com a dela. */
    fun requireCurrent(version: Int, removed: Boolean) =
        ensureNoConflict(!removed) { "A V$version desta ficha foi excluída. Escolha outra versão" }

    /** O que a auditoria diz da exclusão: a versão usada por OS ([erased] falso) fica guardada para elas. */
    fun detail(item: Item, version: Int, erased: Boolean): String {
        val kept = if (erased) "" else " (guardada para as OS)"
        return "${item.value.code} · ${item.value.name} · V$version$kept"
    }
}
