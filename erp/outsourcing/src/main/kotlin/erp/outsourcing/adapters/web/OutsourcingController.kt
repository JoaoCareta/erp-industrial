package erp.outsourcing.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.outsourcing.application.DispatchOrder
import erp.outsourcing.application.LotQuery
import erp.outsourcing.application.LotSummary
import erp.outsourcing.application.OutsourcingService
import erp.outsourcing.application.PartnerStatementService
import erp.outsourcing.application.Shipment
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.LotState
import erp.outsourcing.domain.PartnerStatement
import erp.outsourcing.domain.PieceService
import erp.outsourcing.domain.Supplement
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import erp.shared.kernel.Text
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

data class ShipmentInput(
    val orderId: UUID,
    val pieceIndex: JsonNode? = null,
    /** A etapa feita pelo terceiro (R1-07), exigida na remessa por peça; na por kit, sem ela o terceiro faz todas. */
    val stepIndex: JsonNode? = null,
    val partner: String,
    val date: LocalDate,
    val quantity: JsonNode,
    val unitPrice: String,
    val contractUnit: String = "piece",
)

data class ReturnInput(val date: LocalDate, val returned: JsonNode, val lost: JsonNode, val note: String)

data class SupplementInput(val date: LocalDate, val quantity: JsonNode, val note: String)

@RestController
@RequestMapping("/api/units/{plant}/outsourcing")
@UnitRoutes(UnitModule.OUTSOURCING)
class OutsourcingController(
    private val outsourcing: OutsourcingService,
    private val statements: PartnerStatementService,
    private val authorizer: Authorizer,
    private val calendar: PlantDirectory,
) {
    private fun PlantAccess.day(date: LocalDate) = BusinessDate.of(date, calendar.today(plant))

    private fun scope(plant: PlantId) = authorizer.unitScope(currentActor(), Permission.OUTSOURCING_OPEN, plant)

    /** O lote é da OS: o nome de quem o mandou segue o campo de pessoas das ordens de produção. */
    private fun people(plant: PlantId) =
        authorizer.availableScope(currentActor(), Permission.ORDERS_OPEN, plant).shows(Permission.ORDERS_PEOPLE)

    @ScopedProjection
    @GetMapping("/orders")
    @RequiresAction(Permission.OUTSOURCING_OPEN, Permission.OUTSOURCING_WRITE)
    fun choices(access: PlantAccess): List<DispatchOrder> = outsourcing.choices(access.plant)

    @ScopedProjection
    @GetMapping
    fun list(
        @PathVariable plant: String,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) partner: String?,
        @RequestParam(defaultValue = "dispatch") by: String,
        @RequestParam(required = false) from: LocalDate?,
        @RequestParam(required = false) until: LocalDate?,
        @RequestParam(required = false) state: List<String>?,
        @RequestParam(required = false) after: String?,
    ): Page<Shipment> {
        val query = LotQuery(Search.of(q), partner, LotPeriod.of(by, from, until), state?.map(LotState::parse)?.ifEmpty { null })
        return outsourcing.list(PlantId(plant), scope(PlantId(plant)), query, after, people(PlantId(plant)))
    }

    /** Os terceiros já usados nas remessas: só os nomes, que a lista já mostra. */
    @ScopedProjection
    @GetMapping("/partners")
    @RequiresAction(Permission.OUTSOURCING_OPEN)
    fun partners(access: PlantAccess): List<String> = statements.names(access.plant)

    /** O resumo por terceiro no período da liberação ([by] `release`) ou do envio (`dispatch`). */
    @ScopedProjection
    @GetMapping("/statement")
    @RequiresAction(Permission.OUTSOURCING_OPEN)
    fun statement(
        access: PlantAccess,
        @RequestParam(defaultValue = "dispatch") by: String,
        @RequestParam(required = false) from: LocalDate?,
        @RequestParam(required = false) until: LocalDate?,
    ): PartnerStatement = statements.statement(access.plant, scope(access.plant), LotPeriod.of(by, from, until))

    @ScopedProjection
    @GetMapping("/{key}")
    fun shipment(@PathVariable plant: String, @PathVariable key: UUID): Shipment =
        outsourcing.shipment(PlantId(plant), scope(PlantId(plant)), key, people(PlantId(plant)))

    /** Só contagens, sem valores: quem abre a lista com campos restritos também vê o resumo. */
    @ScopedProjection
    @GetMapping("/summary")
    @RequiresAction(Permission.OUTSOURCING_OPEN)
    fun summary(access: PlantAccess): List<LotSummary> = outsourcing.summary(access.plant)

    @PutMapping("/{key}")
    @RequiresAction(Permission.OUTSOURCING_OPEN, Permission.OUTSOURCING_WRITE)
    fun dispatch(access: PlantAccess, @PathVariable key: UUID, @RequestBody input: ShipmentInput): Shipment {
        val dispatch = Dispatch.of(
            input.orderId,
            ContractUnit.parse(input.contractUnit),
            PieceService(
                input.pieceIndex?.integerAtLeast(0, "Selecione a peça"),
                input.stepIndex?.integerAtLeast(0, "Selecione a etapa feita pelo terceiro"),
            ),
            Text.clean(input.partner),
            access.day(input.date),
            input.quantity.integerAtLeast(1),
            input.unitPrice,
        )
        return outsourcing.dispatch(access.group, access.plant, key, dispatch, access.actor)
    }

    @PutMapping("/{key}/returns/{event}")
    @RequiresAction(Permission.OUTSOURCING_OPEN, Permission.OUTSOURCING_WRITE)
    fun receive(access: PlantAccess, @PathVariable key: UUID, @PathVariable event: UUID, @RequestBody input: ReturnInput): Shipment {
        val delivery =
            Delivery(event, access.day(input.date), input.returned.integerAtLeast(0), input.lost.integerAtLeast(0), Text.clean(input.note))
        return outsourcing.receive(access.group, access.plant, key, delivery, access.actor, access.actorName)
    }

    @PutMapping("/{key}/supplements/{event}")
    @RequiresAction(Permission.OUTSOURCING_OPEN, Permission.OUTSOURCING_WRITE)
    fun supplement(access: PlantAccess, @PathVariable key: UUID, @PathVariable event: UUID, @RequestBody input: SupplementInput): Shipment {
        val supplement = Supplement(event, access.day(input.date), input.quantity.integerAtLeast(1), Text.clean(input.note))
        return outsourcing.supplement(access.plant, key, supplement, access.actor)
    }

    /** Encerra o lote com a perda, na data de hoje da fábrica: sem corpo, pois o que se paga é o que já voltou. */
    @PutMapping("/{key}/closure/{event}")
    @RequiresAction(Permission.OUTSOURCING_OPEN, Permission.OUTSOURCING_WRITE)
    fun close(access: PlantAccess, @PathVariable key: UUID, @PathVariable event: UUID): Shipment =
        outsourcing.close(access.plant, key, event, calendar.today(access.plant), access.actor)
}
