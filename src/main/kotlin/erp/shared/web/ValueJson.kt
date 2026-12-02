package erp.shared.web

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
}

fun JsonMapper.Builder.keyedEnums(): JsonMapper.Builder =
    enable(EnumFeature.WRITE_ENUMS_USING_TO_STRING, EnumFeature.READ_ENUMS_USING_TO_STRING)
