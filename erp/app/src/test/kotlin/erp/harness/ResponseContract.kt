package erp.harness

import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.http.MediaType
import org.springframework.http.server.PathContainer
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.ContextConfigurationAttributes
import org.springframework.test.context.ContextCustomizer
import org.springframework.test.context.ContextCustomizerFactory
import org.springframework.test.context.MergedContextConfiguration
import org.springframework.test.context.TestContext
import org.springframework.test.context.TestExecutionListener
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.web.util.pattern.PathPattern
import org.springframework.web.util.pattern.PathPatternParser
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ConcurrentHashMap

/**
 * A resposta da API é a do contrato: o `MockMvc` de todo contexto de teste do Spring passa cada resposta por aqui, e ao fim
 * da classe reprova o status que a rota não documenta no `docs/openapi.json` e o corpo diferente do esquema ([OpenApiSchema]).
 */
class ResponseContract :
    ContextCustomizerFactory,
    TestExecutionListener {
    override fun createContextCustomizer(testClass: Class<*>, attributes: List<ContextConfigurationAttributes>): ContextCustomizer =
        Customizer

    override fun afterTestClass(testContext: TestContext) {
        val deviations = found.sorted().also { found.removeAll(it.toSet()) }
        if (deviations.isNotEmpty()) throw AssertionError("Resposta fora do docs/openapi.json:\n" + deviations.joinToString("\n"))
    }

    private object Customizer : ContextCustomizer {
        override fun customizeContext(context: ConfigurableApplicationContext, merged: MergedContextConfiguration) =
            context.beanFactory.registerSingleton(
                "responseContract",
                MockMvcBuilderCustomizer { (it as DefaultMockMvcBuilder).alwaysDo<DefaultMockMvcBuilder> { result -> heard(result) } },
            )
    }

    /** As respostas documentadas em [contract]. */
    class Documented(private val contract: JsonNode) {
        private val schemas = OpenApiSchema(contract)
        private val routes = contract["paths"].properties()
            .map { (path, operations) -> PathPatternParser.defaultInstance.parse(path) to operations }
            .sortedWith(compareBy(PathPattern.SPECIFICITY_COMPARATOR) { it.first })

        /**
         * Os desvios da [response] a `[method] [uri]`. A rota sai do caminho, e não do Spring, porque a recusa do filtro de
         * segurança vem antes de ele a escolher; a que não está no contrato é do `ContractTest`, que compara as duas listas.
         * A recusa do próprio Spring (`sendError`, como a do parâmetro que falta) só tem o status: o corpo dela é do contêiner.
         */
        fun deviations(method: String, uri: String, response: MockHttpServletResponse): List<String> {
            val path = PathContainer.parsePath(uri)
            val (route, operations) = routes.firstOrNull { it.first.matches(path) } ?: return emptyList()
            val operation = operations[method.lowercase()] ?: return emptyList()
            val documented = operation["responses"][response.status.toString()]
            val problems = when {
                documented == null -> listOf("status fora do contrato")
                response.errorMessage != null -> emptyList()
                else -> body(documented["content"], response)
            }
            return problems.map { "$method $route (${response.status}) $it" }
        }

        private fun body(content: JsonNode?, response: MockHttpServletResponse): List<String> {
            val text = response.getContentAsString(Charsets.UTF_8)
            if (content == null) return if (text.isEmpty()) emptyList() else listOf("corpo que o contrato não tem: ${text.take(SHOWN)}")
            val type = response.contentType?.let(MediaType::parseMediaType)?.let { "${it.type}/${it.subtype}" }
            val schema = content[type.orEmpty()]?.get("schema") ?: return listOf("corpo do tipo $type fora do contrato")
            return try {
                schemas.deviations(schema, json.readTree(text))
            } catch (e: JacksonException) {
                listOf("corpo que não é JSON: ${e.originalMessage}")
            }
        }
    }

    companion object {
        private const val SHOWN = 80
        private val json = ObjectMapper()
        private val documented by lazy { Documented(json.readTree(RepoFiles.doc("openapi.json"))) }
        private val found: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** A rota que espera (`DeferredResult`) só tem resposta no segundo passo, o do `asyncDispatch`. */
        private fun heard(result: MvcResult) {
            if (result.request.isAsyncStarted) return
            found += documented.deviations(checkNotNull(result.request.method), checkNotNull(result.request.requestURI), result.response)
        }
    }
}
