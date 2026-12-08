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
 * A preparação e a conferência, feitas na thread do próprio teste, não contam. Sem isso, o `scripts/inventory.py`
 * aceitaria a anotação de um teste que corre por outro caminho, ou que só chama a rota uma vez por vez.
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
        private val called: MutableSet<String> = ConcurrentHashMap.newKeySet()

        @Volatile private var test: Thread? = null

        /** As rotas que as threads da corrida chamaram desde o [begin]. */
        val raced: Set<String> get() = called

        /** Começa um teste: esquece as rotas do anterior e guarda a thread dele, cujas chamadas não são corrida. */
        fun begin() {
            called.clear()
            test = Thread.currentThread()
        }

        /** A [route] atendida conta só fora da thread do teste. */
        fun heard(route: String) {
            if (Thread.currentThread() !== test) called += route
        }

        /** As rotas [declared] no `@Races` que não estão entre as [called] pelo teste. */
        fun uncalled(declared: Array<out String>, called: Set<String>): List<String> = declared.filterNot { it in called }
    }
}
