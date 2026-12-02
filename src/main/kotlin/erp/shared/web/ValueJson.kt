package erp.shared.web

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.core.convert.converter.ConverterFactory
import org.springframework.format.FormatterRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.std.ToStringSerializer

/**
 * `Money` e `Quantity` trafegam como texto decimal, para não perder precisão no navegador. Enums trafegam pelo
 * `toString`, que nos enums `Keyed` é a chave estável do contrato (as entradas Kotlin ficam em maiúsculas).
 */
@Configuration
class ValueJson : WebMvcConfigurer {
    @Bean
    fun kernelValues(): SimpleModule = SimpleModule("kernel-values")
        .addSerializer(Money::class.java, ToStringSerializer.instance)
        .addSerializer(Quantity::class.java, ToStringSerializer.instance)

    @Bean
    fun keyedEnums() = JsonMapperBuilderCustomizer { it.keyedEnums() }

    /** Rotas e parâmetros convertem enums pela mesma chave do JSON. */
    override fun addFormatters(registry: FormatterRegistry) {
        registry.addConverterFactory(EnumByKey)
    }

    private object EnumByKey : ConverterFactory<String, Enum<*>> {
        override fun <T : Enum<*>> getConverter(targetType: Class<T>) = Converter<String, T> { source ->
            requireNotNull(targetType.enumConstants.firstOrNull { it.toString() == source }) { "Valor inválido: $source" }
        }
    }
}

fun JsonMapper.Builder.keyedEnums(): JsonMapper.Builder =
    enable(EnumFeature.WRITE_ENUMS_USING_TO_STRING, EnumFeature.READ_ENUMS_USING_TO_STRING)
