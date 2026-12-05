package erp.stock.application

import org.springframework.jdbc.core.simple.JdbcClient

/** Exemplo ruim do `HarnessSelfTest`: SQL fora do adaptador de persistência. */
class JdbcFixture(val jdbc: JdbcClient)
