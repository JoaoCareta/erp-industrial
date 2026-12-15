package erp.engineering.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict
import java.util.UUID

/**
 * Excluir uma versão publicada da ficha (ADR 0020): ela some das listas, as OS criadas com ela continuam, e o número dela não
 * volta.
 */
object Removal {
    /**
     * A única versão da ficha citada em outra ficha ([cited]) fica: sem ela, o custo do subproduto sumiria das OS e o produto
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
     * A ficha de subproduto que volta a valer ([sheet], a [returning]) passa pela regra de quem publica: não existe subproduto de
     * subproduto (composição, decisão 3), e uma matéria-prima dela pode ter virado subproduto ([subproducts]) enquanto a versão
     * que sai valia.
     */
    fun requireRawInputs(version: Int, returning: Int, sheet: SubproductSnapshot, subproducts: Set<UUID>) {
        val code = sheet.materials.map { it.material }.firstOrNull { it.id in subproducts }?.value?.code
        ensureNoConflict(code == null) {
            "Sem a V$version volta a valer a V$returning, que usa $code como matéria-prima, e $code agora é um subproduto. " +
                "Publique outra versão antes de excluir a V$version"
        }
    }

    /**
     * A ficha de produto que volta a valer (a [returning]) passa pela mesma conferência de quem publica ([check]): as outras
     * fichas podem ter mudado enquanto a versão que sai valia. A recusa diz o que ela tem.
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
