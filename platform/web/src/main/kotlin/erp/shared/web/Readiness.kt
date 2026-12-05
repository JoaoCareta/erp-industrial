package erp.shared.web

import erp.shared.adapters.persistence.Migrations
import org.flywaydb.core.Flyway
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Indica se o processo recebeu a configuração do diretório de identidades, sem contatá-lo. */
interface DirectoryStatus {
    val configured: Boolean
}

/**
 * Sinal de prontidão usado pelo deploy. A rota pública diz só se a API está pronta; o detalhe
 * (migrações e diretório) fica na rota autenticada, para não expor o estado interno a qualquer um.
 */
@RestController
class Readiness(private val migrations: Migrations, private val directory: DirectoryStatus) {
    @PublicRoute
    @GetMapping("/api/ready")
    fun ready(): ResponseEntity<Map<String, Boolean>> {
        val ready = migrations.modules.all { applied(it) > 0 && failed(it) == 0 } && directory.configured
        return ResponseEntity.status(if (ready) HttpStatus.OK else HttpStatus.SERVICE_UNAVAILABLE).body(mapOf("ready" to ready))
    }

    @SignedInRoute
    @GetMapping("/api/ready/detail")
    fun detail() = mapOf("migrations" to appliedTotal(), "directoryConfigured" to directory.configured)

    private fun appliedTotal() = migrations.modules.sumOf(::applied)

    /** Cada módulo (plataforma, ERP e, se ligada, a demonstração) precisa de migrações aplicadas e de nenhuma falhada. */
    private fun applied(module: Flyway) = module.info().applied().count { it.state.isApplied && !it.state.isFailed }

    private fun failed(module: Flyway) = module.info().applied().count { it.state.isFailed }
}
