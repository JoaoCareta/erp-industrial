package erp.production

import erp.ScopedProjection
import erp.access.Access
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import java.util.UUID

data class BoardPreview(val available:Boolean,val lanes:List<PreviewLane>)
data class PreviewLane(val name:String,val cards:List<PreviewCard>)
data class PreviewCard(val order:String,val label:String,val fields:List<PreviewField>)
data class PreviewField(val label:String,val value:String)

@RestController
class BoardPreviewApi(private val access:Access,private val execution:OrderExecution,private val visibility:ProductionVisibility) {
    /** Preview uses the target's real grant and the same projected work as the shop-floor board. */
    @ScopedProjection
    @GetMapping("/api/units/{plant}/user-administration/people/{id}/preview")
    fun preview(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID):BoardPreview {
        access.requireAdmin(jwt,plant)
        val scope = access.scopeForPerson(plant,id,"board.open")
        if (!scope.unrestricted && scope.sectors.isEmpty()) return BoardPreview(false,emptyList())
        val projection = visibility.projection(plant,scope,"board")
        val lanes = linkedMapOf<String,MutableList<PreviewCard>>()
        val finished = mutableListOf<PreviewCard>()
        for (order in visibility.board(plant,projection,execution.board(plant))) {
            for (piece in order.pieces) for (step in piece.steps) {
                val cards = lanes.getOrPut(step.name) { mutableListOf() }
                fun card(quantity:String):PreviewCard {
                    val fields = mutableListOf(PreviewField("Quantidade",quantity),PreviewField("Produto",order.productName))
                    val report = order.reports.firstOrNull { it.pieceIndex==piece.pieceIndex && it.stepIndex==step.stepIndex }
                    fields.addAll(step.fields)
                    report?.actor?.let { fields.add(PreviewField("Responsável",it)) }
                    return PreviewCard("OS-"+order.number.toString().padStart(4,'0'),piece.name,fields)
                }
                if (step.available!="0") cards.add(card(step.available))
                if (step==piece.steps.last() && piece.includesLastStep!=false && step.completed!="0") finished.add(card(step.completed))
            }
        }
        return BoardPreview(true,lanes.map { PreviewLane(it.key,it.value) } +
            if (finished.isNotEmpty()) listOf(PreviewLane("Concluído",finished)) else emptyList())
    }
}
