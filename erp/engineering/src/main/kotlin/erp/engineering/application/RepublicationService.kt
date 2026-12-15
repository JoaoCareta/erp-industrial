package erp.engineering.application

import erp.engineering.domain.FrozenPart
import erp.engineering.domain.Republication
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Os produtos desatualizados pela ficha republicada de uma peça e a nova versão de cada um (composição, 4.5). */
@Service
class RepublicationService(
    private val reads: CompositionReads,
    private val partSheets: PartSheetRepository,
    private val sheets: SheetRepository,
    private val service: SheetService,
) {
    /** Os produtos ativos cuja última versão congela uma ficha de [part] que não é a publicada agora. */
    fun outdated(group: GroupId, part: UUID): List<FrozenPart> {
        val current = partSheets.versions(group, part).maxOrNull() ?: return emptyList()
        return Republication.outdated(reads.frozen(group, part), current)
    }

    /**
     * A ficha da última versão do produto, publicada de novo pelo caminho de sempre ([SheetService.publish]): a mesma trava do
     * catálogo, as mesmas recusas e, de cada peça, a ficha publicada de hoje. A trava vem antes de ler as versões, então a
     * segunda tela que pede a mesma versão espera e recebe 409.
     */
    @Transactional
    fun republish(group: GroupId, product: UUID, version: Int, actor: Actor, plant: PlantId, authorName: String?): Int {
        sheets.lockCatalog(group)
        val sheet = service.version(group, product, version).snapshot.sheet
        Republication.requireLatest(version, sheets.versions(group, product).maxOrNull())
        val draft = service.create(group, product, sheet)
        return service.publish(group, product, draft.id, draft.revision, actor, plant, authorName)
    }
}
