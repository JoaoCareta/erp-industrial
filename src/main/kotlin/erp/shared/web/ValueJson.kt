package erp.shared.web

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.core.StreamReadConstraints
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.std.ToStringSerializer

/**
 * `Money` e `Quantity` trafegam como texto decimal, para não perder precisão no navegador. Enums trafegam pelo
 * `toString`, que nos enums `Keyed` é a chave estável do contrato (as entradas Kotlin ficam em maiúsculas). Numa rota, o
 * controlador recebe o texto e chama o `parse` do enum: a conversão do Spring aceitaria também o nome da constante.
 */
@Configuration
class ValueJson {
    @Bean
    fun kernelValues(): SimpleModule = SimpleModule("kernel-values")
        .addSerializer(Money::class.java, ToStringSerializer.instance)
        .addSerializer(Quantity::class.java, ToStringSerializer.instance)

    @Bean
    fun keyedEnums() = JsonMapperBuilderCustomizer { it.keyedEnums() }

    /**
     * Limites de leitura de JSON (auditoria 2.13): documento, texto, número e aninhamento. O Spring resolve este
     * personalizador antes de criar o `JsonMapper`, então a fábrica de leitura já nasce com os limites.
     */
    @Bean
    fun readLimits(): JsonMapperBuilderCustomizer {
        StreamReadConstraints.overrideDefaultStreamReadConstraints(READ_LIMITS)
        return JsonMapperBuilderCustomizer { }
    }
}

/** Uma foto (512 KB em base64) cabe com folga; um documento de vários megabytes ou um número de mil dígitos, não. */
val READ_LIMITS: StreamReadConstraints = StreamReadConstraints.builder()
    .maxDocumentLength(4L * 1024 * 1024)
    .maxStringLength(1024 * 1024)
    .maxNumberLength(40)
    .maxNestingDepth(64)
    .maxNameLength(256)
    .build()

fun JsonMapper.Builder.keyedEnums(): JsonMapper.Builder =
    enable(EnumFeature.WRITE_ENUMS_USING_TO_STRING, EnumFeature.READ_ENUMS_USING_TO_STRING)
