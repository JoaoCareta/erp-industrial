package erp.engineering.application

import erp.engineering.domain.Composition
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.PublicationSnapshot
import erp.shared.kernel.GroupId
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * A ficha entre as outras publicadas, para quem a publica e para quem, ao excluir uma versão, a traz de volta: ela não fecha um
 * ciclo. Quem chama já tem a trava do catálogo do grupo.
 */
@Component
class SheetComposition(private val materials: MaterialReferenceRepository) {
    /** A ficha [snapshot] do [product], que só produz material no formato antigo com destino. */
    fun require(group: GroupId, product: UUID, snapshot: PublicationSnapshot) = Composition.requireAcyclic(
        snapshot.sheet,
        materials.feeds(group, product),
        snapshot.kitMaterials().map { it.names.material.id }.toSet(),
    )

    /** A ficha [sheet] do [intermediateProduct], que pode levar outros produtos intermediários (ADR 0027). */
    fun require(group: GroupId, intermediateProduct: UUID, sheet: IntermediateProductSheet) = Composition.requireAcyclic(
        intermediateProduct,
        sheet.materials.map {
            it.materialId
        }.toSet(),
        materials.feeds(group, intermediateProduct),
    )
}
