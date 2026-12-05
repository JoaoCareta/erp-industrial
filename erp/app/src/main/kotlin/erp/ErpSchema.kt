package erp

import erp.shared.adapters.persistence.SchemaModule
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Os módulos de esquema do ERP (ADR 0011), depois da plataforma: `db/erp` e, só com `ERP_DEMO=true`, a demonstração
 * (`seed/demo`). Os dois encontram as tabelas da plataforma e começam o histórico numa linha de base V0.
 */
@Configuration
class ErpSchema {
    @Bean
    fun erpSchemaModule() = SchemaModule("erp", "db/erp", order = 20, baseline = true)

    @Bean
    @ConditionalOnBooleanProperty("ERP_DEMO")
    fun demoSchemaModule() = SchemaModule("demo", "seed/demo", order = 30, baseline = true)
}
