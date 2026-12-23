package erp.engineering.adapters.web

import com.fasterxml.jackson.annotation.JsonProperty
import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.api.ItemPhoto
import erp.engineering.api.RouteSector
import erp.engineering.application.CatalogService
import erp.engineering.application.KitPreview
import erp.engineering.application.OpenDraft
import erp.engineering.application.PublishedVersion
import erp.engineering.application.RouteSteps
import erp.engineering.application.SheetService
import erp.engineering.application.SubproductSheetService
import erp.engineering.application.kitPreview
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.Sheet
import erp.engineering.domain.SubproductDraft
import erp.engineering.domain.SubproductSheet
import erp.engineering.domain.typed
import erp.shared.kernel.Shown
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDateTime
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
    val isBundle: Boolean? = null,
) {
    fun input() = ItemInput(code, name, dimension, active, categoryId, unitId, isSubproduct, isBundle)

    fun photo() = photo?.let { ItemPhoto(it.dataUrl) }
}

@RestController
@RequestMapping("/api/units/{plant}/catalog/{kind}")
@UnitRoutes(UnitModule.ENGINEERING)
class CatalogController(private val catalog: CatalogService) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun list(access: PlantAccess, @PathVariable kind: String): List<Item> = catalog.list(access.group, Kind.parse(kind))

    @ScopedProjection
    @PostMapping
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun create(access: PlantAccess, @PathVariable kind: String, @RequestBody input: ItemRequest): Item =
        catalog.save(access.group, Kind.parse(kind), input.input(), null, input.photo())

    @ScopedProjection
    @PutMapping("/{id}")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun update(access: PlantAccess, @PathVariable kind: String, @PathVariable id: UUID, @RequestBody input: ItemRequest): Item =
        catalog.save(access.group, Kind.parse(kind), input.input(), id, input.photo())

    /** Exclusão definitiva, só para o administrador do grupo; cadastro em uso é recusado com 409. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, Permission.ADMIN_OPEN, group = true)
    fun remove(access: PlantAccess, @PathVariable kind: String, @PathVariable id: UUID) =
        catalog.remove(access.group, access.plant, Kind.parse(kind), id, access.actor)

    @ScopedProjection
    @GetMapping("/{id}/photo")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun photo(access: PlantAccess, @PathVariable kind: String, @PathVariable id: UUID): ItemPhoto =
        catalog.photo(access.group, id, Kind.parse(kind))
}

data class RevisionRequest(val revision: Int)

data class EditRequest(val revision: Int, val sheet: Sheet)

/**
 * Versão publicada com autoria e instante. O corpo sai como foi gravado na publicação, sem reserializar,
 * para que versões publicadas por releases anteriores continuem idênticas. Sem acesso a
 * `engineering.data.people`, a chave `actor` não aparece.
 */
internal fun ObjectMapper.publishedVersion(published: PublishedVersion): ObjectNode =
    publishedVersion(published.record.body, published.record.version, published.record.publishedAt, published.actor)

internal fun ObjectMapper.publishedVersion(body: String, version: Int, publishedAt: LocalDateTime, author: Shown?): ObjectNode =
    (reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body) as ObjectNode).apply {
        put("version", version)
        put("publishedAt", ISO_LOCAL_DATE_TIME.format(publishedAt) + "+00:00")
        author?.let { set("actor", valueToTree<JsonNode>(it)) }
    }

@RestController
@RequestMapping("/api/units/{plant}/products/{product}")
@UnitRoutes(UnitModule.ENGINEERING)
class SheetController(private val sheets: SheetService, private val authorizer: Authorizer, private val json: ObjectMapper) {
    @ScopedProjection
    @PostMapping("/drafts")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun create(access: PlantAccess, @PathVariable product: UUID, @RequestBody sheet: Sheet): Draft =
        sheets.create(access.group, product, sheet.typed())

    @ScopedProjection
    @PutMapping("/drafts/{id}")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun edit(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody edit: EditRequest): Draft =
        sheets.edit(access.group, product, id, edit.revision, edit.sheet.typed())

    @ScopedProjection
    @GetMapping("/draft")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun openDraft(access: PlantAccess, @PathVariable product: UUID): OpenDraft<Draft> = sheets.openDraft(access.group, product)

    @ScopedProjection
    @GetMapping("/drafts/{id}/preview")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun preview(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID): KitPreview =
        sheets.preview(access.group, product, id)

    @ScopedProjection
    @DeleteMapping("/drafts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun removeDraft(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestParam revision: Int) =
        sheets.removeDraft(access.group, product, id, revision)

    @ScopedProjection
    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun publish(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody revision: RevisionRequest): Int =
        sheets.publish(access.group, product, id, revision.revision, access.actor, access.plant, access.actorName)

    @ScopedProjection
    @GetMapping("/versions")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun versions(access: PlantAccess, @PathVariable product: UUID): List<Int> = sheets.versions(access.group, product)

    @ScopedProjection
    @GetMapping("/versions/{version}/preview")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun versionPreview(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): KitPreview =
        sheets.version(access.group, product, version).snapshot.kitPreview()

    @ScopedProjection
    @GetMapping("/versions/{version}")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun version(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): ObjectNode {
        val scope = authorizer.unitScope(access.actor, Permission.ENGINEERING_OPEN, access.plant)
        return json.publishedVersion(sheets.publishedVersion(scope, product, version))
    }
}

data class SubproductEditRequest(val revision: Int, val sheet: SubproductSheet)

/** Ficha do subproduto: as mesmas rotas e permissões da ficha do produto, no material classificado como subproduto. */
@RestController
@RequestMapping("/api/units/{plant}/subproducts/{subproduct}")
@UnitRoutes(UnitModule.ENGINEERING)
class SubproductSheetController(
    private val sheets: SubproductSheetService,
    private val authorizer: Authorizer,
    private val json: ObjectMapper,
) {
    @ScopedProjection
    @PostMapping("/drafts")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun create(access: PlantAccess, @PathVariable subproduct: UUID, @RequestBody sheet: SubproductSheet): SubproductDraft =
        sheets.create(access.group, subproduct, sheet.typed())

    @ScopedProjection
    @PutMapping("/drafts/{id}")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun edit(access: PlantAccess, @PathVariable subproduct: UUID, @PathVariable id: UUID, @RequestBody edit: SubproductEditRequest) =
        sheets.edit(access.group, subproduct, id, edit.revision, edit.sheet.typed())

    @ScopedProjection
    @GetMapping("/draft")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun openDraft(access: PlantAccess, @PathVariable subproduct: UUID): OpenDraft<SubproductDraft> =
        sheets.openDraft(access.group, subproduct)

    @ScopedProjection
    @DeleteMapping("/drafts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun removeDraft(access: PlantAccess, @PathVariable subproduct: UUID, @PathVariable id: UUID, @RequestParam revision: Int) =
        sheets.removeDraft(access.group, subproduct, id, revision)

    @ScopedProjection
    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun publish(access: PlantAccess, @PathVariable subproduct: UUID, @PathVariable id: UUID, @RequestBody revision: RevisionRequest) =
        sheets.publish(access.group, subproduct, id, revision.revision, access.actor, access.plant, access.actorName)

    @ScopedProjection
    @GetMapping("/versions")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun versions(access: PlantAccess, @PathVariable subproduct: UUID): List<Int> = sheets.versions(access.group, subproduct)

    @ScopedProjection
    @GetMapping("/versions/{version}")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun version(access: PlantAccess, @PathVariable subproduct: UUID, @PathVariable version: Int): ObjectNode {
        val scope = authorizer.unitScope(access.actor, Permission.ENGINEERING_OPEN, access.plant)
        return json.publishedVersion(sheets.publishedVersion(scope, subproduct, version))
    }
}

@RestController
@RequestMapping("/api/units/{plant}/route-steps")
@UnitRoutes(UnitModule.ENGINEERING)
class RouteStepController(private val steps: RouteSteps) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun list(access: PlantAccess): List<RouteSector> = steps.sectorSteps(access.plant)
}
