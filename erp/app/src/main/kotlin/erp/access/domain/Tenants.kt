package erp.access.domain

import erp.shared.kernel.GroupId

/**
 * Cliente (tenant): um grupo de empresas com o próprio emissor de login (realm do Keycloak) e o próprio endereço.
 * Tabela `tenant`; glossário "Cliente" e `docs/adr/0009-login-por-cliente.md`.
 */
data class TenantRealm(val group: GroupId, val realm: String, val directoryClient: String)

/** O que a tela precisa para levar ao login do cliente: nome exibido, realm e cliente público do login. */
data class TenantLogin(val name: String, val realm: String, val clientId: String = WEB_CLIENT) {
    companion object {
        /** Cliente público do login no realm de cada cliente; o mesmo em todos. */
        const val WEB_CLIENT = "erp-web"
    }
}

/** Endereço gravado de um cliente ativo, ou nulo quando o cliente ainda não tem endereço próprio. */
data class TenantAddress(val host: String?, val login: TenantLogin)

object TenantLogins {
    /**
     * O endereço conhecido leva ao seu cliente. Numa instalação com um cliente só, qualquer endereço leva a ele: não há
     * outro a revelar, e um proxy que reescreva o endereço não derruba o login. [total] conta também os suspensos: com
     * dois clientes e um suspenso, o ativo não passa a atender o endereço do outro.
     */
    fun resolve(host: String, active: List<TenantAddress>, total: Int): TenantLogin? =
        active.singleOrNull { it.host.equals(host, ignoreCase = true) }?.login ?: active.singleOrNull()?.takeIf { total == 1 }?.login
}
