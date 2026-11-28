package erp.production

import org.springframework.stereotype.Service
import java.util.UUID

data class StageCard(val orderId:UUID,val orderNumber:Long,val pieceIndex:Int,val pieceName:String,val stepIndex:Int?,val quantity:String)
data class StageTotal(val stage:String?,val cards:List<StageCard>) {
    val cardCount get() = cards.size
    /** O total de várias OS pode exceder 64 bits. O contrato transmite o inteiro em decimal, como no Kanban. */
    val quantity get() = cards.sumOf { it.quantity.toBigInteger() }.toString()
}

@Service
class ProductionStages(private val execution:OrderExecution) {
    /** Conserva cada saldo do Kanban. A coluna sem etapa reúne as peças que passaram pela última operação. */
    fun rows(plant:String):List<StageTotal> {
        val stages=linkedMapOf<String,MutableList<StageCard>>()
        val finished=mutableListOf<StageCard>()
        for(order in execution.board(plant)) for(piece in order.pieces) {
            fun card(index:Int?,qty:String)=StageCard(order.orderId,order.number,piece.pieceIndex,piece.name,index,qty)
            for(step in piece.steps) {
                val cards=stages.getOrPut(step.name) { mutableListOf() }
                if(step.available!="0") cards.add(card(step.stepIndex,step.available))
            }
            val completed=piece.steps.last().completed
            if(completed!="0") finished.add(card(null,completed))
        }
        val totals=stages.map { StageTotal(it.key,it.value) }
        return if(totals.isEmpty()) totals else totals+StageTotal(null,finished)
    }
}
