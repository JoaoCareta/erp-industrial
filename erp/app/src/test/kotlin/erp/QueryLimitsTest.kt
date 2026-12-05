package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/** P5.3: toda conexão da API para qualquer consulta em 30 s. */
@SpringBootTest
class QueryLimitsTest @Autowired constructor(val db: JdbcTemplate) {
    @Test fun everyConnectionStopsAQueryAfterThirtySeconds() {
        assertEquals(30.0, db.queryForObject("select @@session.max_statement_time", Double::class.java))
        assertEquals(
            10.0,
            db.queryForObject("set statement max_statement_time=10 for select @@session.max_statement_time", Double::class.java),
        )
    }
}
