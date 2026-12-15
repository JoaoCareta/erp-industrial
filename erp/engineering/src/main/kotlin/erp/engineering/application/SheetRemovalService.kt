package erp.engineering.application

import erp.access.api.AuditedOperation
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

/** Excluir uma versão publicada da ficha de um produto, subproduto ou peça (ADR 0020). */
@Service
class SheetRemovalService(
    private val sheets: SheetRepository,
    private val removals: SheetRemovalRepository,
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
        val item = catalog.get(group, owner, kind)
        if (removals.removed(group, owner, version)) return
        val draft = removals.lock(owner, version) ?: notFound("Versão publicada ausente")
        Removal.requireSparable(item, removals.current(owner)) { sheets.mentions(group, owner) }
        val erased = removals.remove(owner, version, draft, actor)
        audit.record(actor, AuditedOperation.SHEET_REMOVE, "$plant/catalog/$kind/$owner/$version", Removal.detail(item, version, erased))
        events.publishEvent(CatalogChanged(group))
    }
}
