package erp.engineering.adapters.persistence

import erp.engineering.application.SheetRemovalRepository
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcSheetRemovals(private val db: JdbcTemplate) : SheetRemovalRepository {
    override fun current(owner: UUID): List<Int> =
        db.query("select version from current_publication where product_id=? order by version", { row, _ -> row.getInt(1) }, owner)

    override fun removed(group: GroupId, owner: UUID, version: Int): Boolean = db.one(
        """select exists(select 1 from removed_publication r join item i on i.id=r.product_id
            where i.group_id=? and r.product_id=? and r.version=?)""",
        Boolean::class.java,
        group.value,
        owner,
        version,
    )

    override fun share(owner: UUID, version: Int) {
        db.queryForList("$DRAFT lock in share mode", UUID::class.java, owner, version)
    }

    override fun lock(owner: UUID, version: Int): UUID? =
        db.queryForList("$DRAFT for update", UUID::class.java, owner, version).firstOrNull()

    override fun remove(owner: UUID, version: Int, draft: UUID, actor: Actor): Boolean {
        db.update(
            "insert into removed_publication(product_id,version,actor_subject,actor_issuer) values(?,?,?,?)",
            owner,
            version,
            actor.subject,
            actor.issuer,
        )
        val erased = unused { db.update("delete from publication where product_id=? and version=?", owner, version) }
        if (erased) db.update("delete from draft where id=?", draft)
        return erased
    }

    override fun lockAll(group: GroupId, owner: UUID) {
        db.queryForList(
            """select p.version from publication p join item i on i.id=p.product_id
                where i.group_id=? and p.product_id=? order by p.version for update""",
            Int::class.java,
            group.value,
            owner,
        )
    }

    override fun removeAll(owner: UUID, actor: Actor): Boolean = unused {
        db.update(
            """insert into removed_publication(product_id,version,actor_subject,actor_issuer)
                select product_id,version,?,? from current_publication where product_id=?""",
            actor.subject,
            actor.issuer,
            owner,
        )
        for (table in listOf("publication", "draft", "removed_publication")) db.update("delete from $table where product_id=?", owner)
    }

    /** A chave estrangeira da OS recusa apagar a versão que ela usa; só a instrução recusada é desfeita. */
    private fun unused(delete: () -> Unit): Boolean = try {
        delete()
        true
    } catch (_: DataIntegrityViolationException) {
        false
    }

    private companion object {
        const val DRAFT = "select draft_id from publication where product_id=? and version=?"
    }
}
