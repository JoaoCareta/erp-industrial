package erp.engineering.application

import erp.engineering.domain.Conversion
import erp.engineering.domain.ConversionProposal
import erp.engineering.domain.ItemDraft
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Republication
import erp.engineering.domain.asPart
import erp.shared.kernel.GroupId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Os rascunhos que a conversão criou: o do produto e o da ficha de cada peça, pela peça. */
data class ConvertedDrafts(val productDraft: UUID, val partDrafts: Map<UUID, UUID>)

/**
 * Conversão assistida do produto no formato antigo para as fichas das peças (composição, 4.7). Só cria rascunhos: a ficha
 * de cada peça e a do produto; publicar continua com o cliente, peça por peça e depois o produto.
 */
@Service
class ConversionService(
    private val reads: CompositionReads,
    private val sheets: SheetRepository,
    private val partSheets: PartSheetRepository,
    private val catalog: CatalogService,
    private val service: SheetService,
) {
    /** A proposta para a última versão do produto, com os roteiros da mesma peça na última versão dos outros produtos. */
    fun propose(group: GroupId, product: UUID): ConversionProposal {
        val version = sheets.versions(group, product).maxOrNull() ?: notFound("Versão publicada ausente")
        val published = service.version(group, product, version).snapshot
        val routed = published.sheet.pieces.filter(PieceLine::routed).map { it.partId }
        val others = sheets.publications(group, reads.citing(group, routed)).map { it.version to it.snapshot }
        val latest = partSheets.latest(group, routed).associate { it.product to PartVersion(it.version, it.snapshot) }
        return Conversion.propose(published, version, others, latest)
    }

    /**
     * Cria, numa transação e sob a trava do catálogo do grupo, o rascunho da ficha de cada peça com roteiro ([parts], já com
     * o roteiro escolhido e os insumos distribuídos) e o do produto pelas fichas das peças, com os itens [direct]. A peça com
     * roteiro fora de [parts] usa a ficha publicada dela, sem rascunho novo. A versão [version] tem de ser a última; os
     * cadastros citados e as fichas publicadas das peças são lidos de uma vez.
     */
    @Transactional
    fun convert(group: GroupId, product: UUID, version: Int, parts: Map<UUID, PartSheet>, direct: Set<UUID>): ConvertedDrafts {
        sheets.lockCatalog(group)
        val published = service.version(group, product, version).snapshot
        Republication.requireLatest(version, sheets.versions(group, product).maxOrNull())
        val routed = published.sheet.pieces.filter(PieceLine::routed).map { it.partId }
        val latest = partSheets.latest(group, routed).associate { it.product to it.snapshot.sheet }
        val sheet = Conversion.converted(published, parts, direct, latest)
        val found = catalog.cited(group, parts.keys + parts.values.flatMap { it.references() })
        val drafts = parts.mapValues { (part, partSheet) ->
            Conversion.partSnapshot(found[part].asPart(), partSheet, found)
            ItemDraft(UUID.randomUUID(), 1, partSheet).also { partSheets.insertDraft(it, part) }.id
        }
        return ConvertedDrafts(service.create(group, product, sheet).id, drafts)
    }
}
