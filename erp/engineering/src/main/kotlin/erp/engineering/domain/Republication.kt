package erp.engineering.domain

import erp.shared.kernel.ensureNoConflict
import java.util.UUID

/** Produto ativo cuja última versão ([version]) congela a ficha de uma peça na versão [partVersion] (composição, 4.5). */
data class FrozenPart(val productId: UUID, val code: String, val name: String, val version: Int, val partVersion: Int)

/** "Publicar nova versão" do produto desatualizado pela ficha republicada de uma peça (composição, 4.5). */
object Republication {
    /**
     * Os produtos desatualizados: os que congelam outra versão da ficha da peça que não a [current], a publicada agora. A
     * congelada é maior quando a versão mais nova da peça foi excluída.
     */
    fun outdated(frozen: List<FrozenPart>, current: Int): List<FrozenPart> = frozen.filter { it.partVersion != current }

    /** A nova versão parte só da última ([latest]): a tela que ainda mostra uma anterior recebe 409. */
    fun requireLatest(version: Int, latest: Int?) = ensureNoConflict(version == latest) {
        "A versão $version não é mais a última do produto; recarregue a ficha"
    }
}
