package erp.engineering.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.engineering.api.SheetVersion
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
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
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
class JdbcSheetRepository(private val db: JdbcTemplate, private val json: ObjectMapper) : SheetRepository {
    private val ownedPublication = "from publication p join item i on i.id=p.product_id where i.group_id=?"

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
        db.update(
            "update draft set revision=?,body=?,saved_at=utc_timestamp(6) where id=?",
            draft.revision,
            json.writeValueAsString(draft.sheet),
            draft.id,
        )
    }

    override fun openDraft(product: UUID): Draft? = db.query(
        """select d.id,d.revision,d.body from draft d
           where d.product_id=? and not exists(select 1 from publication p where p.draft_id=d.id)
           order by d.saved_at desc,d.id desc limit 1""",
        { row, _ -> Draft(row.getObject("id", UUID::class.java), row.getInt("revision"), json.readValue<Sheet>(row.getString("body"))) },
        product,
    ).firstOrNull()

    override fun deleteDraft(id: UUID) {
        db.update("delete from draft where id=?", id)
    }

    override fun publishedVersion(draft: UUID): Int? =
        db.queryForList("select version from publication where draft_id=?", Int::class.java, draft).firstOrNull()

    // Uma única instrução cria a linha ou já a trava em modo exclusivo; incluir e depois `for update` pode travar em ciclo.
    override fun lockCatalog(group: GroupId) {
        db.update("insert into catalog_lock(group_id) values(?) on duplicate key update group_id=group_id", group.value)
    }

    override fun mentions(group: GroupId, item: UUID): Boolean = db.one(
        """select exists(select 1 from draft d join item i on i.id=d.product_id
                where i.group_id=? and json_search(d.body,'one',?) is not null)
            or exists(select 1 $ownedPublication and json_search(p.body,'one',?) is not null)""",
        Boolean::class.java,
        group.value,
        item.toString(),
        group.value,
        item.toString(),
    )

    override fun nextVersion(product: UUID): Int =
        db.one("select coalesce(max(version),0)+1 from publication where product_id=?", Int::class.java, product)

    /** Uma ficha sem destino de estoque não grava a chave `output`, como nas publicações já existentes. */
    override fun publish(product: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: PublicationSnapshot) {
        val body = json.valueToTree<ObjectNode>(snapshot)
        if (snapshot.output == null) body.remove("output")
        db.update(
            "insert into publication(product_id,version,draft_id,actor,body,actor_issuer,actor_snapshot) values(?,?,?,?,?,?,?)",
            product,
            version,
            draft,
            author.subject,
            json.writeValueAsString(body),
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

    private val stored = RowMapper { row, _ ->
        StoredPublication(
            row.getObject("product_id", UUID::class.java),
            row.getInt("version"),
            json.readValue<PublicationSnapshot>(row.getString("body")),
        )
    }

    override fun publications(group: GroupId, versions: Collection<SheetVersion>): List<StoredPublication> = versions
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query(
                "select p.product_id,p.version,p.body $ownedPublication and (p.product_id,p.version) in (${chunk.joinToString(",") {
                    "(?,?)"
                }})",
                stored,
                group.value,
                *chunk.flatMap { listOf<Any>(it.productId, it.version) }.toTypedArray(),
            )
        }

    override fun kitPublications(group: GroupId): List<StoredPublication> = db.query(
        """select p.product_id,p.version,p.body $ownedPublication and json_extract(p.body,'$.output.materialId') is null
            order by i.code,p.product_id,p.version desc""",
        stored,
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
