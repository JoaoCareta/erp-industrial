package erp.shared.web

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.std.ToStringSerializer

/** `Money` e `Quantity` trafegam como texto decimal, para não perder precisão no navegador. */
@Configuration
class ValueJson {
    @Bean
    fun kernelValues(): SimpleModule = SimpleModule("kernel-values")
        .addSerializer(Money::class.java, ToStringSerializer.instance)
        .addSerializer(Quantity::class.java, ToStringSerializer.instance)
}
