package erp.shared.web

import org.flywaydb.core.Flyway
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Sinal de prontidão usado pelo deploy: responde depois que as migrações foram aplicadas. */
@RestController
class Readiness(private val flyway: Flyway) {
    @GetMapping("/api/ready")
    fun ready() = mapOf("migrations" to flyway.info().applied().count { it.state.isApplied && !it.state.isFailed })
}
