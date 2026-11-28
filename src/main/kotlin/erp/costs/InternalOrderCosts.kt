package erp.costs

import erp.stock.InternalProductionStock
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import java.util.UUID

data class InternalEstimate(val unitCost: String,val source: String)
data class ValuedUse(val orderId: UUID,val reportId: UUID,val movementId: UUID,val quantity: String,val value: String,val adjustment: String)
data class InternalValuation(val estimatedUnitCost: String?,val estimateSource: String?,val finalTotal: String?,val finalUnitCost: String?,
                             val received: Int,val lost: Int,val provisionalValue: String,val adjustment: String,
                             val remainingQuantity: String,val remainingValue: String,val consumptions: List<ValuedUse>,val lossValue: String)
private data class Basis(val estimate: BigDecimal,val source: String,val total: BigDecimal?)
private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()
private fun BigDecimal.cents() = setScale(2,HALF_UP)
private fun conflict(message: String): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT,message)

@Service
class InternalOrderCosts(private val db: JdbcTemplate,private val stock: InternalProductionStock) {
    private fun basis(plant: String,order: UUID) = db.query(
        "select estimated_unit_cost,estimate_source,final_total from internal_order_cost where plant_id=? and order_id=?",
        {r,_ -> Basis(r.getBigDecimal(1),r.getString(2),r.getBigDecimal(3))},plant,order).singleOrNull()

    /** Fixa a origem e o custo unitário do ensaio sob o bloqueio da OS. */
    fun estimate(plant: String,order: UUID,input: InternalEstimate,closed: Boolean,issuer: String,subject: String) {
        val source = input.source.trim()
        require(source.length in 1..500 && input.unitCost.matches(Regex("""\d{1,12}(\.\d{1,6})?"""))) {
            "Informe a origem e um custo provisório com até seis casas decimais"
        }
        val unitCost = input.unitCost.toBigDecimal()
        val existing = basis(plant,order)
        if (existing != null) {
            if (unitCost.compareTo(existing.estimate) != 0 || source != existing.source)
                conflict("A OS já tem outra estimativa registrada")
            return
        }
        if (closed) conflict("A OS está encerrada")
        db.update("""insert into internal_order_cost(plant_id,order_id,estimated_unit_cost,estimate_source,estimated_by,estimated_issuer)
            values(?,?,?,?,?,?)""",plant,order,unitCost,source,subject,issuer)
    }

    fun requireEstimate(plant: String,order: UUID) {
        if (basis(plant,order) == null) conflict("Registre a estimativa de custo e sua origem antes da conferência")
    }

    /** O custo real integral vem da conferência de Custos; a unidade usa somente o volume aproveitável. */
    fun finalize(plant: String,order: UUID,total: String?) {
        require(total != null && total.matches(Regex("""\d{1,16}(\.\d{1,2})?"""))) { "Informe o custo total apurado da OS em reais" }
        val amount = total.toBigDecimal()
        val current = basis(plant,order) ?: conflict("Registre a estimativa antes de encerrar esta OS")
        if (current.total != null) {
            if (amount.compareTo(current.total) != 0) conflict("O encerramento já registrou outro custo total")
            return
        }
        db.update("update internal_order_cost set final_total=? where plant_id=? and order_id=?",amount,plant,order)
    }

    /** Arredonda o valor acumulado de cada consumo a centavos e destina o restante ao saldo físico. */
    fun value(plant: String,order: UUID): InternalValuation {
        val basis = basis(plant,order)
        val receipts = stock.receipts(plant,order)
        val received = receipts.sumOf { it.quantity }
        val quantity = received.toBigDecimal()
        val unit = basis?.estimate ?: BigDecimal.ZERO
        fun provisional(units: BigDecimal) = (units * unit).cents()
        val final = basis?.total
        fun cost(units: BigDecimal) = if (final == null || received == 0) provisional(units) else
            (final * units).divide(quantity,2,HALF_UP)
        var issued = BigDecimal.ZERO
        val uses = stock.consumptions(plant,order).map { use ->
            val previous = issued
            issued += use.quantity
            val value = cost(issued) - cost(previous)
            val delta = value - (provisional(issued) - provisional(previous))
            ValuedUse(use.orderId,use.reportId,use.movementId,use.quantity.plain(),value.toPlainString(),delta.toPlainString())
        }
        val provisionalValue = provisional(quantity)
        return InternalValuation(basis?.estimate?.plain(),basis?.source,final?.toPlainString(),
            final?.takeIf { received > 0 }?.divide(quantity,6,HALF_UP)?.plain(),received,receipts.sumOf { it.lost },
            provisionalValue.toPlainString(),((final ?: provisionalValue)-provisionalValue).toPlainString(),
            (quantity-issued).plain(),(cost(quantity)-cost(issued)).toPlainString(),uses,
            (if (received == 0) final ?: BigDecimal.ZERO else BigDecimal.ZERO).cents().toPlainString())
    }
}
