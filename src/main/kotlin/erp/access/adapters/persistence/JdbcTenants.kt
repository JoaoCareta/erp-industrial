package erp.access.adapters.persistence

import erp.access.application.TenantRealm
import erp.access.application.TenantRepository
import erp.shared.kernel.GroupId
import erp.shared.web.TrustedIssuers
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/** Clientes da instalação: cada um com o emissor (realm) do seu login. Um cliente suspenso some da lista na hora. */
@Repository
class JdbcTenants(private val db: JdbcTemplate) :
    TrustedIssuers,
    TenantRepository {
    override fun jwks(issuer: String): String? = db.queryForList(
        "select jwks_uri from tenant where issuer=? and active limit 1",
        String::class.java,
        issuer,
    ).firstOrNull()

    override fun realm(issuer: String): TenantRealm? = db.query(
        "select group_id,realm,directory_client from tenant where issuer=? and active order by group_id limit 1",
        { row, _ -> TenantRealm(GroupId(row.getString("group_id")), row.getString("realm"), row.getString("directory_client")) },
        issuer,
    ).firstOrNull()
}
