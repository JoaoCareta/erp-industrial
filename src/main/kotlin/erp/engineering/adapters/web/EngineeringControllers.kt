package erp.engineering.adapters.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.engineering.api.ItemPhoto
import erp.engineering.application.CatalogService
import erp.engineering.application.PublishedVersion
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

/** Foto enviada com o cadastro; `dataUrl` é obrigatório e, nulo, remove a foto. */
data class PhotoRequest(@param:JsonProperty(required = true) val dataUrl: String?)

/** Cadastro recebido. Sem `photo`, a foto gravada não muda; a foto nunca volta na resposta do cadastro. */
data class ItemRequest(
    val code: String,
    val name: String,
    val dimension: String = "",
    val active: Boolean = true,
    val categoryId: UUID? = null,
    val unitId: UUID? = null,
    val isSubproduct: Boolean? = null,
    val photo: PhotoRequest? = null,
) {
    fun input() = ItemInput(code, name, dimension, active, categoryId, unitId, isSubproduct)

    fun photo() = photo?.let { ItemPhoto(it.dataUrl) }
}

@RestController
@RequestMapping("/api/units/{plant}/catalog/{kind}")
class CatalogController(private val catalog: CatalogService) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Actions.ENGINEERING_READ)
    fun list(access: PlantAccess, @PathVariable kind: Kind): List<Item> = catalog.list(access.group, kind)

    @ScopedProjection
    @PostMapping
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun create(access: PlantAccess, @PathVariable kind: Kind, @RequestBody input: ItemRequest): Item =
        catalog.save(access.group, kind, input.input(), null, input.photo())

    @ScopedProjection
    @PutMapping("/{id}")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun update(access: PlantAccess, @PathVariable kind: Kind, @PathVariable id: UUID, @RequestBody input: ItemRequest): Item =
        catalog.save(access.group, kind, input.input(), id, input.photo())

    @ScopedProjection
    @GetMapping("/{id}/photo")
    @RequiresAction(Actions.ENGINEERING_READ)
    fun photo(access: PlantAccess, @PathVariable kind: Kind, @PathVariable id: UUID): ItemPhoto = catalog.photo(access.group, id, kind)
}

data class RevisionRequest(val revision: Int)

data class EditRequest(val revision: Int, val sheet: Sheet)

/**
 * Versão publicada com autoria e instante. Sem destino de estoque, a chave `output` não aparece;
 * sem acesso a `engineering.data.people`, a chave `actor` também não.
 */
data class PublishedVersionResponse(
    val product: Item,
    val sheet: Sheet,
    val parts: List<Item>,
    val materials: List<MaterialNames>,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val output: OutputMaterial?,
    val version: Int,
    val publishedAt: String,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val actor: String?,
) {
    companion object {
        fun of(published: PublishedVersion) = with(published.record.snapshot) {
            PublishedVersionResponse(
                product,
                sheet,
                parts,
                materials,
                output,
                published.record.version,
                ISO_LOCAL_DATE_TIME.format(published.record.publishedAt) + "+00:00",
                published.actor,
            )
        }
    }
}

@RestController
@RequestMapping("/api/units/{plant}/products/{product}")
class SheetController(private val sheets: SheetService, private val authorizer: Authorizer) {
    @ScopedProjection
    @PostMapping("/drafts")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun create(access: PlantAccess, @PathVariable product: UUID, @RequestBody sheet: Sheet): Draft =
        sheets.create(access.group, product, sheet)

    @ScopedProjection
    @PutMapping("/drafts/{id}")
    @RequiresAction(Actions.ENGINEERING_EDIT)
    fun edit(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody edit: EditRequest): Draft =
        sheets.edit(access.group, product, id, edit.revision, edit.sheet)

    @ScopedProjection
    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Actions.ENGINEERING_PUBLISH)
    fun publish(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody revision: RevisionRequest): Int =
        sheets.publish(access.group, product, id, revision.revision, access.actor.subject, access.actor.issuer, access.actorName)

    @ScopedProjection
    @GetMapping("/versions")
    @RequiresAction(Actions.ENGINEERING_READ)
    fun versions(access: PlantAccess, @PathVariable product: UUID): List<Int> = sheets.versions(access.group, product)

    @ScopedProjection
    @GetMapping("/versions/{version}")
    @RequiresAction(Actions.ENGINEERING_READ)
    fun version(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): PublishedVersionResponse {
        val scope = authorizer.unitScope(access.actor, Actions.ENGINEERING_READ, access.plant)
        return PublishedVersionResponse.of(sheets.publishedVersion(scope, product, version))
    }
}
