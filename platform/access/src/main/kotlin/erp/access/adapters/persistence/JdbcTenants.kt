package erp.access.adapters.persistence

import erp.access.adapters.OwnInstallation
import erp.access.application.TenantRepository
import erp.access.domain.TenantAddress
import erp.access.domain.TenantLogin
import erp.access.domain.TenantRealm
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import erp.shared.web.TrustedIssuers
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/**
 * Clientes da instalação: cada um com o emissor (realm) do seu login. Um cliente suspenso some da lista na hora.
 * O emissor da própria instalação busca as chaves no endereço do processo ([OwnInstallation]).
 */
@Repository
class JdbcTenants(private val db: JdbcTemplate, private val own: OwnInstallation) :
    TrustedIssuers,
    TenantRepository {
    override fun jwks(issuer: String): String? = db.queryForList(
        "select jwks_uri from tenant where issuer=? and active limit 1",
        String::class.java,
        issuer,
    ).firstOrNull()?.let { stored -> ownJwks(issuer) ?: stored }

    /** As chaves da própria instalação, no endereço do processo; nulas para outro emissor ou sem esse endereço. */
    private fun ownJwks(issuer: String): String? = own.jwks.takeIf { own.owns(issuer) && it.isNotBlank() }

    override fun realm(issuer: String): TenantRealm? = db.query(
        "select group_id,realm,directory_client from tenant where issuer=? and active order by group_id limit 1",
        { row, _ -> TenantRealm(GroupId(row.getString("group_id")), row.getString("realm"), row.getString("directory_client")) },
        issuer,
    ).firstOrNull()

    override fun addresses(): List<TenantAddress> = db.query(
        "select t.web_host,t.realm,g.name from tenant t join business_group g on g.id=t.group_id where t.active",
    ) { row, _ -> TenantAddress(row.getString("web_host"), TenantLogin(row.getString("name"), row.getString("realm"))) }

    override fun count(): Int = db.one("select count(*) from tenant", Int::class.java)
}
