package erp.stock.domain

import org.springframework.transaction.annotation.Transactional

/** Exemplo ruim do `HarnessSelfTest`: transação e Spring no domínio. */
class TransactionalFixture {
    @Transactional
    fun run() = Unit
}
