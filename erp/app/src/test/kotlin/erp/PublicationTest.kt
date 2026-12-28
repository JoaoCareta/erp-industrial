package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.Draft
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
class PublicationTest @Autowired constructor(
    val catalog: CatalogService,
    val sheets: SheetService,
    val db: JdbcTemplate,
    val transactions: PlatformTransactionManager,
) {
    // Grupo e fábrica próprios: o teste grava de verdade e a demonstração fica intocada para o retrato de telas.
    private val group = GroupId("publication-group-${UUID.randomUUID()}")
    private val plant = "publication-plant-${UUID.randomUUID()}"

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group.value, plant)
        db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, "corte", "Corte")
    }

    @Test fun publicationsOfTheSameGroupNeverRunTogether() {
        val code = "zz-" + UUID.randomUUID()
        val product = catalog.save(group, Kind.PRODUCT, ItemInput(code, "Kit"), null)
        val part = catalog.save(group, Kind.PART, ItemInput(code, "Peça"), null)
        val draft = sheets.create(group, product.id, Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("corte")))), emptyList()))
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            // Outra publicação do grupo, de outro produto, segura a trava do catálogo.
            val other = pool.submit {
                TransactionTemplate(transactions).executeWithoutResult {
                    db.update("insert into catalog_lock(group_id) values(?) on duplicate key update group_id=group_id", group.value)
                    held.countDown()
                    release.await(20, TimeUnit.SECONDS)
                }
            }
            assertTrue(held.await(10, TimeUnit.SECONDS))
            val waiting = pool.submit(
                Callable {
                    sheets.publishIn(db, plant, group, product.id, draft, draft.revision, Actor("teste", "teste"))
                },
            )
            assertTimeoutPreemptively(Duration.ofSeconds(20), "a publicação não chegou à trava do grupo") {
                while (waitingForTheLock() == 0) Thread.sleep(POLL_MILLIS)
            }
            assertFalse(waiting.isDone, "a publicação não pode correr junto com outra do mesmo grupo")
            release.countDown()
            other.get(20, TimeUnit.SECONDS)
            assertEquals(1, waiting.get(20, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    /** As sessões paradas na instrução da trava; quem a segura está ocioso, e a conta da API vê as próprias sessões. */
    private fun waitingForTheLock() =
        db.one("select count(*) from information_schema.processlist where info like 'insert into catalog_lock%'", Int::class.javaObjectType)

    @Test fun concurrentRetryAndImmutableHistory() {
        val code = "zz-" + UUID.randomUUID()
        val product = catalog.save(group, Kind.PRODUCT, ItemInput(code, "Kit"), null)
        val part = catalog.save(group, Kind.PART, ItemInput(code, "Peça"), null)
        val sheet = Sheet(listOf(PieceLine(part.id, 2, listOf(RouteStep("corte")))), emptyList())
        val draft = sheets.create(group, product.id, sheet)
        fun publishTogether(first: Draft, second: Draft): List<Int> {
            val pool = Executors.newFixedThreadPool(2)
            val barrier = CyclicBarrier(2)
            try {
                val calls = listOf(first, second).map { candidate ->
                    pool.submit(
                        Callable {
                            barrier.await(10, TimeUnit.SECONDS)
                            sheets.publishIn(
                                db,
                                plant,
                                group,
                                product.id,
                                candidate,
                                candidate.revision,
                                Actor("teste", "teste"),
                            )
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
        assertEquals(listOf(1), sheets.versions(group, product.id))
        val second = sheets.create(group, product.id, sheet)
        val third = sheets.create(group, product.id, sheet)
        assertEquals(listOf(2, 3), publishTogether(second, third))
        val invalidated = sheets.create(group, product.id, sheet)
        catalog.save(group, Kind.PART, part.value.copy(active = false), part.id)
        assertThrows<DomainError> {
            sheets.publishIn(db, plant, group, product.id, invalidated, 1, Actor("teste", "teste"))
        }
        assertEquals(listOf(1, 2, 3), sheets.versions(group, product.id))
    }

    companion object {
        private const val POLL_MILLIS = 20L
    }
}
