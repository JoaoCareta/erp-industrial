package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.Draft
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
class PublicationTest @Autowired constructor(val catalog: CatalogService, val sheets: SheetService, val db: JdbcTemplate) {
    @Test fun concurrentRetryAndImmutableHistory() {
        val code = "zz-" + UUID.randomUUID()
        val product = catalog.save(GroupId("mundo-eduk"), Kind.product, ItemInput(code, "Kit"), null)
        val part = catalog.save(GroupId("mundo-eduk"), Kind.part, ItemInput(code, "Peça"), null)
        val sheet = Sheet(listOf(PieceLine(part.id, 2, listOf("corte"))), emptyList())
        val draft = sheets.create(GroupId("mundo-eduk"), product.id, sheet)
        fun publishTogether(first: Draft, second: Draft): List<Int> {
            val pool = Executors.newFixedThreadPool(2)
            val barrier = CyclicBarrier(2)
            try {
                val calls = listOf(first, second).map { candidate ->
                    pool.submit(
                        Callable {
                            barrier.await(10, TimeUnit.SECONDS)
                            sheets.publish(GroupId("mundo-eduk"), product.id, candidate.id, candidate.revision, "teste")
                        },
                    )
                }
                return calls.map { it.get(20, TimeUnit.SECONDS) }.sorted()
            } finally {
                pool.shutdownNow()
            }
        }
        assertEquals(listOf(1, 1), publishTogether(draft, draft))
        assertThrows<DataAccessException> { db.update("update publication set actor='outro' where draft_id=?", draft.id) }
        assertThrows<DataAccessException> { db.update("delete from publication where draft_id=?", draft.id) }
        assertEquals(listOf(1), sheets.versions(GroupId("mundo-eduk"), product.id))
        val second = sheets.create(GroupId("mundo-eduk"), product.id, sheet)
        val third = sheets.create(GroupId("mundo-eduk"), product.id, sheet)
        assertEquals(listOf(2, 3), publishTogether(second, third))
        val invalidated = sheets.create(GroupId("mundo-eduk"), product.id, sheet)
        catalog.save(GroupId("mundo-eduk"), Kind.part, part.value.copy(active = false), part.id)
        assertThrows<DomainError> { sheets.publish(GroupId("mundo-eduk"), product.id, invalidated.id, 1, "teste") }
        assertEquals(listOf(1, 2, 3), sheets.versions(GroupId("mundo-eduk"), product.id))
    }
}
