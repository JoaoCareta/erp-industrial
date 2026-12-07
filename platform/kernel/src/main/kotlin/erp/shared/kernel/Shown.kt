package erp.shared.kernel

import java.math.BigDecimal

/**
 * Valor de um campo rotulado que a tela mostra como veio (cartão do quadro, prévia). A camada de aplicação monta o valor
 * tipado; o texto em português (`R$ 12,50`, `12,5%`) é escrito pelo adaptador web, na serialização.
 */
sealed interface Shown {
    data class Reais(val money: Money) : Shown

    /** Percentual em pontos: `12.5` é 12,5%. */
    data class Percent(val points: BigDecimal) : Shown

    data class Plain(val text: String) : Shown

    /** Nome de uma conta; a removida sai marcada como tal. */
    data class Account(val name: String, val removed: Boolean) : Shown

    /** A raia das peças que terminaram o roteiro. */
    data object Finished : Shown

    /** Unidade do contrato de um serviço de terceiro: kit ou peça. */
    data class ContractUnit(val kit: Boolean) : Shown
}
