package erp.engineering.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.engineering.application.CatalogRepository
import erp.engineering.application.MaterialReferenceRepository
import erp.engineering.application.PublicationRecord
import erp.engineering.application.PublishedProductRow
import erp.engineering.application.SheetRepository
import erp.engineering.application.StoredPublication
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import erp.shared.kernel.conflict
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
        Item(
            row.getObject("id", UUID::class.java),
            Kind.valueOf(row.getString("kind")),
            ItemInput(
                row.getString("code"),
                row.getString("name"),
                row.getString("dimension"),
                row.getBoolean("active"),
                row.getObject("category_id", UUID::class.java),
                row.getObject("unit_id", UUID::class.java),
            ),
        )
    }

    override fun list(group: GroupId, kind: Kind): List<Item> =
        db.query("select * from item where group_id=? and kind=? order by code", mapper, group.value, kind.name)

    override fun find(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=?", mapper, group.value, id, kind.name).firstOrNull()

    override fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            "insert into item(group_id,id,kind,code,name,dimension,active,category_id,unit_id) values(?,?,?,?,?,?,?,?,?)",
            group.value, id, kind.name, input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId,
        )
    }

    override fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            "update item set code=?,name=?,dimension=?,active=?,category_id=?,unit_id=? where group_id=? and id=? and kind=?",
            input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId, group.value, id, kind.name,
        )
    }

    private fun uniqueCode(write: () -> Int) {
        try {
            write()
        } catch (_: DuplicateKeyException) {
            conflict("Código já cadastrado")
        }
    }
}

@Repository
class JdbcSheetRepository(private val db: JdbcTemplate, private val json: ObjectMapper) : SheetRepository {
    private val ownedPublication = "from publication p join item i on i.id=p.product_id where i.group_id=?"

    /** Uma ficha sem destino de estoque não grava a chave `output`, como nas publicações já existentes. */
    private fun body(snapshot: PublicationSnapshot): String {
        val tree = json.valueToTree<ObjectNode>(snapshot)
        if (snapshot.output == null) tree.remove("output")
        return json.writeValueAsString(tree)
    }

    override fun insertDraft(draft: Draft, product: UUID) {
        db.update(
            "insert into draft(id,product_id,revision,body) values(?,?,?,?)",
            draft.id,
            product,
            draft.revision,
            json.writeValueAsString(draft.sheet),
        )
    }

    override fun lockDraft(product: UUID, id: UUID): Draft? = db.query(
        "select * from draft where product_id=? and id=? for update",
        { row, _ -> Draft(id, row.getInt("revision"), json.readValue<Sheet>(row.getString("body"))) },
        product,
        id,
    ).firstOrNull()

    override fun updateDraft(draft: Draft) {
        db.update("update draft set revision=?,body=? where id=?", draft.revision, json.writeValueAsString(draft.sheet), draft.id)
    }

    override fun publishedVersion(draft: UUID): Int? =
        db.queryForList("select version from publication where draft_id=?", Int::class.java, draft).firstOrNull()

    override fun lockProduct(product: UUID) {
        db.queryForObject("select id from item where id=? for update", UUID::class.java, product)
    }

    override fun nextVersion(product: UUID): Int =
        checkNotNull(db.queryForObject("select coalesce(max(version),0)+1 from publication where product_id=?", Int::class.java, product))

    override fun publish(product: UUID, version: Int, draft: UUID, actor: String, snapshot: PublicationSnapshot) {
        db.update(
            "insert into publication(product_id,version,draft_id,actor,body) values(?,?,?,?,?)",
            product,
            version,
            draft,
            actor,
            body(snapshot),
        )
    }

    override fun versions(group: GroupId, product: UUID): List<Int> = db.query(
        "select version from publication where product_id in (select id from item where group_id=? and id=?) order by version",
        { row, _ -> row.getInt(1) },
        group.value,
        product,
    )

    override fun publication(group: GroupId, product: UUID, version: Int): PublicationRecord? = db.query(
        "select p.body,p.version,p.published_at,p.actor $ownedPublication and p.product_id=? and p.version=?",
        { row, _ ->
            PublicationRecord(
                json.readValue<PublicationSnapshot>(row.getString("body")),
                row.getInt("version"),
                row.getObject("published_at", LocalDateTime::class.java),
                row.getString("actor"),
            )
        },
        group.value,
        product,
        version,
    ).firstOrNull()

    override fun publications(group: GroupId): List<StoredPublication> = db.query(
        "select p.product_id,p.version,p.body $ownedPublication order by i.code,p.product_id,p.version desc",
        { row, _ ->
            StoredPublication(
                row.getObject("product_id", UUID::class.java),
                row.getInt("version"),
                json.readValue<PublicationSnapshot>(row.getString("body")),
            )
        },
        group.value,
    )

    override fun publishedProducts(group: GroupId): List<PublishedProductRow> = db.query(
        """select p.product_id,p.version,json_unquote(json_extract(p.body,'$.product.value.code')) as code,
            json_unquote(json_extract(p.body,'$.product.value.name')) as name,
            json_unquote(json_extract(p.body,'$.output.unitCode')) as output_unit
            $ownedPublication order by name,code,p.product_id,p.version desc""",
        { row, _ ->
            PublishedProductRow(
                row.getObject("product_id", UUID::class.java),
                row.getInt("version"),
                row.getString("code"),
                row.getString("name"),
                row.getString("output_unit"),
            )
        },
        group.value,
    )
}

@Repository
class JdbcMaterialReferenceRepository(private val db: JdbcTemplate) : MaterialReferenceRepository {
    private val activeMaterials = """select m.id, m.code, m.name, u.id as unit_id, u.code as unit_code from item m
        join item u on u.group_id=m.group_id and u.id=m.unit_id and u.kind='unit'
        where m.group_id=? and m.kind='material' and m.active and u.active"""

    private val reference = RowMapper { row, _ ->
        MaterialReference(
            row.getObject("id", UUID::class.java),
            row.getString("code"),
            row.getString("name"),
            row.getObject("unit_id", UUID::class.java),
            row.getString("unit_code"),
        )
    }

    override fun active(group: GroupId): List<MaterialReference> = db.query(activeMaterials, reference, group.value)

    override fun active(group: GroupId, id: UUID): MaterialReference? =
        db.query("$activeMaterials and m.id=?", reference, group.value, id).singleOrNull()

    override fun lockActive(group: GroupId, id: UUID): MaterialReference? =
        db.query("$activeMaterials and m.id=? lock in share mode", reference, group.value, id).singleOrNull()
}
