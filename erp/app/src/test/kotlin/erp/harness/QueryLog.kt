package erp.harness

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.context.request.RequestAttributes
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.DispatcherServlet
import org.springframework.web.servlet.HandlerMapping
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.CallableStatement
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.Statement
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * Os comandos SQL de cada requisição da integração (ADR 0013, item 7). O `DataSource` dos testes do Spring passa por
 * este proxy ([QueryChecks]), que anota cada execução na requisição que o `DispatcherServlet` atende, achada pelo
 * `RequestContextHolder`. Fora dela (semente, filtro, asserção do próprio teste) nada é anotado. O que rodou em cada
 * transação da requisição vai ao [LockOrder].
 */
object QueryLog {
    private const val ATTRIBUTE = "erp.harness.queries"

    /**
     * Uma mesma leitura feita com mais parâmetros diferentes que isso numa requisição é uma consulta por linha: com 20
     * registros ela roda 20 vezes, e a contagem cresce com os dados. A repetição com os mesmos parâmetros custa o mesmo
     * com 1 ou com 20 registros, e só aparece na contagem do retrato.
     */
    const val REPEAT_MAX = 2
    private const val SHOWN = 160
    private val whitespace = Regex("""\s+""")
    private val ENDS = setOf("commit", "rollback")

    /**
     * O que vem antes do comando e não muda como o banco o lê: o comentário e o limite de tempo. Outra variável no `set statement`
     * pode mudar o plano, que o `EXPLAIN` mostraria sem ela: o comando fica desconhecido e reprova.
     */
    private val prefix = Regex("""^(?:/\*.*?\*/ ?|set statement max_statement_time ?= ?\d+ for )+""", RegexOption.IGNORE_CASE)
    private val reading = Regex("""^[( ]*(?:select|with)\b""", RegexOption.IGNORE_CASE)
    private val writing = Regex("""^(?:insert|update|delete)\b""", RegexOption.IGNORE_CASE)

    /** Cada `select` distinto feito numa requisição, com os parâmetros da última execução, para o `EXPLAIN`. */
    val selects = ConcurrentHashMap<String, List<Any?>>()

    /** "GET /rota repete select ...": a requisição que fez a mesma leitura com mais de [REPEAT_MAX] parâmetros diferentes. */
    val repeated: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Os comandos que não são leitura nem gravação conhecidas: o que a regra não reconhece reprova, em vez de passar calado. */
    val unrecognized: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Os comandos que [request] executou, na ordem. */
    fun of(request: HttpServletRequest): List<String> = (request.getAttribute(ATTRIBUTE) as? Queries).orEmpty().map(Query::sql)

    fun wrap(target: DataSource): DataSource = proxy(target, DataSource::class.java) { method, args ->
        val result = method.invoke(target, *args)
        if (result is Connection) connection(result) else result
    }

    private fun connection(target: Connection): Connection {
        var current = Any()
        // Fora de uma transação (`autoCommit`), a trava do comando se solta com ele.
        val transaction = { current.takeUnless { target.autoCommit } }
        return proxy(target, Connection::class.java) { method, args ->
            val result = method.invoke(target, *args)
            if (method.name in ENDS) current = Any()
            val sql = args.firstOrNull() as? String
            when (result) {
                is CallableStatement -> statement(result, CallableStatement::class.java, sql, transaction)
                is PreparedStatement -> statement(result, PreparedStatement::class.java, sql, transaction)
                is Statement -> statement(result, Statement::class.java, null, transaction)
                else -> result
            }
        }
    }

    /**
     * [prepared] é o SQL do `prepareStatement`; sem ele, o SQL vem no próprio `execute`. [transaction] diz a transação aberta
     * na conexão na hora de executar.
     */
    private fun <T : Statement> statement(target: T, type: Class<T>, prepared: String?, transaction: () -> Any?): T {
        val parameters = sortedMapOf<Int, Any?>()
        return proxy(target, type) { method, args ->
            val index = args.firstOrNull() as? Int
            when {
                method.name == "clearParameters" -> parameters.clear()
                method.name == "setNull" && index != null -> parameters[index] = null
                method.name.startsWith("set") && index != null && args.size >= 2 -> parameters[index] = args[1]
                method.name.startsWith("execute") ->
                    record(prepared ?: args.firstOrNull() as? String, parameters.values.toList(), transaction())
            }
            method.invoke(target, *args)
        }
    }

    private fun record(sql: String?, parameters: List<Any?>, transaction: Any?) {
        // O Spring põe uma requisição de mentira no `RequestContextHolder` de todo teste web; só conta a que o
        // `DispatcherServlet` atende.
        val attributes = RequestContextHolder.getRequestAttributes()
            ?.takeIf { it.getAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) != null }
            ?: return
        val text = sql?.let(::statement) ?: return
        val queries = attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) as? Queries ?: Queries().also { queries ->
            attributes.setAttribute(ATTRIBUTE, queries, RequestAttributes.SCOPE_REQUEST)
            attributes.registerDestructionCallback(ATTRIBUTE, { finished(attributes, queries) }, RequestAttributes.SCOPE_REQUEST)
        }
        val query = Query(text, parameters)
        queries += query
        transaction?.let { queries.transactions.getOrPut(it, ::mutableListOf) += query }
        if (reads(text)) selects[text] = parameters
        unrecognized += unrecognized(listOf(text))
    }

    /** O comando de [sql] numa linha só, sem o que vem antes dele ([prefix]). */
    fun statement(sql: String): String = sql.trim().replace(whitespace, " ").replace(prefix, "")

    fun unrecognized(statements: List<String>): List<String> = statements.filterNot { reads(it) || writing.containsMatchIn(it) }

    private fun finished(attributes: RequestAttributes, queries: Queries) {
        val request = (attributes as? ServletRequestAttributes)?.request ?: return
        val route = "${request.method} ${request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) ?: request.requestURI}"
        repeated += repeatedReads(route, queries)
        queries.transactions.values.forEach { LockOrder.saw(route, it) }
    }

    fun repeatedReads(route: String, queries: List<Query>): List<String> = queries.filter { reads(it.sql) }.groupBy(Query::sql)
        .filterValues { runs -> runs.map(Query::comparable).distinct().size > REPEAT_MAX }.keys.map { "$route repete ${it.take(SHOWN)}" }

    /** Um comando executado: o SQL e os parâmetros da execução. */
    data class Query(val sql: String, val parameters: List<Any?>) {
        /** Os parâmetros comparáveis por valor: `byte[]` não tem `equals` de conteúdo. */
        val comparable get() = parameters.map { if (it is ByteArray) it.toList() else it }
    }

    private fun reads(sql: String) = reading.containsMatchIn(sql)

    private fun <T : Any> proxy(target: T, type: Class<T>, handle: (Method, Array<Any?>) -> Any?): T = type.cast(
        Proxy.newProxyInstance(QueryLog::class.java.classLoader, arrayOf(type)) { _, method, args ->
            try {
                handle(method, args ?: emptyArray())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        },
    )

    private class Queries : ArrayList<Query>() {
        /** Os comandos de cada transação da requisição, na ordem. */
        val transactions = mutableMapOf<Any, MutableList<Query>>()
    }
}
