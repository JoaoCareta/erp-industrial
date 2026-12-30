package erp.harness

import erp.harness.LockOrder.Companion.keysOfATableAreLockedInOrder
import erp.harness.LockOrder.Companion.locked
import erp.harness.LockOrder.Companion.manyRowsAreLockedInOrder
import erp.harness.LockOrder.Companion.oppositeOrders
import erp.harness.LockOrder.Companion.orders
import erp.harness.LockOrder.Order
import erp.harness.QueryLog.Query
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/** O caso errado de cada regra do [LockOrder], que confere os comandos de verdade ao fim de cada classe da integração. */
@Tag("unit")
class LockOrderTest {
    private val low = UUID(1, 0)
    private val high = UUID(2, 0)

    private fun lock(table: String, column: String, vararg keys: UUID): Query {
        val where = if (keys.size == 1) "$column=?" else "$column in (${keys.joinToString(",") { "?" }}) order by $column"
        return Query("select * from $table where plant_id=? and $where for update", listOf("fabrica", *keys))
    }

    private fun touch(product: UUID) = Query(
        "insert into finished_stock(plant_id,product_id) values(?,?) on duplicate key update product_id=values(product_id)",
        listOf("fabrica", product),
    )

    private fun use(product: UUID) = Query(
        "update finished_stock set bundle_used=bundle_used+? where plant_id=? and product_id=? and opening>=?",
        listOf(1L, "fabrica", product, 1L),
    )

    @Test fun oppositeOrdersAreCaught() {
        val order = lock("production_order", "id", low)
        val account = lock("stock_account", "material_id", high)
        val seen = orders(listOf(order, account)).associateWith { "PUT /a" } + orders(listOf(account, order)).associateWith { "PUT /b" }
        val circle = "production_order antes de stock_account em PUT /a; stock_account antes de production_order em PUT /b"
        assertEquals(listOf(circle), oppositeOrders(seen, emptySet()))
        assertEquals(emptyList<String>(), oppositeOrders(seen, setOf(Order("stock_account", "production_order"))))
        assertEquals(emptyList<String>(), oppositeOrders(orders(listOf(order, account, order)).associateWith { "PUT /a" }, emptySet()))
    }

    /** Três comandos também fecham a volta, sem que nenhum par deles se inverta. */
    @Test fun aCircleOfThreeCommandsIsCaught() {
        val seen = mapOf(Order("a", "b") to "PUT /1", Order("b", "c") to "PUT /2", Order("c", "a") to "PUT /3", Order("a", "d") to "PUT /4")
        assertEquals(listOf("a antes de b em PUT /1; b antes de c em PUT /2; c antes de a em PUT /3"), oppositeOrders(seen, emptySet()))
    }

    @Test fun rowsOfALockedOwnerMakeNobodyWait() {
        val order = lock("production_order", "id", low)
        val account = lock("stock_account", "material_id", high)
        val separation = Query("update assembly_separation set lost=? where plant_id=? and order_id=?", listOf(1, "fabrica", low))
        assertEquals(listOf(Order("production_order", "stock_account")), orders(listOf(order, separation, account)))
        assertEquals(listOf(Order("assembly_separation", "stock_account")), orders(listOf(separation, account)))
    }

    @Test fun onlyLockingCommandsCount() {
        val group = "select id from business_group where id=(select group_id from plant where id=?) for update"
        assertEquals(setOf("business_group"), locked(group))
        assertEquals(setOf("item"), locked("delete from item where group_id=? and id=?"))
        assertEquals(setOf("item"), locked("select m.id from item m join item u on u.id=m.unit_id where m.id=? lock in share mode"))
        assertEquals(setOf("finished_stock"), locked(touch(low).sql))
        val plant = "insert into plant_lock(plant_id) values(?) on duplicate key update plant_id=values(plant_id)"
        assertEquals(setOf("plant_lock"), locked(plant))
        assertEquals(emptySet<String>(), locked("insert into product_sale(plant_id,id) values(?,?)"))
        assertEquals(emptySet<String>(), locked("select * from item where id=?"))
    }

    @Test fun keysOfATableAreLockedInOrder() {
        fun violations(vararg transaction: Query) = keysOfATableAreLockedInOrder(transaction.toList())
        assertEquals(emptyList<String>(), violations(touch(low), touch(high), use(high), use(low)))
        assertEquals(listOf("finished_stock com outra linha já travada: ${use(low).sql}"), violations(touch(high), use(low)))
        // Um comando com as duas basta, e o que vem depois só relê; uma antes e as duas depois já é outra ordem.
        val (one, both) = lock("stock_account", "material_id", low) to lock("stock_account", "material_id", low, high)
        assertEquals(emptyList<String>(), violations(both, one))
        assertEquals(listOf("stock_account com outra linha já travada: ${both.sql}"), violations(one, both))
        // O `in` de uma chave só também segue a ordem do banco: dois deles, mesmo em ordem crescente, não garantem nenhuma.
        val (board, box) = listOf(low, high).map { several(it) }
        assertEquals(emptyList<String>(), violations(both, board, box))
        assertEquals(listOf("stock_account com outra linha já travada: ${box.sql}"), violations(board, box))
        assertEquals(listOf("piece_account com outra linha já travada"), pieces(high, low).map { it.substringBefore(':') })
    }

    private fun several(key: UUID) =
        Query("select * from stock_account where plant_id=? and material_id in (?) order by material_id for update", listOf("fabrica", key))

    private fun pieces(vararg parts: UUID) = keysOfATableAreLockedInOrder(parts.map { lock("piece_account", "part_id", it) })

    @Test fun manyRowsAreLockedInOrder() {
        val sorted = lock("stock_account", "material_id", low, high)
        val loose = listOf("for update", "lock in share mode").map { "select * from item where id in (?,?) $it" }
        val seen = manyRowsAreLockedInOrder(listOf(sorted) + loose.map { Query(it, listOf(low, high)) })
        assertEquals(loose.map { "várias linhas sem order by: $it" }, seen)
    }
}
