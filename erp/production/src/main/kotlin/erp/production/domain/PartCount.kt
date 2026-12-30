package erp.production.domain

import java.util.UUID

/**
 * O que a OS encerrada deixa de uma peça (ADR 0045): as que ela concluiu na última etapa ([completed]) e as que os kits dela
 * levaram, do roteiro ou das separações ([assembled]). A OS encerrada não guarda nem reserva nada: as duas contas bastam ao saldo.
 */
data class PartCount(val completed: Long = 0, val assembled: Long = 0) {
    companion object {
        /**
         * A conta de cada peça que aparece nas [completed] ou numa das [assembled], que se somam; a que aparece com zero fica, e o
         * Estoque continua a mostrá-la.
         */
        fun of(completed: Map<UUID, Long>, vararg assembled: Map<UUID, Long>): Map<UUID, PartCount> =
            assembled.fold(completed.keys) { parts, used -> parts + used.keys }.associateWith { part ->
                PartCount(completed.getOrDefault(part, 0), assembled.sumOf { it.getOrDefault(part, 0) })
            }
    }
}
