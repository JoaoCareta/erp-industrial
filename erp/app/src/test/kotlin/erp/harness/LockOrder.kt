package erp.harness

import erp.harness.QueryLog.Query
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A ordem das travas de linha dos comandos (ADR 0010), lida do que cada transação executou na integração ([QueryLog]): quem
 * trava sempre na mesma ordem não espera em círculo, com qualquer número de usuários. Ao fim de cada classe, a soma do que
 * já rodou é conferida:
 * - `commandsNeverLockInOppositeOrders`: a tabela que um comando trava antes de outra nunca é travada depois dela por outro;
 * - `keysOfATableAreLockedInOrder`: as linhas de uma tabela de [ACCOUNTS] são travadas num comando só ou, uma por vez, em
 *   ordem crescente. Não vale misturar: o MariaDB ordena o `uuid` pelo fim dele, e o Kotlin, pelo começo. O comando com
 *   `in (...)` conta como de várias linhas mesmo com uma chave só: a ordem dele é a do banco;
 * - `manyRowsAreLockedInOrder`: a leitura que trava várias linhas (`in (...)`) tem `order by`.
 *
 * Conta como trava `select ... for update`, `select ... lock in share mode`, `insert ... on duplicate key update`, `update` e
 * `delete`, na primeira vez da tabela na transação. Ficam de fora a linha que o `insert` simples cria, a linha de um dono já
 * travado ([OWNED]) e a linha-mãe que a chave estrangeira segura. Por esta última, a regra não vê o impasse conhecido do ADR
 * 0010, entre o comando que trava a fábrica e o que abre a primeira conta de material, peça ou acabado já com outras linhas travadas.
 */
class LockOrder : TestExecutionListener {
    override fun afterTestClass(testContext: TestContext) {
        val violations = (oppositeOrders(orders) + outOfOrder).filter(reported::add).sorted()
        if (violations.isNotEmpty()) throw AssertionError("Travas fora de ordem:\n" + violations.joinToString("\n"))
    }

    companion object {
        /** As contas e os registros que comandos diferentes disputam, com a coluna que diz qual linha é. */
        val ACCOUNTS = mapOf(
            "production_order" to "id",
            "item" to "id",
            "piece_account" to "part_id",
            "stock_account" to "material_id",
            "finished_stock" to "product_id",
        )

        /**
         * Tabelas cujas linhas só têm um dono (a OS, a peça, o grupo): com a linha dele já travada na transação, ninguém mais disputa as
         * delas, e a ordem não importa.
         */
        private val OWNED = mapOf(
            "assembly_separation" to "production_order",
            "assembly_receipt" to "production_order",
            "finished_kit_receipt" to "production_order",
            "kit_correction" to "production_order",
            "production_settled_part" to "piece_account",
            "access_profile" to "business_group",
            "access_team" to "business_group",
            "account" to "business_group",
            "user_policy" to "business_group",
            "access_profile_right" to "business_group",
            "access_team_right" to "business_group",
            "access_team_member" to "business_group",
            "person_rule" to "business_group",
            "team_schedule" to "business_group",
        )

        private const val SHARED_ITEM = "a entrada e a baixa só compartilham a trava do item, e o cadastro, que a toma inteira, não " +
            "trava conta nem reserva; ao abrir a primeira conta, resta o impasse conhecido do ADR 0010, com a fábrica"

        /**
         * Inversões entre tabelas aceitas: a [Order] e o motivo. A baixa do material ainda sem conta na fábrica trava o item depois
         * das contas e, na OS que recebeu peças do estoque, da reserva; a entrada trava o item antes das duas.
         */
        private val ACCEPTED = mapOf(Order("stock_account", "item") to SHARED_ITEM, Order("stock_reservation", "item") to SHARED_ITEM)

        private val orders = ConcurrentHashMap<Order, String>()
        private val outOfOrder: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val reported: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val parentheses = Regex("""\([^()]*\)""")
        private val written = Regex("""^(?:update|delete from|insert into) (\w+)""", RegexOption.IGNORE_CASE)
        private val read = Regex("""\b(?:from|join) (\w+)""", RegexOption.IGNORE_CASE)
        private val inserted = Regex("""^insert into \w+ ?\(([^)]*)\) ?values ?\(([^)]*)\)""", RegexOption.IGNORE_CASE)

        /** Anota as travas de uma transação da [route]. */
        fun saw(route: String, transaction: List<Query>) {
            orders(transaction).forEach { orders.putIfAbsent(it, route) }
            outOfOrder += (keysOfATableAreLockedInOrder(transaction) + manyRowsAreLockedInOrder(transaction)).map { "$route: $it" }
        }

        /** As tabelas que o comando trava; a consulta dentro de parênteses não trava nada. */
        fun locked(sql: String): Set<String> {
            var outer = sql
            while (parentheses.containsMatchIn(outer)) outer = parentheses.replace(outer, " ")
            val reads = outer.startsWith("select", ignoreCase = true)
            return when {
                reads && locksRows(outer.lowercase()) -> read.findAll(outer).map { it.groupValues[1].lowercase() }.toSet()
                reads || outer.startsWith("insert", ignoreCase = true) && ON_DUPLICATE !in outer.lowercase() -> emptySet()
                else -> setOfNotNull(written.find(outer)?.run { groupValues[1].lowercase() })
            }
        }

        private fun locksRows(select: String) = " for update" in select || " lock in share mode" in select

        /** Cada par de tabelas disputadas que a transação travou, na ordem da primeira trava de cada uma. */
        fun orders(transaction: List<Query>): List<Order> {
            val locked = transaction.flatMap { locked(it.sql) }.distinct()
            val tables = locked.filterIndexed { index, table -> locked.take(index).none { it == OWNED[table] } }
            return tables.flatMapIndexed { index, table -> tables.drop(index + 1).map { Order(table, it) } }
        }

        /** Cada volta das [seen] (ordem → rota) sem as aceitas, uma vez por conjunto de tabelas, com a rota de cada passo. */
        fun oppositeOrders(seen: Map<Order, String>, accepted: Set<Order> = ACCEPTED.keys): List<String> {
            val next = (seen.keys - accepted).groupBy({ it.first }, { it.second })
            return seen.keys.minus(accepted).sortedBy { "$it" }.mapNotNull { back(it, next) }.distinctBy { it.toSet() }.map { circle ->
                circle.zip(circle.drop(1) + circle.first()).joinToString("; ") { (first, second) ->
                    "$first antes de $second em ${seen[Order(first, second)]}"
                }
            }
        }

        /** As tabelas da volta mais curta que começa por [step], ou nulo quando ninguém volta à primeira dela. */
        private fun back(step: Order, next: Map<String, List<String>>): List<String>? {
            val paths = ArrayDeque(listOf(listOf(step.first, step.second)))
            val visited = mutableSetOf(step.second)
            while (paths.isNotEmpty()) {
                val path = paths.removeFirst()
                val following = next[path.last()].orEmpty()
                if (step.first in following) return path
                following.filter(visited::add).forEach { paths += path + it }
            }
            return null
        }

        fun keysOfATableAreLockedInOrder(transaction: List<Query>): List<String> = ACCOUNTS.mapNotNull { (table, column) ->
            val steps = transaction.filter { table in locked(it.sql) }.map { it.sql to keys(it, column) }
            steps.indices.firstOrNull { late(steps.take(it), steps[it]) }
                ?.let { "$table com outra linha já travada: ${steps[it].first}" }
        }

        /** Se o comando (SQL e chaves) traz linha nova depois das já travadas ([earlier]) fora da ordem crescente, uma por vez. */
        private fun late(earlier: List<Pair<String, List<UUID>>>, command: Pair<String, List<UUID>>): Boolean {
            val held = earlier.flatMap { it.second }
            val fresh = command.second - held.toSet()
            if (held.isEmpty() || fresh.isEmpty()) return false
            return (earlier + command).any { (sql) -> manyRows(sql) } || fresh.single() < held.max()
        }

        private fun manyRows(sql: String) = " in (" in sql.lowercase()

        fun manyRowsAreLockedInOrder(transaction: List<Query>): List<String> = transaction.map { it.sql.lowercase() }
            .filter { locksRows(it) && manyRows(it) && " order by " !in it }.map { "várias linhas sem order by: $it" }

        /** Os valores de [column] no comando: os do `where` (`=` ou `in`) ou, no `insert`, o da posição dela. */
        private fun keys(query: Query, column: String): List<UUID> {
            val (sql, parameters) = query
            val places = inserted.find(sql)?.let { insert ->
                val values = insert.groupValues[2].split(',')
                val index = insert.groupValues[1].split(',').indexOfFirst { it.trim() == column }
                val before = values.take(index).sumOf { value -> value.count { it == '?' } }
                before..before
            } ?: Regex("""\b$column ?(?:= ?\?|in ?\([?, ]*\))""").findAll(sql).lastOrNull()?.let { place ->
                val before = sql.take(place.range.first).count { it == '?' }
                before until before + place.value.count { it == '?' }
            } ?: return emptyList()
            return places.mapNotNull { parameters.getOrNull(it) as? UUID }.distinct()
        }

        private const val ON_DUPLICATE = "on duplicate key update"
    }

    /** A tabela [first] travada antes da [second]. */
    data class Order(val first: String, val second: String)
}
