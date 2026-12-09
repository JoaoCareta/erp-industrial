package erp.engineering.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.application.ConversionService
import erp.engineering.application.ConvertedDrafts
import erp.engineering.application.RepublicationService
import erp.engineering.domain.ConversionProposal
import erp.engineering.domain.FrozenPart
import erp.engineering.domain.PartSheet
import erp.engineering.domain.typed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * O pedido da conversão: a versão que a tela mostrou, a ficha de cada peça com roteiro (o roteiro escolhido e os insumos) e
 * os itens diretos que ficam no produto.
 */
data class ConversionRequest(val version: Int, val parts: Map<UUID, PartSheet>, val direct: Set<UUID>)

/**
 * A composição pelas fichas das peças: os produtos desatualizados e a nova versão de cada um (composição, 4.5) e a conversão
 * assistida do formato antigo (4.7).
 */
@RestController
@RequestMapping("/api/units/{plant}")
@UnitRoutes(UnitModule.ENGINEERING)
class CompositionController(private val republication: RepublicationService, private val conversion: ConversionService) {
    @ScopedProjection
    @GetMapping("/parts/{part}/outdated-products")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun outdated(access: PlantAccess, @PathVariable part: UUID): List<FrozenPart> = republication.outdated(access.group, part)

    @ScopedProjection
    @PostMapping("/products/{product}/versions/{version}/republication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun republish(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): Int =
        republication.republish(access.group, product, version, access.actor, access.plant, access.actorName)

    @ScopedProjection
    @GetMapping("/products/{product}/conversion")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun proposal(access: PlantAccess, @PathVariable product: UUID): ConversionProposal = conversion.propose(access.group, product)

    @ScopedProjection
    @PostMapping("/products/{product}/conversion")
    @RequiresAction(Permission.ENGINEERING_EDIT, group = true)
    fun convert(access: PlantAccess, @PathVariable product: UUID, @RequestBody request: ConversionRequest): ConvertedDrafts =
        conversion.convert(access.group, product, request.version, request.parts.mapValues { it.value.typed() }, request.direct)
}
