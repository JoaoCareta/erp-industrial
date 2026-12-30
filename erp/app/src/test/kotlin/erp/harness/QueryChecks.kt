package erp.harness

import erp.TableOwnershipTest
import erp.schemaOwner
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.test.context.ContextConfigurationAttributes
import org.springframework.test.context.ContextCustomizer
import org.springframework.test.context.ContextCustomizerFactory
import org.springframework.test.context.MergedContextConfiguration
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import tools.jackson.databind.ObjectMapper
import java.sql.Connection
import java.sql.PreparedStatement
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * As leituras limitadas (padrão 10/10, item 7) conferidas na integração. Todo contexto de teste do Spring ganha o
 * [QueryLog] no `DataSource` (`META-INF/spring.factories` do teste), e, ao fim de cada classe:
 * - `noQueryPerRow`: nenhuma requisição repete a mesma leitura mais de [QueryLog.REPEAT_MAX] vezes;
 * - `readsUseAKey`: nenhum `select` novo lê por inteiro uma tabela `GROWS` do [TableOwnershipTest], pela varredura ou por uma
 *   chave usada só até a fábrica ou o grupo, sem um índice que atenda mais que isso ([ReadPlan]).
 *
 * O comando que o [QueryLog] não reconhece como leitura nem como gravação também reprova: nenhuma das duas regras o veria.
 */
class QueryChecks :
    ContextCustomizerFactory,
    TestExecutionListener {
    override fun createContextCustomizer(testClass: Class<*>, attributes: List<ContextConfigurationAttributes>): ContextCustomizer =
        Customizer

    override fun afterTestClass(testContext: TestContext) {
        val repeated = QueryLog.repeated.sorted().also { QueryLog.repeated.removeAll(it.toSet()) }
        val unrecognized = QueryLog.unrecognized.sorted().also { QueryLog.unrecognized.removeAll(it.toSet()) }
        val unlimited = repeated + fullScans() + unrecognized.map { "comando que a regra não reconhece: ${it.take(SHOWN)}" }
        if (unlimited.isNotEmpty()) throw AssertionError("Leitura sem limite:\n" + unlimited.joinToString("\n"))
    }

    private object Customizer : ContextCustomizer {
        override fun customizeContext(context: ConfigurableApplicationContext, merged: MergedContextConfiguration) =
            context.beanFactory.addBeanPostProcessor(Wrapper)
    }

    private object Wrapper : BeanPostProcessor {
        override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
            if (bean is DataSource) QueryLog.wrap(bean) else bean
    }

    companion object {
        private val explained: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** O `EXPLAIN` roda com a conta dona do esquema: a da API não enxerga a definição das visões. */
        private val owner by lazy { schemaOwner() }

        /** As varreduras dos `select` vistos desde a última classe: cada um passa pelo `EXPLAIN` uma vez só. */
        fun fullScans(): List<String> = QueryLog.selects.entries.filter { explained.add(it.key) }
            .flatMap { (sql, parameters) -> scans(sql, parameters) }.distinct().sorted()

        /** As tabelas `GROWS` que [sql] lê por inteiro, cada uma com o começo do comando. */
        fun scans(sql: String, parameters: List<Any?>): List<String> = try {
            checkNotNull(owner.execute(ConnectionCallback { read(it, sql, parameters) })).growing().map { "$it: ${sql.take(SHOWN)}" }
        } catch (e: DataAccessException) {
            listOf("sem EXPLAIN (${e.mostSpecificCause.message}): ${sql.take(SHOWN)}")
        }

        /**
         * O plano e o rastro de [sql], na mesma conexão. Sem a materialização, a subconsulta é lida por linha de fora: com ela, o
         * banco copia a tabela inteira quando ela é pequena.
         */
        private fun read(connection: Connection, sql: String, parameters: List<Any?>): ReadPlan {
            val session = JdbcTemplate(SingleConnectionDataSource(connection, true))
            session.execute(
                "set session optimizer_trace='enabled=on',optimizer_trace_max_mem_size=$TRACE_BYTES,optimizer_switch='materialization=off'",
            )
            val setter = { statement: PreparedStatement ->
                parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            }
            val plan = session.query("explain format=json $sql", setter) { row, _ -> row.getString(1) }.single()
            val trace = session.query(
                "select trace,missing_bytes_beyond_max_mem_size+insufficient_privileges from information_schema.optimizer_trace",
            ) { row, _ -> row.getString(1).also { check(row.getLong(2) == 0L) { "Rastro incompleto: ${sql.take(SHOWN)}" } } }.single()
            return ReadPlan(json.readTree(plan), json.readTree(trace))
        }

        private const val SHOWN = 160
        private const val TRACE_BYTES = 64 * 1024 * 1024
        private val json = ObjectMapper()
    }
}
