package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** P5.3: toda conexão da API para qualquer consulta em 30 s, e desiste antes disso da trava que não veio. */
@SpringBootTest
class QueryLimitsTest @Autowired constructor(val db: JdbcTemplate, val transaction: TransactionTemplate) {
    @Test fun everyConnectionStopsAQueryAfterThirtySeconds() {
        assertEquals(30.0, db.queryForObject("select @@session.max_statement_time", Double::class.java))
        assertEquals(
            10.0,
            db.queryForObject("set statement max_statement_time=10 for select @@session.max_statement_time", Double::class.java),
        )
    }

    /** Com a espera igual ou maior que o teto da consulta, o banco daria o erro de consulta demorada, e não o de trava. */
    @Test fun theWaitForALockEndsBeforeTheQueryLimit() {
        assertEquals(20, db.queryForObject("select @@session.innodb_lock_wait_timeout", Int::class.java))
    }

    /** O banco só desfaz a instrução que esperou; quem desfaz o que veio antes dela é a transação do comando (ADR 0010). */
    @Test fun aWaitThatRunsOutIsALockFailureAndKeepsNothing() {
        val (held, written) = List(2) { "lock-wait-${UUID.randomUUID()}" }
        db.createGroup(held)
        val locked = CountDownLatch(1)
        val done = CountDownLatch(1)
        Executors.newSingleThreadExecutor().use { other ->
            other.submit {
                transaction.executeWithoutResult {
                    db.queryForList("select id from business_group where id=? for update", held)
                    locked.countDown()
                    done.await(SECONDS, TimeUnit.SECONDS)
                }
            }
            try {
                assertTrue(locked.await(SECONDS, TimeUnit.SECONDS), "a outra transação travou a linha")
                assertThrows<PessimisticLockingFailureException> {
                    transaction.executeWithoutResult {
                        db.createGroup(written)
                        db.queryForList(
                            "set statement innodb_lock_wait_timeout=1 for select id from business_group where id=? for update",
                            held,
                        )
                    }
                }
            } finally {
                done.countDown()
            }
        }
        assertEquals(0, db.queryForObject("select count(*) from business_group where id=?", Int::class.java, written))
    }

    private companion object {
        const val SECONDS = 20L
    }
}
