package erp.access.adapters

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/**
 * O cliente que já existia antes do login por cliente: o emissor (`OIDC_ISSUER`) e o endereço das chaves (`OIDC_JWKS`)
 * configurados no processo. É a única leitura dessas variáveis no código; a demonstração (`seed/demo`) as recebe como
 * placeholders do Flyway para gravar as próprias linhas de `tenant`. Esse cliente difere dos novos em três pontos: as chaves vêm do
 * processo (a migração pode ter enxergado o Keycloak por outra rede), o diretório usa `ERP_DIRECTORY_CLIENT` e o segredo
 * `ERP_DIRECTORY_SECRET`.
 */
@Component
class OwnInstallation(@param:Value("\${OIDC_ISSUER:}") val issuer: String, @param:Value("\${OIDC_JWKS:}") val jwks: String = "") {
    fun owns(issuer: String) = issuer == this.issuer
}
