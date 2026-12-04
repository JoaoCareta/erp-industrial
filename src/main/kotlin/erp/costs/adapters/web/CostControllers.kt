package erp.costs.adapters.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RecordScope
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.costs.application.CostingService
import erp.costs.application.InternalCostService
import erp.costs.application.SalesChannelService
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.Estimate
import erp.costs.domain.InternalEstimate
import erp.costs.domain.InternalValuation
import erp.costs.domain.ListingChange
import erp.costs.domain.Quote
import erp.costs.domain.RatesChange
import erp.costs.domain.Replacement
import erp.costs.domain.SimulationMaterial
import erp.engineering.api.PublishedProduct
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.ensure
import erp.shared.kernel.forbidden
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/** Campos de Custos visíveis, informados só a contas com política gerenciada. */
private fun RecordScope.visibleFields() = CostFields.of(this).takeUnless { legacy }

data class CostProduct(
    @get:JsonUnwrapped val product: PublishedProduct,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleFields: CostFields?,
)

data class BasePrice(val price: Long?)

data class ChannelView(
    @get:JsonUnwrapped val channel: ChannelSettings,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleFields: CostFields?,
)

@RestController
@RequestMapping("/api/units/{plant}/costs")
class CostingController(private val costing: CostingService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.COSTS_OPEN)
    fun products(access: PlantAccess): List<CostProduct> {
        val fields = authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant).visibleFields()
        return costing.products(access.group).map { CostProduct(it, fields) }
    }

    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/stages")
    @RequiresAction(Permission.COSTS_OPEN)
    fun stages(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): List<String> =
        costing.stages(access.group, product, version)

    @ScopedProjection
    @PostMapping("/products/{product}/versions/{version}/simulation")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun simulate(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int, @RequestBody input: Estimate): Quote {
        val scope = authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)
        return costing.simulate(access.group, access.plant, product, version, input, CostFields.of(scope))
    }

    /** Taxas gravadas da fábrica; quem não vê custos recebe a lista vazia. */
    @ScopedProjection
    @GetMapping("/stage-rates")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun rates(access: PlantAccess): Map<String, String> = if (seesCosts(access)) costing.rates(access.plant) else emptyMap()

    /** Quem simula com custos visíveis grava as taxas que digitou, por nome da etapa. */
    @ScopedProjection
    @PutMapping("/stage-rates")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun saveRates(access: PlantAccess, @RequestBody rates: Map<String, String>) {
        if (!seesCosts(access)) forbidden()
        costing.saveRates(access.plant, rates, access.actor)
    }

    /** Materiais da ficha para digitar o preço na simulação; o preço gravado só para quem vê custos. */
    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/materials")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun materials(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): List<SimulationMaterial> =
        costing.materials(access.group, access.plant, product, version, seesCosts(access))

    /** Quem simula com custos visíveis grava o preço que digitou para cada material, por id. */
    @ScopedProjection
    @PutMapping("/material-prices")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun saveMaterialPrices(access: PlantAccess, @RequestBody prices: Map<String, String>) {
        if (!seesCosts(access)) forbidden()
        costing.saveMaterialPrices(access.plant, prices, access.actor)
    }

    private fun seesCosts(access: PlantAccess) =
        CostFields.of(authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)).costs
}

/** Configuração dos canais de venda: taxas da fábrica e preço de referência por produto. */
@RestController
@RequestMapping("/api/units/{plant}/costs")
class ChannelController(private val channels: SalesChannelService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping("/channels")
    @RequiresAction(Permission.COSTS_OPEN)
    fun list(access: PlantAccess, @RequestParam(required = false) productId: UUID?): List<ChannelView> {
        val scope = authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)
        val fields = scope.visibleFields()
        return channels.read(scope, access.plant, productId).map { ChannelView(it, fields) }
    }

    @PatchMapping("/channels/{channelId}")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun change(access: PlantAccess, @PathVariable channelId: String, @RequestBody patch: JsonNode): ChannelSettings {
        patch.allow("name", "active", "rates")
        val name = patch.get("name")?.let {
            ensure(it.isString) { "Informe o nome do canal" }
            it.stringValue()
        }
        val active = patch.get("active")?.let {
            ensure(it.isBoolean) { "Habilitação inválida" }
            it.booleanValue()
        }
        val rates = patch.get("rates")?.let {
            it.allow("commission", "fixed", "payment", "tax")
            RatesChange(it.amount("commission"), it.amount("fixed"), it.amount("payment"), it.amount("tax"))
        }
        return channels.change(access.plant, channelId, ChannelChange(name, active, rates), access.actor)
    }

    @PatchMapping("/products/{productId}/channels/{channelId}")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun listing(
        access: PlantAccess,
        @PathVariable productId: UUID,
        @PathVariable channelId: String,
        @RequestBody patch: JsonNode,
    ): ChannelSettings {
        patch.allow("ref", "fixedOverride")
        val change = ListingChange(patch.amount("ref"), patch.amount("fixedOverride"))
        return channels.listing(access.group, access.plant, productId, channelId, change, access.actor)
    }

    /** Preço base de venda do produto, em centavos; nulo sem preço base ou para quem não vê preços. */
    @ScopedProjection
    @GetMapping("/products/{productId}/base-price")
    @RequiresAction(Permission.COSTS_OPEN)
    fun basePrice(access: PlantAccess, @PathVariable productId: UUID): BasePrice {
        val fields = CostFields.of(authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant))
        return BasePrice(channels.basePrice(access.group, access.plant, productId).takeIf { fields.prices })
    }

    /** Grava o preço base; `null` apaga. Vendas o sugere em todo canal sem referência própria. */
    @PutMapping("/products/{productId}/base-price")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun changeBasePrice(access: PlantAccess, @PathVariable productId: UUID, @RequestBody body: JsonNode): BasePrice {
        body.allow("price")
        val price = body.amount("price")?.value
        return BasePrice(channels.changeBasePrice(access.group, access.plant, productId, price, access.actor))
    }

    private fun JsonNode.allow(vararg fields: String) =
        ensure(isObject && !isEmpty && propertyNames().all { it in fields }) { "Confira os campos informados" }

    /** Membro ausente conserva o valor atual; `null` explícito limpa somente aquele campo. */
    private fun JsonNode.amount(key: String): Replacement<Long?>? {
        val value = get(key) ?: return null
        if (value.isNull) return Replacement(null)
        ensure(value.isIntegralNumber && value.canConvertToLong()) { "Valor inválido para $key" }
        return Replacement(value.longValue())
    }
}

/**
 * Custo das OS de intermediário. Conta sem política gerenciada precisa de Custos; com política, precisa abrir as OS
 * na fábrica inteira e ver o campo de custos das OS.
 */
data class EstimateCorrection(val unitCost: String, val source: String, val reason: String)

@RestController
@RequestMapping("/api/units/{plant}/costs/internal-orders/{id}")
class InternalCostController(private val costs: InternalCostService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping
    fun read(@PathVariable plant: String, @PathVariable id: UUID): InternalValuation {
        authorize(PlantId(plant))
        return costs.read(PlantId(plant), id)
    }

    @ScopedProjection
    @PutMapping("/estimate")
    fun estimate(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: InternalEstimate): InternalValuation {
        val actor = authorize(PlantId(plant))
        val access = authorizer.require(actor, Permission.ORDERS_CLOSE, PlantId(plant))
        return costs.estimate(PlantId(plant), id, input, access.actor)
    }

    /** Só administrador corrige a estimativa (auditoria N6); o motivo vai para a auditoria. */
    @PutMapping("/estimate/correction")
    @RequiresAction(Permission.ORDERS_CLOSE, Permission.ADMIN_OPEN)
    fun correctEstimate(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: EstimateCorrection): InternalValuation =
        costs.correctEstimate(access.plant, id, InternalEstimate(input.unitCost, input.source), Reason.of(input.reason), access.actor)

    private fun authorize(plant: PlantId): Actor {
        val actor = currentActor()
        if (!authorizer.managed(actor, plant)) {
            authorizer.require(actor, Permission.COSTS_OPEN, plant)
        } else if (!authorizer.unitScope(actor, Permission.ORDERS_OPEN, plant).allowsField(Permission.ORDERS_COSTS)) {
            forbidden()
        }
        return actor
    }
}
