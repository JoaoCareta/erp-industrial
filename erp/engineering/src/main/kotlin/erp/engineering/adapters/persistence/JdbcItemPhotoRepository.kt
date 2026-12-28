package erp.engineering.adapters.persistence

import erp.engineering.application.ItemPhotoRepository
import erp.engineering.application.StoredPhoto
import erp.engineering.domain.Kind
import erp.engineering.domain.PhotoContent
import erp.shared.kernel.GroupId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcItemPhotoRepository(private val db: JdbcTemplate) : ItemPhotoRepository {
    override fun replace(item: UUID, content: PhotoContent?) {
        if (content == null) {
            db.update("delete from item_photo where item_id=?", item)
        } else {
            db.update(
                """insert into item_photo(item_id,media_type,image_data) values(?,?,?)
                on duplicate key update media_type=values(media_type), image_data=values(image_data)""",
                item,
                content.mediaType,
                content.bytes,
            )
        }
    }

    override fun find(group: GroupId, item: UUID, kind: Kind?): StoredPhoto? = db.query(
        """select p.media_type, p.image_data from item i left join item_photo p on p.item_id=i.id
            where i.group_id=? and i.id=? and i.kind in ('material','product') and i.kind=coalesce(?,i.kind)""",
        { row, _ -> StoredPhoto(row.getBytes("image_data")?.let { PhotoContent.stored(row.getString("media_type"), it) }) },
        group.value,
        item,
        kind?.key,
    ).singleOrNull()
}
