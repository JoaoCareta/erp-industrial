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

    /** Onde um acesso vale: a unidade inteira (sem [sectors]) ou os setores, pelos nomes. */
    data class Reach(val sectors: List<String>?) : Shown

    /** As ações liberadas num módulo, pelos rótulos; nenhuma é a falta de acesso. */
    data class Granted(val actions: List<String>) : Shown

    /** Rótulo de um campo do cartão do quadro ou da prévia; o de um canal de venda leva o nome do canal. */
    sealed interface Label : Shown {
        data object Count : Label

        data object Product : Label

        data object Responsible : Label

        data object EstimatedCost : Label

        data class ReferencePrice(val channel: String) : Label

        data class Commission(val channel: String) : Label
    }
}

/** Rótulo da OS na tela, na busca e nas mensagens: `OS-0007`, com ao menos [DIGITS] dígitos. */
object OrderLabel {
    const val DIGITS = 4

    fun of(number: Long) = "OS-" + number.toString().padStart(DIGITS, '0')
}
