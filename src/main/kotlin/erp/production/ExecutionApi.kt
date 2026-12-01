package erp.production

import erp.ScopedProjection
import erp.access.Access
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.JsonNode
import java.util.UUID

data class ActualMaterial(val materialId: UUID, val quantity: JsonNode) {
    fun consumption(): Consumption {
        require(quantity.isString && decimal.matches(quantity.stringValue())) { "Informe o consumo em até seis casas decimais" }
        val amount = quantity.stringValue().toBigDecimal()
        require(amount.signum() > 0) { "Informe um consumo positivo" }
        return Consumption(materialId,amount.stripTrailingZeros().toPlainString())
    }
    private companion object { val decimal = Regex("""\d{1,12}(\.\d{1,6})?""") }
}

data class ReportInput(val pieceIndex: JsonNode, val stepIndex: JsonNode, val quantity: JsonNode, val consumption: ActualMaterial? = null)

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ExecutionApi(private val access: Access, private val execution: OrderExecution, private val orders:ProductionOrders,
                   private val visibility:ProductionVisibility) {
    @ScopedProjection
    @GetMapping("/kanban") fun board(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String): List<Execution> {
        val filter = visibility.projection(plant,access.scope(jwt,"board.open",plant),"board")
        return visibility.board(plant,filter,execution.board(plant))
    }

    @ScopedProjection
    @GetMapping("/{id}/execution") fun detail(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String,
                                              @PathVariable id: UUID, @RequestParam(defaultValue="orders") view:String): Execution {
        require(view=="board" || view=="orders") { "Tela de produção desconhecida" }
        val filter = visibility.projection(plant,access.scope(jwt,"$view.open",plant),view,access.availableScope(jwt,"$view.report",plant))
        if (filter.order(orders.get(plant,id)) == null) unavailableOrder()
        return visibility.execution(plant,filter,view,execution.detail(plant,id)) ?: unavailableOrder()
    }

    @ScopedProjection
    @PutMapping("/{id}/reports/{requestId}") fun report(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String,
            @PathVariable id: UUID, @PathVariable requestId: UUID, @RequestBody input: ReportInput,
            @RequestParam(defaultValue="board") view:String): Execution {
        require(view=="board" || view=="orders") { "Tela de produção desconhecida" }
        val reading = access.scope(jwt,"$view.open",plant)
        val writing = access.scope(jwt,"$view.report",plant)
        val filter = visibility.projection(plant,reading,view,writing)
        val command = StageCommand(input.pieceIndex.integerAtLeast(0),input.stepIndex.integerAtLeast(0),
            input.quantity.integerAtLeast(1),input.consumption?.consumption())
        val order = orders.get(plant,id)
        if (filter.order(order) == null) unavailableOrder()
        val stage = order.pieces.getOrNull(command.pieceIndex)?.steps?.getOrNull(command.stepIndex)
        if (stage == null) {
            if (!reading.unrestricted || !writing.unrestricted) unavailableStage()
            throw IllegalArgumentException("Etapa ausente no roteiro da peça")
        }
        val sector = filter.sector(stage)
        if (!filter.permits(stage) || (!writing.unrestricted && (sector==null || !writing.allows(sector)))) unavailableStage()
        if (command.consumption != null && (!reading.unrestricted || !writing.unrestricted)) unavailableStage()
        val actorName = access.actorName(jwt,"$view.report",plant,sector)
        return visibility.execution(plant,filter,view,execution.report(plant,id,requestId,command,jwt.orderActor(),actorName)) ?: unavailableOrder()
    }
}
