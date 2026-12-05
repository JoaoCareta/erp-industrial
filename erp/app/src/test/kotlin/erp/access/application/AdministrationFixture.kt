package erp.access.application

import org.springframework.context.ApplicationEventPublisher
import org.springframework.transaction.annotation.Transactional

/** Exemplos ruins do `HarnessSelfTest` na administração de acesso. */
class AdministrationFixture {
    /** Comando que não fecha pelo `AdministrationGate.done`; o nome termina como o dos serviços que a regra procura. */
    class UngatedAdministrationService {
        @Transactional
        fun rename() = Unit
    }

    /** Publica o fato à mão, sem o portão. */
    class PublisherFixture(private val events: ApplicationEventPublisher) {
        fun announce() = events.publishEvent("fato")
    }
}
