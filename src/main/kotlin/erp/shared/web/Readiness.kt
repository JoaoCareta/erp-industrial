package erp.shared.web

import org.flywaydb.core.Flyway
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Indica se o processo recebeu a configuração do diretório de identidades, sem contatá-lo. */
interface DirectoryStatus {
    val configured: Boolean
}

/** Sinal de prontidão usado pelo deploy: responde depois que as migrações foram aplicadas. */
@RestController
class Readiness(private val flyway: Flyway, private val directory: DirectoryStatus) {
    @GetMapping("/api/ready")
    fun ready() = mapOf(
        "migrations" to flyway.info().applied().count { it.state.isApplied && !it.state.isFailed },
        "directoryConfigured" to directory.configured,
    )
}
