package erp.harness

import erp.production.application.CompletedOrderParts
import erp.production.application.OrderRepository
import erp.production.application.SettledPartTotals
import erp.production.domain.PartCount
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import org.springframework.beans.factory.getBean
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `settledPartsMatchTheHistory` (ADR 0045): ao fim de cada classe da integração, os totais gravados de peças são refeitos do zero e
 * têm de bater. O das OS encerradas é recontado pela história de cada OS somada, e o dos movimentos, pela soma deles. Um comando novo
 * que mude a história de uma OS encerrada sem passar pelo `SettledParts.revise` reprova aqui, na classe que o exercita, mesmo que
 * o teste dele não olhe o saldo das peças.
 */
class SettledPartsCheck : TestExecutionListener {
    override fun afterTestClass(testContext: TestContext) {
        if (!testContext.hasApplicationContext()) return
        val context = testContext.applicationContext
        if (context.getBeanNamesForType(SettledPartTotals::class.java).isEmpty()) return
        val violations = changedPlants(context.getBean<JdbcTemplate>()).flatMap { orders(context, it) + movements(context.getBean(), it) }
        if (violations.isNotEmpty()) throw AssertionError("Total de peças diferente da história:\n" + violations.joinToString("\n"))
    }

    /** As fábricas com OS somada ou movimento de peça desde a última classe: cada estado delas é conferido uma vez só. */
    private fun changedPlants(db: JdbcTemplate): List<String> = db.query(
        """select plant_id,max(at) at,sum(rows_seen) rows_seen from (
            select plant_id,max(parts_settled_at) at,count(*) rows_seen from production_order
            where parts_settled_at is not null group by plant_id
            union all select plant_id,max(created_at),count(*) from piece_movement group by plant_id) changes group by plant_id""",
    ) { row, _ -> row.getString(1) to "${row.getString(2)} ${row.getLong(3)}" }
        .filter { (plant, state) -> checked.put(plant, state) != state }.map { it.first }

    private fun orders(context: ApplicationContext, plant: String): List<String> {
        val id = PlantId(plant)
        val settled = context.getBean<JdbcTemplate>().queryForList(
            "select id from production_order where plant_id=? and parts_settled_at is not null",
            UUID::class.java,
            plant,
        ).filterNotNull()
        val counts = context.getBean<OrderRepository>().orders(id, settled).flatMap { order ->
            context.getBean<CompletedOrderParts>().counted(id, order, context.getBean<AssemblyStock>().used(id, order.id)).entries
        }
        val history = counts.groupBy({ it.key }, { it.value })
            .mapValues { (_, parts) -> PartCount(parts.sumOf { it.completed }, parts.sumOf { it.assembled }) }
        return differences("$plant, OS encerradas", context.getBean<SettledPartTotals>().totals(id), history)
    }

    private fun movements(db: JdbcTemplate, plant: String): List<String> {
        fun read(sql: String) = db.query(sql, { row, _ -> (1..4).map(row::getString) to (5..7).map(row::getLong) }, plant).toMap()
        val stored = read("select part_id,stage,kind,reverses,physical,reserved,quantity from piece_movement_total where plant_id=?")
        val ledger = read(
            """select m.part_id,coalesce(m.stage,'') at_stage,m.kind,coalesce(o.kind,'') reversed,sum(m.physical_delta),
            sum(m.reserved_delta),sum(m.quantity) from piece_movement m
            left join piece_movement o on o.plant_id=m.plant_id and o.id=m.origin
            where m.plant_id=? group by m.part_id,at_stage,m.kind,reversed""",
        )
        return differences("$plant, movimentos", stored, ledger)
    }

    companion object {
        private val checked = ConcurrentHashMap<String, String>()

        /** O que o total [stored] diz diferente da conta refeita [counted], chave a chave; a que falta num dos dois também. */
        fun <K, V> differences(what: String, stored: Map<K, V>, counted: Map<K, V>): List<String> = (stored.keys + counted.keys)
            .filter { stored[it] != counted[it] }.map { "$what, $it: gravado ${stored[it]}, contado ${counted[it]}" }
    }
}
