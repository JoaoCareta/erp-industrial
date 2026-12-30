package erp.engineering.adapters.persistence

import erp.engineering.api.SheetVersion
import erp.engineering.application.CompositionReads
import erp.engineering.domain.FrozenPart
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** As peças nas versões dos produtos, lidas direto do corpo publicado (composição, 4.5 e 4.7). */
@Repository
class JdbcCompositionReads(private val db: JdbcTemplate) : CompositionReads {
    override fun frozen(group: GroupId, part: UUID): List<FrozenPart> = db.query(
        """select i.id,i.code,i.name,p.version,frozen.version as part_version
           from item i join current_publication p on p.product_id=i.id
               and p.version=(select max(v.version) from current_publication v where v.product_id=i.id)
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

    override fun citing(group: GroupId, parts: Collection<UUID>): List<SheetVersion> = parts.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select p.product_id,p.version from item i join current_publication p on p.product_id=i.id
                   and p.version=(select max(v.version) from current_publication v where v.product_id=i.id)
               cross join json_table(p.body,'$.sheet.pieces[*]' columns(part_id char($UUID_TEXT) path '$.partId')) piece
               where i.group_id=? and i.kind='product' and i.active and piece.part_id in (${chunk.joinToString(",") { "?" }})
               group by p.product_id,p.version""",
            { row, _ -> SheetVersion(row.getObject("product_id", UUID::class.java), row.getInt("version")) },
            group.value,
            *chunk.map(UUID::toString).toTypedArray(),
        )
    }.distinct()

    override fun published(group: GroupId, item: UUID): Boolean = db.one(
        """select exists(select 1 from publication p join item i on i.id=p.product_id
           where i.group_id=? and (i.id=? or json_search(p.body,'one',?) is not null))""",
        Boolean::class.java,
        group.value,
        item,
        item.toString(),
    )
}
