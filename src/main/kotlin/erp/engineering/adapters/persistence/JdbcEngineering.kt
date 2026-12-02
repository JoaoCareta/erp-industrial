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
                if (row.getString("kind") == Kind.material.name) row.getBoolean("is_subproduct") else null,
            ),
        )
    }

    override fun list(group: GroupId, kind: Kind): List<Item> =
        db.query("select * from item where group_id=? and kind=? order by code", mapper, group.value, kind.name)

    override fun find(group: GroupId, id: UUID, kind: Kind): Item? =
        db.query("select * from item where group_id=? and id=? and kind=?", mapper, group.value, id, kind.name).firstOrNull()

    override fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """insert into item(group_id,id,kind,code,name,dimension,active,category_id,unit_id,is_subproduct)
            values(?,?,?,?,?,?,?,?,?,?)""",
            group.value, id, kind.name, input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId,
            input.isSubproduct ?: false,
        )
    }

    override fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput) = uniqueCode {
        db.update(
            """update item set code=?,name=?,dimension=?,active=?,category_id=?,unit_id=?,is_subproduct=coalesce(?,is_subproduct)
            where group_id=? and id=? and kind=?""",
            input.code, input.name, input.dimension, input.active, input.categoryId, input.unitId, input.isSubproduct,
            group.value, id, kind.name,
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

    override fun publish(product: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: PublicationSnapshot) {
        db.update(
            "insert into publication(product_id,version,draft_id,actor,body,actor_issuer,actor_snapshot) values(?,?,?,?,?,?,?)",
            product,
            version,
            draft,
            author.subject,
            body(snapshot),
            author.issuer,
            author.snapshot,
        )
    }

    override fun versions(group: GroupId, product: UUID): List<Int> = db.query(
        "select version from publication where product_id in (select id from item where group_id=? and id=?) order by version",
        { row, _ -> row.getInt(1) },
        group.value,
        product,
    )

    override fun publication(group: GroupId, product: UUID, version: Int): PublicationRecord? = db.query(
        """select p.body,p.version,p.published_at,p.actor,p.actor_issuer,p.actor_snapshot
            $ownedPublication and p.product_id=? and p.version=?""",
        { row, _ ->
            PublicationRecord(
                json.readValue<PublicationSnapshot>(row.getString("body")),
                row.getString("body"),
                row.getInt("version"),
                row.getObject("published_at", LocalDateTime::class.java),
                PublicationAuthor(row.getString("actor"), row.getString("actor_issuer"), row.getString("actor_snapshot")),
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

    override fun subproducts(group: GroupId): Set<UUID> = db.query(
        """select cast(i.id as char) from item i where i.group_id=? and i.kind='material' and i.is_subproduct
           union
           select json_value(p.body,'$.output.materialId') from publication p join item i on i.id=p.product_id
           where i.group_id=? and json_value(p.body,'$.output.materialId') is not null""",
        { row, _ -> UUID.fromString(row.getString(1)) },
        group.value,
        group.value,
    ).toSet()

    private val latestPublication = "p.version=(select max(v.version) from publication v where v.product_id=i.id)"

    /** O detalhe de um acabado histórico também pode consultar a ficha de seu próprio cadastro inativo. */
    override fun materialUses(group: GroupId, product: UUID?): List<StockMaterialUse> = db.query(
        """select distinct m.id as input_id,m.code as input_code,m.name as input_name,i.id,i.code,i.name,
                  output_item.id as output_id,output_item.code as output_code,output_item.name as output_name
           from item i join publication p on p.product_id=i.id and $latestPublication
           cross join json_table(p.body, '$.sheet.materials[*]' columns(material_id char(36) path '$.materialId')) used
           join item m on m.id=used.material_id and m.group_id=i.group_id and m.kind='material'
           left join item output_item on output_item.id=json_value(p.body,'$.output.materialId')
               and output_item.group_id=i.group_id and output_item.kind='material'
           where i.group_id=? and i.kind='product' and ((? is null and i.active) or i.id=?)
           order by i.code,i.id,m.code,m.id""",
        { row, _ ->
            StockMaterialUse(
                StockItemReference(row.getObject("input_id", UUID::class.java), row.getString("input_code"), row.getString("input_name")),
                StockItemReference(row.getObject("id", UUID::class.java), row.getString("code"), row.getString("name")),
                row.getObject("output_id", UUID::class.java)?.let {
                    StockItemReference(it, row.getString("output_code"), row.getString("output_name"))
                },
            )
        },
        group.value,
        product,
        product,
    )

    override fun finishedCandidates(group: GroupId, product: UUID?): List<Pair<StockItemReference, Boolean>> = db.query(
        """select i.id,i.code,i.name,(i.active and json_value(p.body,'$.output.materialId') is null) as eligible
           from item i left join publication p on p.product_id=i.id and $latestPublication
           where i.group_id=? and i.kind='product' and (? is null or i.id=?) order by i.code,i.id""",
        { row, _ ->
            StockItemReference(row.getObject("id", UUID::class.java), row.getString("code"), row.getString("name")) to
                row.getBoolean("eligible")
        },
        group.value,
        product,
        product,
    )
}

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
        kind?.name,
    ).singleOrNull()
}
