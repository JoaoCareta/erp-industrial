package erp.engineering.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.application.PartSheetService
import erp.engineering.domain.PartDraft
import erp.engineering.domain.PartSheet
import erp.engineering.domain.typed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

data class PartEditRequest(val revision: Int, val sheet: PartSheet)

/** Rascunho em aberto da ficha da peça; nulo quando não há. */
data class OpenPartDraft(val draft: PartDraft?)

/** Ficha da peça: as mesmas rotas e permissões da ficha do subproduto, no cadastro de peça (composição, decisão 1). */
@RestController
@RequestMapping("/api/units/{plant}/parts/{part}")
@UnitRoutes(UnitModule.ENGINEERING)
class PartSheetController(private val sheets: PartSheetService, private val authorizer: Authorizer, private val json: ObjectMapper) {
    @ScopedProjection
    @PostMapping("/drafts")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun create(access: PlantAccess, @PathVariable part: UUID, @RequestBody sheet: PartSheet): PartDraft =
        sheets.create(access.group, part, sheet.typed())

    @ScopedProjection
    @PutMapping("/drafts/{id}")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun edit(access: PlantAccess, @PathVariable part: UUID, @PathVariable id: UUID, @RequestBody edit: PartEditRequest): PartDraft =
        sheets.edit(access.group, part, id, edit.revision, edit.sheet.typed())

    @ScopedProjection
    @GetMapping("/draft")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun openDraft(access: PlantAccess, @PathVariable part: UUID) = OpenPartDraft(sheets.openDraft(access.group, part))

    @ScopedProjection
    @PostMapping("/drafts/{id}/publication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun publish(access: PlantAccess, @PathVariable part: UUID, @PathVariable id: UUID, @RequestBody revision: RevisionRequest): Int =
        sheets.publish(access.group, part, id, revision.revision, access.actor, access.plant, access.actorName)

    @ScopedProjection
    @GetMapping("/versions")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun versions(access: PlantAccess, @PathVariable part: UUID): List<Int> = sheets.versions(access.group, part)

    @ScopedProjection
    @GetMapping("/versions/{version}")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun version(access: PlantAccess, @PathVariable part: UUID, @PathVariable version: Int): ObjectNode {
        val scope = authorizer.unitScope(access.actor, Permission.ENGINEERING_OPEN, access.plant)
        return json.publishedVersion(sheets.publishedVersion(scope, part, version))
    }
}
