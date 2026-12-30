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

/**
 * `settledPartsMatchTheHistory` (ADR 0045): ao fim de cada classe da integração, os totais gravados de peças são refeitos do zero e
 * têm de bater. O das OS encerradas é recontado pela história de cada OS somada, e o dos movimentos, pela soma deles. O que as baixas
 * usaram de cada entrada do intermediário (ADR 0052) é refeito junto, pelas baixas sem estorno. Um comando novo
 * que mude a história de uma OS encerrada sem passar pelo `SettledParts.revise` reprova aqui, na classe que o exercita, mesmo que
 * o teste dele não olhe o saldo das peças. Na instalação do ensaio de upgrade, com as migrações de outra revisão
 * (`ERP_MIGRATIONS_ROOT`), os totais ainda não existem; eles são conferidos na fase seguinte, com o banco já na versão atual.
 */
class SettledPartsCheck : TestExecutionListener {
    override fun afterTestClass(testContext: TestContext) {
        if (System.getenv("ERP_MIGRATIONS_ROOT") != null || !testContext.hasApplicationContext()) return
        val context = testContext.applicationContext
        if (context.getBeanNamesForType(SettledPartTotals::class.java).isEmpty()) return
        val db = context.getBean<JdbcTemplate>()
        val plants = db.queryForList(
            "select distinct plant_id from production_order where parts_settled_at is not null",
            String::class.java,
        ).filterNotNull()
        val violations = plants.flatMap { orders(context, it) } + separations(db) + movements(db) + lots(db)
        if (violations.isNotEmpty()) throw AssertionError("Total gravado diferente da história:\n" + violations.joinToString("\n"))
    }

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

    /** A separação que usou peças está no total se, e só se, a OS dela está; fora disso, elas contariam duas vezes ou nenhuma. */
    private fun separations(db: JdbcTemplate): List<String> = db.query(
        """select s.plant_id,s.id,s.settled from assembly_separation s
        join assembly_separation_balance b on b.plant_id=s.plant_id and b.order_id=s.order_id and b.id=s.id
        join production_order o on o.plant_id=s.plant_id and o.id=s.order_id
        where b.consumed>0 and s.settled<>(o.parts_settled_at is not null)""",
    ) { row, _ -> "${row.getString(1)}, separação ${row.getString(2)}: settled ${row.getBoolean(3)}, diferente da OS dela" }

    private fun movements(db: JdbcTemplate): List<String> {
        fun read(sql: String) = db.query(sql) { row, _ -> (1..5).map(row::getString) to (6..8).map(row::getLong) }.toMap()
        val stored = read("select plant_id,part_id,stage,kind,reverses,physical,reserved,quantity from piece_movement_total")
        val ledger = read(
            """select m.plant_id,m.part_id,coalesce(m.stage,'') at_stage,m.kind,coalesce(o.kind,'') reversed,sum(m.physical_delta),
            sum(m.reserved_delta),sum(m.quantity) from piece_movement m
            left join piece_movement o on o.plant_id=m.plant_id and o.id=m.origin
            group by m.plant_id,m.part_id,at_stage,m.kind,reversed""",
        )
        return differences("movimentos", stored, ledger)
    }

    private fun lots(db: JdbcTemplate): List<String> = db.query(
        """select r.plant_id,r.movement_id,r.consumed,coalesce(sum(if(x.request_id is null,c.quantity,0)),0) counted from internal_receipt r
        left join internal_consumption c on c.plant_id=r.plant_id and c.receipt_movement=r.movement_id
        left join stock_movement x on x.plant_id=c.plant_id and x.material_id=r.material_id and x.source_id=c.consumption_movement
        group by r.plant_id,r.order_id,r.request_id having r.consumed<>counted""",
    ) { row, _ -> "${row.getString(1)}, entrada ${row.getString(2)}: gravado ${row.getBigDecimal(3)}, contado ${row.getBigDecimal(4)}" }

    companion object {
        /** O que o total [stored] diz diferente da conta refeita [counted], chave a chave; a que falta num dos dois também. */
        fun <K, V> differences(what: String, stored: Map<K, V>, counted: Map<K, V>): List<String> = (stored.keys + counted.keys)
            .filter { stored[it] != counted[it] }.map { "$what, $it: gravado ${stored[it]}, contado ${counted[it]}" }
    }
}
