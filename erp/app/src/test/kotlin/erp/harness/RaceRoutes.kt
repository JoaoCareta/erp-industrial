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
 * O `@Races` vale pelo que o teste faz: todo contexto de teste do Spring anota a rota de cada requisição atendida
 * (`MÉTODO /padrão`, como no `openapi.json`), e o teste que declara uma rota que não chamou reprova. Sem isso, o
 * `scripts/inventory.py` aceitaria a anotação de um teste que corre por outro caminho.
 */
class RaceRoutes :
    ContextCustomizerFactory,
    TestExecutionListener {
    override fun createContextCustomizer(testClass: Class<*>, attributes: List<ContextConfigurationAttributes>): ContextCustomizer =
        Customizer

    override fun beforeTestMethod(testContext: TestContext) = called.clear()

    override fun afterTestMethod(testContext: TestContext) {
        val declared = testContext.testMethod.getAnnotation(Races::class.java)?.routes ?: return
        val missing = uncalled(declared, called)
        if (missing.isNotEmpty()) throw AssertionError("O teste não chama a rota que diz fazer correr: $missing")
    }

    private object Customizer : ContextCustomizer {
        override fun customizeContext(context: ConfigurableApplicationContext, merged: MergedContextConfiguration) =
            context.beanFactory.registerSingleton("raceRoutes", MappedInterceptor(null, Recorder))
    }

    private object Recorder : HandlerInterceptor {
        override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
            (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) as? String)?.let { called += "${request.method} $it" }
            return true
        }
    }

    companion object {
        private val called: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** As rotas [declared] no `@Races` que não estão entre as [called] pelo teste. */
        fun uncalled(declared: Array<out String>, called: Set<String>): List<String> = declared.filterNot { it in called }
    }
}
