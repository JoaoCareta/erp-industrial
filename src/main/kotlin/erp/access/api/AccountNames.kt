package erp.access.api

import erp.shared.kernel.GroupId

/** Conta que assina um registro histórico, com o nome cadastrado e a indicação de remoção. */
data class AccountName(val name: String, val removed: Boolean)

/** Identifica o autor gravado em registros históricos de outros contextos. */
fun interface AccountNames {
    /**
     * Conta do emissor e do assunto. Sem emissor (registros anteriores à gravação do emissor),
     * vale a única conta do grupo com o assunto; havendo mais de uma, nenhuma é devolvida.
     */
    fun find(group: GroupId, issuer: String?, subject: String): AccountName?
}
