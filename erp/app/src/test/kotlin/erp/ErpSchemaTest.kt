package erp

import erp.shared.adapters.persistence.SchemaModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/** ADR 0011: o ERP registra `erp` e, só com `ERP_DEMO=true`, a demonstração, ambos com linha de base. */
@Tag("unit")
class ErpSchemaTest {
    private fun registered(vararg properties: String): List<SchemaModule> {
        var modules = emptyList<SchemaModule>()
        ApplicationContextRunner().withUserConfiguration(ErpSchema::class.java).withPropertyValues(*properties)
            .run { context -> modules = context.getBeansOfType(SchemaModule::class.java).values.sortedBy { it.order } }
        return modules
    }

    @Test fun demoOnlyWhenEnabled() {
        val erp = SchemaModule("erp", "db/erp", 20, baseline = true)
        assertEquals(listOf(erp), registered())
        assertEquals(listOf(erp), registered("ERP_DEMO=false"))
        assertEquals(listOf(erp, SchemaModule("demo", "seed/demo", 30, baseline = true)), registered("ERP_DEMO=true"))
    }
}
