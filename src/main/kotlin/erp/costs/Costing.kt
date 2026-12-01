package erp.costs

import erp.access.Access
import erp.engineering.ProductionCatalog
import erp.purchasing.PurchaseHistory
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

data class StageRate(val name:String,val minutes:String? = null,val rate:String)
data class Estimate(val method:String,val stages:List<StageRate>,val external:String,val channel:String?=null,
                    val commission:String?=null,val tax:String?=null,val margin:String?=null,val fixedFee:String="0")
data class CostLine(val name:String,val quantity:String,val unit:String,val unitCost:String?,val amount:String?)
data class StageCost(val name:String,val minutes:String,val rate:String,val amount:String)
data class Quote(val materials:List<CostLine>,val stages:List<StageCost>,val method:String,val external:String,val channel:String,
                 val materialTotal:String?,val labor:String,val direct:String?,val price:String?)
private fun String.amount():BigDecimal { require(matches(Regex("""\d{1,12}(\.\d{1,6})?""")));return toBigDecimal() }
private fun BigDecimal.money()=setScale(2,RoundingMode.HALF_UP).toPlainString()

@RestController
@RequestMapping("/api/units/{plant}/costs")
class Costing(private val access:Access,private val sheets:ProductionCatalog,private val purchases:PurchaseHistory) {
    @GetMapping("/products") fun products(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String)=sheets.products(access.check(jwt,"costs.read",plant))
    @GetMapping("/products/{product}/versions/{version}/stages")
    fun stages(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable product:UUID,@PathVariable version:Int)=
        sheets.sheet(access.check(jwt,"costs.read",plant),product,version).pieces.flatMap { it.steps }.distinct()

    /** Published route minutes determine labor. Round only when presenting monetary amounts. A missing purchase leaves the product price undetermined. */
    @PostMapping("/products/{product}/versions/{version}/simulation")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun simulate(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable product:UUID,@PathVariable version:Int,@RequestBody input:Estimate):Quote {
        val sheet=sheets.sheet(access.check(jwt,"costs.read",plant),product,version)
        val expected=sheet.pieces.flatMap { it.steps }.distinct()
        require(input.stages.map { it.name }.sorted()==expected.sorted()) { "Informe a taxa de cada etapa do roteiro" }
        require(input.method in setOf("last","average"))
        require(input.fixedFee.matches(Regex("""\d{1,13}(\.\d{1,2})?"""))) { "Taxa fixa inválida" }
        val fixedFee=input.fixedFee.toBigDecimal()
        val fraction=input.channel?.let { channel->
            require(channel.trim().length in 1..120) { "Informe o canal de venda" }
            val percentages=listOf(input.commission,input.tax,input.margin).sumOf { requireNotNull(it).amount() }
            BigDecimal.ONE.minus(percentages.movePointLeft(2)).also {
                require(it.signum()>0) { "As deduções do canal devem ficar abaixo de 100%" }
            }
        }
        require(fraction!=null || (input.commission==null && input.tax==null && input.margin==null && fixedFee.signum()==0)) {
            "Informe o canal e suas condições comerciais"
        }
        val external=input.external.amount()
        val prices=purchases.unitCosts(plant,input.method)
        val rawMaterials=sheet.materials.map { prices[it.materialId]?.multiply(it.perKit) }
        val materials=sheet.materials.mapIndexed { index, it ->
            val cost=prices[it.materialId]
            CostLine(it.name,it.perKit.toPlainString(),it.unitCode,cost?.stripTrailingZeros()?.toPlainString(),rawMaterials[index]?.money())
        }
        val weightedMinutes = input.stages.map { sheet.stageMinutes.getValue(it.name) * it.rate.amount() }
        val stages=input.stages.mapIndexed { index, stage ->
            StageCost(stage.name,sheet.stageMinutes.getValue(stage.name).stripTrailingZeros().toPlainString(),stage.rate,
                weightedMinutes[index].divide(60.toBigDecimal(),2,RoundingMode.HALF_UP).money())
        }
        val labor=weightedMinutes.sumOf { it }.divide(60.toBigDecimal(), java.math.MathContext.DECIMAL128)
        val materialTotal=if(rawMaterials.any { it==null }) null else rawMaterials.filterNotNull().sumOf { it }
        val direct=materialTotal?.plus(labor)?.plus(external)
        val price=if (fraction==null) null else direct?.plus(fixedFee)?.divide(fraction,2,RoundingMode.HALF_UP)?.money()
        return Quote(materials,stages,input.method,external.money(),input.channel.orEmpty(),materialTotal?.money(),labor.money(),direct?.money(),price)
    }
}
