package erp.engineering.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.engineering.api.StockItemReference
import erp.engineering.api.StockMaterialUse
import erp.engineering.application.CatalogRepository
import erp.engineering.application.ItemPhotoRepository
import erp.engineering.application.MaterialReferenceRepository
import erp.engineering.application.PublicationAuthor
import erp.engineering.application.PublicationRecord
import erp.engineering.application.PublishedProductRow
import erp.engineering.application.SheetRepository
import erp.engineering.application.StoredPhoto
import erp.engineering.application.StoredPublication
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.stored
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.readValue
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcCatalogRepository(private val db: JdbcTemplate) : CatalogRepository {
    private val mapper = RowMapper { row, _ ->
        val kind = stored<Kind>(row.getString("kind"))
        Item(
            row.getObject("id", UUID::class.java),
            kind,
            ItemInput(
                row.getString("code"),
                row.getString("name"),
                row.getString("dimension"),
                row.getBoolean("active"),
                row.getObject("category_id", UUID::class.java),
                row.getObject("unit_id", UUID::class.java),
                kind.subproduct(row.getBoolean("is_subproduct")),
                kind.bundle(row.getBoolean("is_bundle")),
            ),
        )
    }

    override fun list(group: GroupId, kind: Kind): List<Item> =
        db.query("select * from item where group_id=? and kind=? order by code", mapper, group.value, kind.key)

    override fun find(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=?", mapper, group.value, id, kind.key).firstOrNull()

    override fun found(group: GroupId, ids: Collection<UUID>): List<Item> = ids.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            "select * from item where group_id=? and id in (${chunk.joinToString(",") {
                "?"
            }})",
            mapper,
            group.value,
            *chunk.toTypedArray(),
        )
    }

    override fun lock(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=? for update", mapper, group.value, id, kind.key).firstOrNull()

    override fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """insert into item(group_id,id,kind,code,name,dimension,active,category_id,unit_id,is_subproduct,is_bundle)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            group.value, id, kind.key, input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId,
            input.isSubproduct ?: false, input.isBundle ?: false,
        )
    }

    override fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """update item set code=?,name=?,dimension=?,active=?,category_id=?,unit_id=?,is_subproduct=coalesce(?,is_subproduct),
            is_bundle=coalesce(?,is_bundle) where group_id=? and id=? and kind=?""",
            input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId, input.isSubproduct, input.isBundle,
            group.value, id, kind.key,
        )
    }

    // A foto e o preço digitado saem junto (`on delete cascade`); estoque, compras, ordens, vendas e outros cadastros barram
    // pela chave (Dia na fábrica, A1-24).
    override fun delete(group: GroupId, id: UUID, kind: Kind): Boolean = try {
        db.update("delete from item where group_id=? and id=? and kind=?", group.value, id, kind.key)
        true
    } catch (_: DataIntegrityViolationException) {
        false
    }

    private fun uniqueCode(write: () -> Int): Boolean = try {
        write()
        true
    } catch (_: DuplicateKeyException) {
        false
    }
}
