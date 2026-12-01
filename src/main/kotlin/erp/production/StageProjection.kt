package erp.production

import erp.access.RecordScope
import erp.costs.BoardFinances
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.util.Locale

/** Free-text routing stages match only a unique sector identifier or name in the same plant. */
internal class StageSectors(sectors:List<Pair<String,String>>) {
    private val matches = sectors.flatMap { (id,name) -> listOf(id to id,name to id) }
        .groupBy({ it.first.trim().lowercase(Locale.ROOT) }, { it.second })
        .mapValues { (_,ids) -> ids.distinct().singleOrNull() }
    fun resolve(stage:String):String? = matches[stage.trim().lowercase(Locale.ROOT)]
}

internal class StageProjection(
    private val sectors:StageSectors, private val unrestricted:Boolean,
    private val allowed:(String)->Boolean, private val field:(String,String?)->Boolean, private val mayReport:((String?)->Boolean)?=null
) {
    fun sector(stage:String) = sectors.resolve(stage)
    fun allowsField(key:String,stage:String) = field(key,sector(stage))
    fun permits(stage:String) = unrestricted || sector(stage)?.let(allowed) == true

    fun order(order:ProductionOrder):ProductionOrder? {
        if (unrestricted) return fullOrder(order)
        val pieces = order.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter(::permits)
            if (steps.isEmpty()) null else piece.copy(steps=steps)
        }
        return if (pieces.isEmpty()) null else order.copy(pieces=pieces,materials=emptyList(),closureReason=null,output=null,partial=true)
    }

    /** Called after the API has required unit-wide access for an order-wide command. */
    fun fullOrder(order:ProductionOrder) = if (order.output==null) order else order.copy(canSeeInternalCosts=field("costs",null))

    /** Original piece/step indexes are command identities. Only whole-order stock is withheld from a sector view. */
    fun execution(work:Execution):Execution? {
        val visible = mutableMapOf<Pair<Int,Int>,String>()
        val pieces = work.pieces.mapNotNull { piece ->
            val steps = piece.steps.filter { step -> permits(step.name) }
            if (steps.isEmpty()) return@mapNotNull null
            for (step in steps) visible[piece.pieceIndex to step.stepIndex] = step.name
            val available = steps.map { step -> if (mayReport?.invoke(sector(step.name))==false) step.copy(canReport=false) else step }
            piece.copy(steps=available,includesLastStep=if (steps.last()==piece.steps.last()) null else false)
        }
        if (pieces.isEmpty() && !unrestricted) return null
        val reports = work.reports.mapNotNull { report ->
            val stage = visible[report.pieceIndex to report.stepIndex] ?: return@mapNotNull null
            val actor = report.actor.takeIf { field("people",sector(stage)) }
            report.copy(actor=actor,consumption=report.consumption.takeIf { unrestricted })
        }
        return work.copy(pieces=pieces,materials=work.materials.takeIf { unrestricted }.orEmpty(),reports=reports,partial=!unrestricted)
    }
}

@Service
class ProductionVisibility(private val db:JdbcTemplate,private val finances:BoardFinances) {
    internal fun board(plant:String,filter:StageProjection,orders:List<Execution>):List<Execution> {
        val visible = orders.mapNotNull(filter::execution)
        val keys = listOf("costs","prices","margin")
        val requested = visible.filter { order -> order.pieces.any { piece ->
            piece.steps.any { stage -> keys.any { key -> filter.allowsField(key,stage.name) } }
        } }.associate { it.orderId to it.productId }
        val amounts = finances.values(plant,requested)
        return visible.map { order ->
            val entries = amounts[order.orderId].orEmpty()
            if (entries.isEmpty()) order else order.copy(pieces=order.pieces.map { piece ->
                piece.copy(steps=piece.steps.map { step ->
                    step.copy(fields=entries.filter { filter.allowsField(it.permission,step.name) }.map { PreviewField(it.label,it.value) })
                })
            })
        }
    }
    internal fun execution(plant:String,filter:StageProjection,view:String,order:Execution):Execution? =
        if (view=="board") board(plant,filter,listOf(order)).singleOrNull() else filter.execution(order)

    internal fun projection(plant:String,scope:RecordScope,module:String,write:RecordScope?=null):StageProjection {
        val labels = db.query("select id,name from sector where plant_id=?",
            { row,_ -> row.getString("id") to row.getString("name") },plant)
        return StageProjection(StageSectors(labels),scope.unrestricted,scope::allows,
            { field,sector -> scope.allowsField("$module.data.$field",sector) },
            write?.let { grant -> { sector -> grant.unrestricted || sector!=null && grant.allows(sector) } })
    }
}

internal fun unavailableOrder():Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND,"OS ausente nesta unidade")
internal fun unavailableStage():Nothing = throw ResponseStatusException(HttpStatus.FORBIDDEN)
