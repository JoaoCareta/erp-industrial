package erp.portrait

import erp.harness.QueryLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper

/**
 * Retrato HTTP: cada rota, para cada perfil e fábrica, com o status, o hash do corpo e quantos comandos SQL ela executou
 * (`q=`, do [QueryLog]): uma consulta a mais aparece como diferença no retrato. Primeiro todas as leituras, depois
 * as escritas com corpo `{}`: a negativa (401/403) sai do interceptor antes de ler o corpo e não grava nada; a permitida
 * mostra o 400 de validação, ou o 2xx de uma escrita que aceita `{}` e grava. As leituras vêm antes para que nenhuma
 * escrita mude o que elas mostram; a ordem das escritas é fixa, então o que uma grava e a seguinte lê também é.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PortraitClock::class)
@Tag("portrait")
class HttpPortraitTest @Autowired constructor(
    val mvc: MockMvc,
    @param:Qualifier("requestMappingHandlerMapping") val mapping: RequestMappingHandlerMapping,
) {
    private val swept = mapping.routes().filter { it.key !in RouteSamples.skipped }.map { it.key }.distinct()

    @Test fun everyRouteIsSweptOrExplicitlySkipped() {
        val unfilled = swept.filter { key -> variables(key).any { it != "plant" && it !in RouteSamples.values } }
        assertEquals(emptyList<String>(), unfilled, "rota com variável sem valor em RouteSamples.values")
        val keys = mapping.routes().map { it.key }.toSet()
        assertEquals(emptyList<String>(), RouteSamples.skipped.keys.filter { it !in keys }, "rota pulada que não existe")
        assertEquals(emptyList<String>(), RouteSamples.queries.keys.filter { it !in swept }, "parâmetros de rota fora da varredura")
        assertEquals(emptyList<String>(), UNSTABLE.keys.filter { it !in swept }, "campo instável de rota fora da varredura")
    }

    @Test fun readsAndDenialsMatchTheRecordedPortrait() {
        val (reads, writes) = swept.partition { it.startsWith("GET ") }
        // O histórico vem antes de todas: as negativas somam por minuto do relógio do banco, e o número de linhas dependeria de
        // quanto a varredura demorou.
        val lines = (reads.sortedBy { it !in UNSTABLE } + writes).flatMap { key ->
            val (method, template) = key.split(" ", limit = 2)
            val plants = if ("{plant}" in template) RouteSamples.plants else listOf(null)
            plants.flatMap { plant ->
                val query = RouteSamples.queries[key]?.let { "?$it" }.orEmpty()
                val path = fill(template, plant) + query
                Persona.entries.map { persona -> "${persona.name}|$method $path|${call(persona, key, path)}" }
            }
        }
        assertMatchesContract("http-portrait.txt", lines.joinToString("\n"))
    }

    private fun call(persona: Persona, key: String, path: String): String {
        val method = key.substringBefore(" ")
        val builder = request(HttpMethod.valueOf(method), path)
        if (method != "GET") builder.contentType(MediaType.APPLICATION_JSON).content("{}")
        persona.auth()?.let { builder.with(it) }
        val result = mvc.perform(builder).andReturn()
        val response = result.response
        val body = sha256(normalized(response.contentAsByteArray, UNSTABLE[key].orEmpty()))
        return "${response.status}|$body|q=${QueryLog.of(result.request).size}"
    }

    private fun variables(template: String) = VARIABLE.findAll(template).map { it.groupValues[1] }.toList()

    private fun fill(template: String, plant: String?) = VARIABLE.replace(template) { match ->
        val name = match.groupValues[1]
        if (name == "plant") checkNotNull(plant) else RouteSamples.values.getValue(name)
    }

    /**
     * As chaves do JSON são ordenadas e os campos de [unstable] trocados por um marcador; o resto fica exato (`1.50` não
     * vira `1.5`). Corpo que não é JSON vai cru.
     */
    private fun normalized(body: ByteArray, unstable: Set<String>): ByteArray = try {
        json.writeValueAsBytes(masked(json.readValue(body, Any::class.java), unstable))
    } catch (_: JacksonException) {
        body
    }

    private fun masked(value: Any?, unstable: Set<String>): Any? = when (value) {
        is Map<*, *> -> value.mapValues { (field, inner) -> if (field in unstable) "<instável>" else masked(inner, unstable) }
        is List<*> -> value.map { masked(it, unstable) }
        else -> value
    }

    private companion object {
        val VARIABLE = Regex("""\{(\w+)}""")
        val json: JsonMapper = JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()

        /**
         * Campos que mudam de uma execução para outra, provados instáveis ao rodar o retrato duas vezes com bancos novos.
         * O histórico de acessos carimba a negativa com o `utc_timestamp(6)` do banco (`access_audit.occurred_at` e
         * `last_at`), não com o relógio da aplicação.
         */
        val UNSTABLE = mapOf("GET /api/units/{plant}/user-administration/history" to setOf("at", "lastAt"))
    }
}
