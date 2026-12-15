package erp.engineering.application

import erp.engineering.domain.Composition
import erp.engineering.domain.PublicationSnapshot
import erp.shared.kernel.GroupId
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * A ficha de produto entre as outras publicadas, para quem a publica e para quem, ao excluir uma versão, a traz de volta. Quem
 * chama já tem a trava do catálogo do grupo.
 */
@Component
class SheetComposition(private val materials: MaterialReferenceRepository) {
    /** Recusa a ficha [snapshot] do [product] que fecha um ciclo ou produz a matéria-prima de um subproduto. */
    fun require(group: GroupId, product: UUID, snapshot: PublicationSnapshot) {
        val uses = materials.materialUses(group, null).filter { it.parent.id != product }
            .mapNotNull { use -> use.output?.let { use.input.id to it.id } }
            .groupBy({ it.first }) { it.second }.mapValues { it.value.toSet() }
        Composition.requireAcyclic(snapshot.sheet, uses, snapshot.kitMaterials().map { it.names.material.id }.toSet())
        Composition.requireOutputNotRaw(snapshot.sheet) { materials.inSubproductSheet(group, it) }
    }
}
