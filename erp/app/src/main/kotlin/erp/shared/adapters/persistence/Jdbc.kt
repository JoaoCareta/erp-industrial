package erp.shared.adapters.persistence

import org.springframework.jdbc.core.JdbcOperations
import org.springframework.jdbc.core.RowMapper

/**
 * Consulta que sempre devolve um valor (`count(*)`, `coalesce`, linha recém-gravada ou travada).
 * O projeto não usa `!!`: um nulo aqui é invariante quebrada e falha com a consulta na mensagem.
 */
fun <T : Any> JdbcOperations.one(sql: String, type: Class<T>, vararg args: Any?): T =
    checkNotNull(queryForObject(sql, type, *args)) { "Consulta sem valor: $sql" }

/** Linha que sempre existe (recém-gravada ou travada); nenhuma ou mais de uma é invariante quebrada. */
fun <T : Any> JdbcOperations.one(sql: String, mapper: RowMapper<T>, vararg args: Any?): T = query(sql, mapper, *args).single()
