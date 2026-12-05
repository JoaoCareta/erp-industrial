package erp.access.adapters.persistence

import erp.shared.adapters.persistence.SchemaModule
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * O módulo de esquema do Acesso (ADR 0011): sobe primeiro e sem linha de base, para recusar um banco com tabelas e sem
 * o histórico dele.
 */
@Configuration
class PlatformSchema {
    @Bean
    fun platformSchemaModule() = SchemaModule("platform", "db/platform", order = 10, baseline = false)
}
