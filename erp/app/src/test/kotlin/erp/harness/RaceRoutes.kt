package erp.harness

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.ContextConfigurationAttributes
import org.springframework.test.context.ContextCustomizer
import org.springframework.test.context.ContextCustomizerFactory
import org.springframework.test.context.MergedContextConfiguration
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.handler.MappedInterceptor
import java.util.concurrent.ConcurrentHashMap

/**
 * O `@Races` vale pelo que o teste faz: todo contexto de teste do Spring anota a rota de cada requisição atendida por uma
 * thread da corrida (`MÉTODO /padrão`, como no `openapi.json`), e o teste que declara uma rota que não fez correr reprova.
 * A preparação e a conferência, feitas na thread do próprio teste, não contam, nem a corrida de um comando só: ele precisa de
 * outro, da mesma corrida, na thread ao lado. Sem isso, o `scripts/inventory.py` aceitaria a anotação de um teste que corre por
 * outro caminho, ou que só chama a rota na preparação. O limite: dois comandos do mesmo `pool` contam mesmo que o teste espere
 * um acabar para mandar o outro; quem garante que eles se cruzam é o `mvc.race`.
 */
class RaceRoutes :
    ContextCustomizerFactory,
    TestExecutionListener {
    override fun createContextCustomizer(testClass: Class<*>, attributes: List<ContextConfigurationAttributes>): ContextCustomizer =
        Customizer

    override fun beforeTestMethod(testContext: TestContext) = begin()

    override fun afterTestMethod(testContext: TestContext) {
        val declared = testContext.testMethod.getAnnotation(Races::class.java)?.routes ?: return
        val missing = uncalled(declared, raced)
        if (missing.isNotEmpty()) throw AssertionError("O teste não chama a rota que diz fazer correr: $missing")
    }

    private object Customizer : ContextCustomizer {
        override fun customizeContext(context: ConfigurableApplicationContext, merged: MergedContextConfiguration) =
            context.beanFactory.registerSingleton("raceRoutes", MappedInterceptor(null, Recorder))
    }

    private object Recorder : HandlerInterceptor {
        override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
            (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) as? String)?.let { heard("${request.method} $it") }
            return true
        }
    }

    companion object {
        /** A thread e a rota de cada comando atendido fora da thread do teste. */
        private val called: MutableSet<Pair<String, String>> = ConcurrentHashMap.newKeySet()

        @Volatile private var test: Thread? = null

        /**
         * As rotas chamadas desde o [begin] em corrida de dois comandos ou mais. Cada corrida tem o seu `ExecutorService`, que
         * chama as threads de `pool-N-thread-1`, `pool-N-thread-2`...: o começo do nome diz a corrida.
         */
        val raced: Set<String>
            get() = called.groupBy { (thread) -> thread.substringBeforeLast('-') }.values
                .filter { race -> race.distinctBy { it.first }.size > 1 }
                .flatMapTo(mutableSetOf()) { race -> race.map { it.second } }

        /** Começa um teste: esquece as rotas do anterior e guarda a thread dele, cujas chamadas não são corrida. */
        fun begin() {
            called.clear()
            test = Thread.currentThread()
        }

        /** A [route] atendida conta só fora da thread do teste, e a leitura não é rival de ninguém. */
        fun heard(route: String) {
            if (Thread.currentThread() !== test && !route.startsWith("GET ")) called += Thread.currentThread().name to route
        }

        /** As rotas [declared] no `@Races` que não estão entre as [called] pelo teste. */
        fun uncalled(declared: Array<out String>, called: Set<String>): List<String> = declared.filterNot { it in called }
    }
}
