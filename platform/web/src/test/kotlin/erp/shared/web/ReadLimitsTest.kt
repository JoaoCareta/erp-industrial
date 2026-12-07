package erp.shared.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.core.StreamReadConstraints
import tools.jackson.databind.json.JsonMapper

/**
 * Volta ao 10/10, 9.4: o `JsonMapper` do Spring nasce com os limites de leitura (auditoria 2.13) mesmo sendo o primeiro da
 * JVM, como em produção, e mesmo quando um bean o pede antes desta configuração, como o `KeycloakDirectory` na varredura.
 */
@Tag("unit")
class ReadLimitsTest {
    @Configuration(proxyBeanMethods = false)
    class EarlyReader {
        @Bean fun early(json: JsonMapper): String = json.toString()
    }

    @Test fun theSpringMapperIsBornWithTheReadLimits() {
        StreamReadConstraints.overrideDefaultStreamReadConstraints(null)
        try {
            ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))
                .withUserConfiguration(EarlyReader::class.java, ValueJson::class.java, ReadLimits::class.java)
                .run { context ->
                    val limits = context.getBean(JsonMapper::class.java).tokenStreamFactory().streamReadConstraints()
                    assertEquals(READ_LIMITS.maxNumberLength, limits.maxNumberLength)
                    assertEquals(READ_LIMITS.maxNestingDepth, limits.maxNestingDepth)
                }
        } finally {
            StreamReadConstraints.overrideDefaultStreamReadConstraints(null)
        }
    }
}
