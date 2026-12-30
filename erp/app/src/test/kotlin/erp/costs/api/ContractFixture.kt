package erp.costs.api

/** Exemplo do `HarnessSelfTest`: `idle` só o próprio contexto chama; `total` depende de `each`, que ninguém de fora chama. */
interface ContractFixture {
    fun total(): Int = each() + each()

    fun each(): Int

    fun idle(times: Int = 1): Int
}

/** O que Custos pede, e o Estoque implementa. */
interface ProvidedFixture {
    fun provided(): Int
}
