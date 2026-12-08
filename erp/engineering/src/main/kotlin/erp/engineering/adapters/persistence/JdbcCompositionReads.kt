package erp.engineering.adapters.persistence

import erp.engineering.application.CompositionReads
import erp.engineering.domain.FrozenPart
import erp.shared.kernel.GroupId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** As fichas das peças congeladas nas versões dos produtos (`partSheets`), lidas direto do corpo publicado (composição, 4.5). */
@Repository
class JdbcCompositionReads(private val db: JdbcTemplate) : CompositionReads {
    override fun frozen(group: GroupId, part: UUID): List<FrozenPart> = db.query(
        """select i.id,i.code,i.name,p.version,frozen.version as part_version
           from item i join publication p on p.product_id=i.id
               and p.version=(select max(v.version) from publication v where v.product_id=i.id)
           cross join json_table(p.body,'$.partSheets[*]' columns(
               part_id char($UUID_TEXT) path '$.snapshot.part.id', version int path '$.version')) frozen
           where i.group_id=? and i.kind='product' and i.active and frozen.part_id=?
           order by i.code,i.id""",
        { row, _ ->
            FrozenPart(
                row.getObject("id", UUID::class.java),
                row.getString("code"),
                row.getString("name"),
                row.getInt("version"),
                row.getInt("part_version"),
            )
        },
        group.value,
        part.toString(),
    )
}
