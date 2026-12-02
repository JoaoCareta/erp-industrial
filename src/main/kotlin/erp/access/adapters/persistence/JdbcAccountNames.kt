package erp.access.adapters.persistence

import erp.access.api.AccountName
import erp.access.api.AccountNames
import erp.shared.kernel.GroupId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class JdbcAccountNames(private val db: JdbcTemplate) : AccountNames {
    override fun find(group: GroupId, issuer: String?, subject: String): AccountName? {
        val rows = if (issuer != null) {
            db.query("select name,removed_at is not null as removed from account where issuer=? and subject=?", { row, _ ->
                AccountName(row.getString("name"), row.getBoolean("removed"))
            }, issuer, subject)
        } else {
            db.query("select name,removed_at is not null as removed from account where group_id=? and subject=?", { row, _ ->
                AccountName(row.getString("name"), row.getBoolean("removed"))
            }, group.value, subject)
        }
        return rows.singleOrNull()
    }
}
