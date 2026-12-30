package erp.engineering.application

import erp.access.api.OperationAudit
import erp.engineering.domain.Kind
import erp.engineering.domain.Removal
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Excluir uma versão publicada da ficha de um produto, produto intermediário ou peça (ADR 0020). */
@Service
class SheetRemovalService(
    private val sheets: SheetRepository,
    private val removals: SheetRemovalRepository,
    private val composition: SheetComposition,
    private val intermediateProducts: IntermediateProductSheetRepository,
    private val catalog: CatalogService,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * A versão some das listas; a usada por alguma OS fica guardada para ela. Atômica: a trava do catálogo do grupo, a mesma da
     * publicação, e depois a da versão, que a criação da OS também pega ([SheetRemovalRepository.share]). Excluir de novo a
     * mesma versão não faz nada.
     */
    @Transactional
    fun remove(group: GroupId, plant: PlantId, kind: Kind, owner: UUID, version: Int, actor: Actor) {
        sheets.lockCatalog(group)
        val item = Removal.owner(catalog.get(group, owner, kind))
        if (removals.removed(group, owner, version)) return
        val draft = removals.lock(owner, version) ?: notFound("Versão publicada ausente")
        val current = removals.current(owner)
        Removal.requireSparable(item, current) { sheets.mentions(group, owner) }
        requireReturnable(group, owner, version, current)
        val erased = removals.remove(owner, version, draft, actor)
        audit.record(
            actor,
            EngineeringOperation.SHEET_REMOVE,
            "$plant/catalog/$kind/$owner/$version",
            Removal.detail(item, version, erased),
        )
        events.publishEvent(CatalogChanged(group))
    }

    /**
     * A versão que volta a valer ainda cabe entre as fichas de hoje. Cada leitura só acha a ficha do seu tipo; a da peça não
     * tem regra que dependa das outras fichas.
     */
    private fun requireReturnable(group: GroupId, owner: UUID, version: Int, current: List<Int>) {
        val returning = Removal.returning(version, current) ?: return
        requireProduct(group, owner, version, returning)
        requireIntermediateProduct(group, owner, version, returning)
    }

    private fun requireProduct(group: GroupId, owner: UUID, version: Int, returning: Int) {
        val sheet = sheets.publication(group, owner, returning)?.snapshot ?: return
        Removal.requirePublishable(version, returning) { composition.require(group, owner, sheet) }
    }

    private fun requireIntermediateProduct(group: GroupId, owner: UUID, version: Int, returning: Int) {
        val sheet = intermediateProducts.publication(group, owner, returning)?.snapshot?.sheet ?: return
        Removal.requirePublishable(version, returning) { composition.require(group, owner, sheet) }
    }
}
