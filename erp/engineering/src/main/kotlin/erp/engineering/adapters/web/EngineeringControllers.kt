package erp.engineering.adapters.web

import com.fasterxml.jackson.annotation.JsonProperty
import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.adapters.withCurrentNames
import erp.engineering.api.ItemPhoto
import erp.engineering.application.CatalogService
import erp.engineering.application.IntermediateProductSheetService
import erp.engineering.application.KitPreview
import erp.engineering.application.OpenDraft
import erp.engineering.application.PublishedVersion
import erp.engineering.application.RouteSector
import erp.engineering.application.RouteSteps
import erp.engineering.application.SheetService
import erp.engineering.application.kitPreview
import erp.engineering.domain.Draft
import erp.engineering.domain.IntermediateProductDraft
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.Sheet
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

/**
 * Cadastro recebido. Sem `photo`, a foto gravada não muda; a foto nunca volta na resposta do cadastro. A edição traz a
 * `revision` que a tela mostrava (ADR 0043).
 */
data class ItemRequest(
    val code: String,
    val name: String,
    val dimension: String = "",
    val active: Boolean = true,
    val categoryId: UUID? = null,
    val unitId: UUID? = null,
    val isIntermediateProduct: Boolean? = null,
    val photo: PhotoRequest? = null,
    val isBundle: Boolean? = null,
    val revision: Int? = null,
) {
    fun input() = ItemInput(code, name, dimension, active, categoryId, unitId, isIntermediateProduct, isBundle)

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
        catalog.save(access.group, Kind.parse(kind), input.input(), id, input.photo(), input.revision)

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
 * para que versões publicadas por releases anteriores continuem idênticas; só o nome anterior do produto
 * intermediário sai com o de hoje ([withCurrentNames]). Sem acesso a
 * `engineering.data.people`, a chave `actor` não aparece.
 */
internal fun ObjectMapper.publishedVersion(published: PublishedVersion): ObjectNode =
    publishedVersion(published.record.body, published.record.version, published.record.publishedAt, published.actor)

internal fun ObjectMapper.publishedVersion(body: String, version: Int, publishedAt: LocalDateTime, author: Shown?): ObjectNode =
    (reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body) as ObjectNode).withCurrentNames().apply {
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

data class IntermediateProductEditRequest(val revision: Int, val sheet: IntermediateProductSheet)

/** Ficha do produto intermediário: as mesmas rotas e permissões da ficha do produto, no material classificado como produto intermediário. */
@RestController
@RequestMapping("/api/units/{plant}/intermediate-products/{intermediateProduct}")
@UnitRoutes(UnitModule.ENGINEERING)
class IntermediateProductSheetController(
    private val sheets: IntermediateProductSheetService,
    private val authorizer: Authorizer,
    private val json: ObjectMapper,
) {
    @ScopedProjection
    @PostMapping("/drafts")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun create(
        access: PlantAccess,
        @PathVariable intermediateProduct: UUID,
        @RequestBody sheet: IntermediateProductSheet,
    ): IntermediateProductDraft = sheets.create(access.group, intermediateProduct, sheet.typed())

    @ScopedProjection
    @PutMapping("/drafts/{id}")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun edit(
        access: PlantAccess,
        @PathVariable intermediateProduct: UUID,
        @PathVariable id: UUID,
        @RequestBody edit: IntermediateProductEditRequest,
    ) = sheets.edit(access.group, intermediateProduct, id, edit.revision, edit.sheet.typed())

    @ScopedProjection
    @GetMapping("/draft")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun openDraft(access: PlantAccess, @PathVariable intermediateProduct: UUID): OpenDraft<IntermediateProductDraft> =
        sheets.openDraft(access.group, intermediateProduct)

    @ScopedProjection
    @DeleteMapping("/drafts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun removeDraft(access: PlantAccess, @PathVariable intermediateProduct: UUID, @PathVariable id: UUID, @RequestParam revision: Int) =
        sheets.removeDraft(access.group, intermediateProduct, id, revision)

    @ScopedProjection
    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun publish(
        access: PlantAccess,
        @PathVariable intermediateProduct: UUID,
        @PathVariable id: UUID,
        @RequestBody revision: RevisionRequest,
    ) = sheets.publish(access.group, intermediateProduct, id, revision.revision, access.actor, access.plant, access.actorName)

    @ScopedProjection
    @GetMapping("/versions")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun versions(access: PlantAccess, @PathVariable intermediateProduct: UUID): List<Int> =
        sheets.versions(access.group, intermediateProduct)

    @ScopedProjection
    @GetMapping("/versions/{version}")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun version(access: PlantAccess, @PathVariable intermediateProduct: UUID, @PathVariable version: Int): ObjectNode {
        val scope = authorizer.unitScope(access.actor, Permission.ENGINEERING_OPEN, access.plant)
        return json.publishedVersion(sheets.publishedVersion(scope, intermediateProduct, version))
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
