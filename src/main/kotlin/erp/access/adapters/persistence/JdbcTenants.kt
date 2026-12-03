package erp.access.adapters.persistence

import erp.access.application.TenantRealm
import erp.access.application.TenantRepository
import erp.access.domain.TenantLogin
import erp.shared.kernel.GroupId
import erp.shared.web.TrustedIssuers
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/**
 * Clientes da instalação: cada um com o emissor (realm) do seu login. Um cliente suspenso some da lista na hora.
 * O emissor da própria instalação (`OIDC_ISSUER`) busca as chaves no `OIDC_JWKS` do processo: o endereço gravado
 * pela migração vale para quem a rodou, que pode enxergar o Keycloak por outra rede.
 */
@Repository
class JdbcTenants(
    private val db: JdbcTemplate,
    @param:Value("\${OIDC_ISSUER:}") private val ownIssuer: String = "",
    @param:Value("\${OIDC_JWKS:}") private val ownJwks: String = "",
) : TrustedIssuers,
    TenantRepository {
    override fun jwks(issuer: String): String? = db.queryForList(
        "select jwks_uri from tenant where issuer=? and active limit 1",
        String::class.java,
        issuer,
    ).firstOrNull()?.let { stored -> ownJwks.takeIf { issuer == ownIssuer && it.isNotBlank() } ?: stored }

    override fun realm(issuer: String): TenantRealm? = db.query(
        "select group_id,realm,directory_client from tenant where issuer=? and active order by group_id limit 1",
        { row, _ -> TenantRealm(GroupId(row.getString("group_id")), row.getString("realm"), row.getString("directory_client")) },
        issuer,
    ).firstOrNull()

    override fun login(host: String): TenantLogin? {
        val active = db.query(
            "select t.web_host,t.realm,g.name from tenant t join business_group g on g.id=t.group_id where t.active",
            { row, _ -> Triple(row.getString("web_host"), row.getString("realm"), row.getString("name")) },
        )
        val match = active.singleOrNull { it.first.equals(host, ignoreCase = true) } ?: active.singleOrNull()?.takeIf { allSingle() }
        return match?.let { TenantLogin(it.third, it.second) }
    }

    private fun allSingle() = db.queryForObject("select count(*) from tenant", Int::class.java) == 1
}
