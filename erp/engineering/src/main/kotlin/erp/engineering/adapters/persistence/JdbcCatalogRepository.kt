package erp.engineering.adapters.persistence

import erp.engineering.application.CatalogRepository
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.stored
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcCatalogRepository(private val db: JdbcTemplate) : CatalogRepository {
    /** O cadastro que uma ficha copia: sem a revisão, para o corpo das versões não mudar (ADR 0043). */
    private val mapper = RowMapper { row, _ -> item(row) }

    /** O cadastro com a revisão, para quem mostra ou edita. */
    private val editable = RowMapper { row, _ -> item(row).copy(revision = row.getInt("revision")) }

    private fun item(row: ResultSet): Item {
        val kind = stored<Kind>(row.getString("kind"))
        return Item(
            row.getObject("id", UUID::class.java),
            kind,
            ItemInput(
                row.getString("code"),
                row.getString("name"),
                row.getString("dimension"),
                row.getBoolean("active"),
                row.getObject("category_id", UUID::class.java),
                row.getObject("unit_id", UUID::class.java),
                kind.intermediateProduct(row.getBoolean("is_intermediate_product")),
                kind.bundle(row.getBoolean("is_bundle")),
            ),
        )
    }

    override fun list(group: GroupId, kind: Kind): List<Item> =
        db.query("select * from item where group_id=? and kind=? order by code", editable, group.value, kind.key)

    override fun find(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=?", editable, group.value, id, kind.key).firstOrNull()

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

    override fun cited(group: GroupId, ids: Collection<UUID>): List<Item> = ids.chunked(IN_CHUNK).flatMap { chunk ->
        val marks = chunk.joinToString(",") { "?" }
        db.query(
            """select * from item where group_id=? and id in ($marks)
               union
               select category.* from item cited join item category on category.group_id=cited.group_id and category.id=cited.category_id
               where cited.group_id=? and cited.id in ($marks)""",
            mapper,
            group.value,
            *chunk.toTypedArray(),
            group.value,
            *chunk.toTypedArray(),
        )
    }

    override fun lock(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=? for update", editable, group.value, id, kind.key).firstOrNull()

    override fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """insert into item(group_id,id,kind,code,name,dimension,active,category_id,unit_id,is_intermediate_product,is_bundle)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            group.value, id, kind.key, input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId,
            input.isIntermediateProduct ?: false, input.isBundle ?: false,
        )
    }

    override fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """update item set code=?,name=?,dimension=?,active=?,category_id=?,unit_id=?,
            is_intermediate_product=coalesce(?,is_intermediate_product),is_bundle=coalesce(?,is_bundle),
            revision=revision+1 where group_id=? and id=? and kind=?""",
            input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId,
            input.isIntermediateProduct, input.isBundle, group.value, id, kind.key,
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
