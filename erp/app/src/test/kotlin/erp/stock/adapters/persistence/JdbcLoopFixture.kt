package erp.stock.adapters.persistence

import erp.shared.adapters.persistence.one
import erp.shared.kernel.IN_CHUNK
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/**
 * Exemplo ruim do `HarnessSelfTest`: no repositório, uma leitura por elemento, pelo `JdbcTemplate` e pelo `one`, que o
 * teto do `noQueryPerRow` não vê com uma ou duas linhas. O lote do `IN_CHUNK` lê um lote inteiro por volta e fica de fora.
 */
class JdbcLoopFixture(private val jdbc: JdbcTemplate) {
    fun perRow(ids: List<UUID>) = ids.map { jdbc.queryForList("select id from stock_account where id=?", it.toString()) }

    fun counted(ids: List<UUID>) = ids.map { jdbc.one("select count(*) from stock_account where id=?", Int::class.java, it.toString()) }

    fun batched(ids: List<UUID>) = ids.chunked(IN_CHUNK).flatMap { chunk ->
        val marks = chunk.joinToString(",") { "?" }
        jdbc.queryForList("select id from stock_account where id in ($marks)", *chunk.map(UUID::toString).toTypedArray())
    }
}
