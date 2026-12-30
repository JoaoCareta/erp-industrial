package erp.costs.adapters.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.costs.application.CostingService
import erp.costs.application.InternalCostService
import erp.costs.application.ItemCostService
import erp.costs.application.SalesChannelService
import erp.costs.application.StageRateService
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.Estimate
import erp.costs.domain.InternalEstimate
import erp.costs.domain.InternalValuation
import erp.costs.domain.ItemCost
import erp.costs.domain.ListingChange
import erp.costs.domain.Quote
import erp.costs.domain.RatesChange
import erp.costs.domain.Replacement
import erp.costs.domain.SaleOutcome
import erp.engineering.api.PublishedProduct
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.web.allow
import erp.shared.web.clearableLong
import erp.shared.web.currentActor
import erp.shared.web.optionalBoolean
import erp.shared.web.optionalText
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
import kotlin.jvm.optionals.getOrNull

data class CostProduct(
    @get:JsonUnwrapped val product: PublishedProduct,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleFields: CostFields?,
)

data class BasePrice(val price: Long?)

/** O custo por unidade calculado; nulo para quem não vê custos. */
data class ItemCostView(val cost: ItemCost?)

data class ChannelView(
    @get:JsonUnwrapped val channel: ChannelSettings,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleFields: CostFields?,
)

@RestController
@RequestMapping("/api/units/{plant}/costs")
@UnitRoutes(UnitModule.COSTS)
class CostingController(
    private val costing: CostingService,
    private val stageRates: StageRateService,
    private val itemCosts: ItemCostService,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.COSTS_OPEN)
    fun products(access: PlantAccess): List<CostProduct> {
        val fields = CostFields.informed(authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant))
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

    /** Custo por unidade calculado da ficha do item, publicada ou o rascunho salvo [draft]; nulo para quem não vê custos. */
    @ScopedProjection
    @GetMapping("/items/{id}")
    @RequiresAction(Permission.COSTS_OPEN)
    fun itemCost(
        access: PlantAccess,
        @PathVariable id: UUID,
        @RequestParam(required = false) method: String?,
        @RequestParam(required = false) draft: UUID?,
    ): ItemCostView {
        val fields = CostFields.of(authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant))
        return ItemCostView(itemCosts.itemCost(access.group, access.plant, id, method, draft, fields))
    }

    /** As etapas de todas as fichas vigentes, para o R$/hora de cada uma em Custos e preços. */
    @ScopedProjection
    @GetMapping("/stages")
    @RequiresAction(Permission.COSTS_OPEN)
    fun allStages(access: PlantAccess): List<String> = costing.stages(access.group)

    /** Taxas gravadas da fábrica; quem não vê custos recebe a lista vazia. */
    @ScopedProjection
    @GetMapping("/stage-rates")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_SIMULATE)
    fun rates(access: PlantAccess): Map<String, String> =
        stageRates.rates(access.plant, CostFields.of(authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)))

    /** A taxa por hora é configuração da gestão: grava quem configura Custos, por nome da etapa. Simular não grava. */
    @PutMapping("/stage-rates")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun saveRates(access: PlantAccess, @RequestBody rates: Map<String, String>) = stageRates.save(access.plant, rates, access.actor)
}

/** Configuração dos canais de venda: taxas da fábrica e preço de referência por produto. */
@RestController
@RequestMapping("/api/units/{plant}/costs")
@UnitRoutes(UnitModule.COSTS)
class ChannelController(private val channels: SalesChannelService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping("/channels")
    @RequiresAction(Permission.COSTS_OPEN)
    fun list(access: PlantAccess, @RequestParam(required = false) productId: UUID?): List<ChannelView> {
        val scope = authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)
        val fields = CostFields.informed(scope)
        return channels.read(scope, access.plant, productId).map { ChannelView(it, fields) }
    }

    /** Uma unidade do produto vendida no canal por [price], com o custo direto [direct], quando há; tudo em centavos. */
    @ScopedProjection
    @GetMapping("/products/{productId}/channels/{channelId}/outcome")
    @RequiresAction(Permission.COSTS_OPEN)
    fun outcome(
        access: PlantAccess,
        @PathVariable productId: UUID,
        @PathVariable channelId: String,
        @RequestParam price: Long,
        @RequestParam(required = false) direct: Long?,
    ): SaleOutcome {
        val scope = authorizer.unitScope(access.actor, Permission.COSTS_OPEN, access.plant)
        return channels.outcome(scope, access.plant, productId, channelId, price, direct)
    }

    @PatchMapping("/channels/{channelId}")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun change(access: PlantAccess, @PathVariable channelId: String, @RequestBody patch: JsonNode): ChannelSettings {
        patch.allow("name", "active", "rates")
        val change = ChannelChange(patch.channelName(), patch.active(), patch.rates())
        return channels.change(access.plant, channelId, change, access.actor)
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
        return BasePrice(fields.price(channels.basePrice(access.group, access.plant, productId)))
    }

    /** Grava o preço base; `null` apaga. Vendas o sugere em cada canal sem referência própria. */
    @PutMapping("/products/{productId}/base-price")
    @RequiresAction(Permission.COSTS_OPEN, Permission.COSTS_WRITE)
    fun changeBasePrice(access: PlantAccess, @PathVariable productId: UUID, @RequestBody body: JsonNode): BasePrice {
        body.allow("price")
        val price = body.amount("price")?.value
        return BasePrice(channels.changeBasePrice(access.group, access.plant, productId, price, access.actor))
    }

    private fun JsonNode.channelName() = optionalText("name", "Informe o nome do canal")

    private fun JsonNode.active() = optionalBoolean("active", "Habilitação inválida")

    private fun JsonNode.rates() = get("rates")?.let {
        it.allow("commission", "fixed", "payment", "tax")
        RatesChange(it.rate("commission"), it.amount("fixed"), it.rate("payment"), it.rate("tax"))
    }

    /** Membro ausente conserva o valor atual; `null` explícito limpa somente aquele campo. */
    private fun JsonNode.amount(key: String): Replacement<Long?>? =
        clearableLong(key, "Valor inválido para $key")?.let { Replacement(it.getOrNull()) }

    private fun JsonNode.rate(key: String) = amount(key)?.let { Replacement(it.value?.let(::BasisPoints)) }
}

data class EstimateCorrection(val unitCost: String, val source: String, val reason: String)

/**
 * Custo das OS de intermediário. Conta sem política gerenciada precisa de Custos; com política, precisa abrir as OS
 * na fábrica inteira e ver o campo de custos das OS.
 */
@RestController
@RequestMapping("/api/units/{plant}/costs/internal-orders/{id}")
@UnitRoutes(UnitModule.COSTS)
class InternalCostController(private val costs: InternalCostService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping
    fun read(@PathVariable plant: String, @PathVariable id: UUID): InternalValuation {
        val group = costs.requireReader(currentActor(), PlantId(plant))
        return costs.read(group, PlantId(plant), id)
    }

    @ScopedProjection
    @PutMapping("/estimate")
    fun estimate(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: InternalEstimate): InternalValuation {
        val actor = currentActor()
        costs.requireReader(actor, PlantId(plant))
        val access = authorizer.require(actor, Permission.ORDERS_CLOSE, PlantId(plant))
        return costs.estimate(PlantId(plant), id, input, access.actor)
    }

    /** Só administrador corrige a estimativa; o motivo vai para a auditoria. */
    @PutMapping("/estimate/correction")
    @RequiresAction(Permission.ORDERS_CLOSE, Permission.ADMIN_OPEN)
    fun correctEstimate(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: EstimateCorrection): InternalValuation =
        costs.correctEstimate(access.plant, id, InternalEstimate(input.unitCost, input.source), Reason.of(input.reason), access.actor)
}
