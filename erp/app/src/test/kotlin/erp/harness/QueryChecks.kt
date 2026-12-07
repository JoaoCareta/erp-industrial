package erp.harness

import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.ContextConfigurationAttributes
import org.springframework.test.context.ContextCustomizer
import org.springframework.test.context.ContextCustomizerFactory
import org.springframework.test.context.MergedContextConfiguration
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import javax.sql.DataSource

/**
 * As leituras limitadas (padrão 10/10, item 7) conferidas na integração. Todo contexto de teste do Spring ganha o
 * [QueryLog] no `DataSource` (`META-INF/spring.factories` do teste), e, ao fim de cada classe:
 * - `noQueryPerRow`: nenhuma requisição repete a mesma leitura mais de [QueryLog.REPEAT_MAX] vezes.
 */
class QueryChecks :
    ContextCustomizerFactory,
    TestExecutionListener {
    override fun createContextCustomizer(testClass: Class<*>, attributes: List<ContextConfigurationAttributes>): ContextCustomizer =
        Customizer

    override fun afterTestClass(testContext: TestContext) {
        val repeated = QueryLog.repeated.sorted().also { QueryLog.repeated.removeAll(it.toSet()) }
        val unlisted = KnownDeviations.unlisted("noQueryPerRow", repeated)
        if (unlisted.isNotEmpty()) throw AssertionError("Leitura sem limite:\n" + unlisted.joinToString("\n"))
    }

    private object Customizer : ContextCustomizer {
        override fun customizeContext(context: ConfigurableApplicationContext, merged: MergedContextConfiguration) =
            context.beanFactory.addBeanPostProcessor(Wrapper)
    }

    private object Wrapper : BeanPostProcessor {
        override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
            if (bean is DataSource) QueryLog.wrap(bean) else bean
    }
}
