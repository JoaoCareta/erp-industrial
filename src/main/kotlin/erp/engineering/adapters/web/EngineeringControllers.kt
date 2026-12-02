package erp.engineering.adapters.web

import com.fasterxml.jackson.annotation.JsonInclude
import erp.access.api.Actions
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.engineering.application.CatalogService
import erp.engineering.application.PublicationRecord
import erp.engineering.application.SheetService
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.OutputMaterial
import erp.engineering.domain.Sheet
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME
import java.util.UUID

@RestController
@RequestMapping("/api/units/{plant}/catalog/{kind}")
class CatalogController(private val catalog: CatalogService) {
    @GetMapping
    @RequiresAction(Actions.ENGINEERING_READ)
    fun list(access: PlantAccess, @PathVariable kind: Kind): List<Item> = catalog.list(access.group, kind)

    @PostMapping
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun create(access: PlantAccess, @PathVariable kind: Kind, @RequestBody input: ItemInput): Item =
        catalog.save(access.group, kind, input, null)

    @PutMapping("/{id}")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun update(access: PlantAccess, @PathVariable kind: Kind, @PathVariable id: UUID, @RequestBody input: ItemInput): Item =
        catalog.save(access.group, kind, input, id)
}

data class RevisionRequest(val revision: Int)

data class EditRequest(val revision: Int, val sheet: Sheet)

/** Versão publicada com autoria e instante. Sem destino de estoque, a chave `output` não aparece. */
data class PublishedVersionResponse(
    val product: Item,
    val sheet: Sheet,
    val parts: List<Item>,
    val materials: List<MaterialNames>,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val output: OutputMaterial?,
    val version: Int,
    val publishedAt: String,
    val actor: String,
) {
    companion object {
        fun of(record: PublicationRecord) = with(record.snapshot) {
            PublishedVersionResponse(
                product,
                sheet,
                parts,
                materials,
                output,
                record.version,
                ISO_LOCAL_DATE_TIME.format(record.publishedAt) + "+00:00",
                record.actor,
            )
        }
    }
}

@RestController
@RequestMapping("/api/units/{plant}/products/{product}")
class SheetController(private val sheets: SheetService) {
    @PostMapping("/drafts")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun create(access: PlantAccess, @PathVariable product: UUID, @RequestBody sheet: Sheet): Draft =
        sheets.create(access.group, product, sheet)

    @PutMapping("/drafts/{id}")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun edit(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody edit: EditRequest): Draft =
        sheets.edit(access.group, product, id, edit.revision, edit.sheet)

    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Actions.ENGINEERING_PUBLISH)
    fun publish(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody revision: RevisionRequest): Int =
        sheets.publish(access.group, product, id, revision.revision, access.actor.subject)

    @GetMapping("/versions")
    @RequiresAction(Actions.ENGINEERING_READ)
    fun versions(access: PlantAccess, @PathVariable product: UUID): List<Int> = sheets.versions(access.group, product)

    @GetMapping("/versions/{version}")
    @RequiresAction(Actions.ENGINEERING_READ)
    fun version(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): PublishedVersionResponse =
        PublishedVersionResponse.of(sheets.version(access.group, product, version))
}
