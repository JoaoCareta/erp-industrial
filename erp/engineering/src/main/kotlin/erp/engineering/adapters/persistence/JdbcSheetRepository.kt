package erp.engineering.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.engineering.api.StockMaterialUse
import erp.engineering.application.CatalogRepository
import erp.engineering.application.ItemPhotoRepository
import erp.engineering.application.MaterialReferenceRepository
import erp.engineering.application.OpenDraft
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
import java.sql.ResultSet
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcSheetRepository(private val db: JdbcTemplate, private val json: ObjectMapper) : SheetRepository {
    /** Só as publicações de ficha de produto; a do subproduto mora na mesma tabela (composição, 2.2). */
    private val productPublication = "from publication p $OWNED and i.kind='product'"

    /** As que a Engenharia oferece, sem as excluídas (ADR 0020); a leitura por número usa a tabela inteira, pelas OS. */
    private val currentProduct = "from current_publication p $OWNED and i.kind='product'"

    override fun insertDraft(draft: Draft, product: UUID) {
        db.update(SheetTables.INSERT_DRAFT, draft.id, product, draft.revision, json.writeValueAsString(draft.sheet))
    }

    private val draftRow = RowMapper { row, _ ->
        Draft(row.getObject("id", UUID::class.java), row.getInt("revision"), json.readValue<Sheet>(row.getString("body")))
    }

    override fun draft(product: UUID, id: UUID, lock: Boolean): Draft? =
        db.query(if (lock) SheetTables.LOCK_DRAFT else SheetTables.FIND_DRAFT, draftRow, product, id).firstOrNull()

    override fun updateDraft(draft: Draft) {
        db.update(SheetTables.UPDATE_DRAFT, draft.revision, json.writeValueAsString(draft.sheet), draft.id)
    }

    override fun openDraft(product: UUID): OpenDraft<Draft> = SheetTables.openDraft(db, product, draftRow)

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
                where i.group_id=? and i.id<>? and json_search(d.body,'one',?) is not null)
            or exists(select 1 from publication p $OWNED and i.id<>? and json_search(p.body,'one',?) is not null)""",
        Boolean::class.java,
        group.value,
        item,
        item.toString(),
        group.value,
        item,
        item.toString(),
    )

    override fun nextVersion(product: UUID): Int = db.one(
        """select greatest(coalesce((select max(version) from publication where product_id=?),0),
            coalesce((select max(version) from removed_publication where product_id=?),0))+1""",
        Int::class.java,
        product,
        product,
    )

    /**
     * Uma ficha sem destino de estoque não grava a chave `output`, e a do formato antigo, sem peça pela ficha dela, não grava
     * `partSheets`, como nas publicações já existentes.
     */
    override fun publish(product: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: PublicationSnapshot) {
        val body = json.valueToTree<ObjectNode>(snapshot)
        if (snapshot.output == null) body.remove("output")
        if (snapshot.partSheets.isEmpty()) body.remove("partSheets")
        SheetTables.publish(db, product, version, draft, author, json.writeValueAsString(body))
    }

    override fun versions(group: GroupId, product: UUID): List<Int> = db.query(
        "select p.version $currentProduct and p.product_id=? order by p.version",
        { row, _ -> row.getInt(1) },
        group.value,
        product,
    )

    override fun publication(group: GroupId, product: UUID, version: Int): PublicationRecord<PublicationSnapshot>? = db.query(
        "select ${SheetTables.RECORD} $productPublication and p.product_id=? and p.version=?",
        { row, _ -> SheetTables.record(row) { json.readValue<PublicationSnapshot>(it) } },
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

    override fun publications(group: GroupId, versions: Collection<SheetVersion>): List<StoredPublication<PublicationSnapshot>> = versions
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query(
                "select p.product_id,p.version,p.body $productPublication and (p.product_id,p.version) in (${chunk.joinToString(",") {
                    "(?,?)"
                }})",
                stored,
                group.value,
                *chunk.flatMap { listOf<Any>(it.productId, it.version) }.toTypedArray(),
            )
        }

    override fun kitPublications(group: GroupId): List<StoredPublication<PublicationSnapshot>> = db.query(
        """select p.product_id,p.version,p.body $currentProduct and json_extract(p.body,'$.output.materialId') is null
            order by i.code,p.product_id,p.version desc""",
        stored,
        group.value,
    )

    override fun latest(group: GroupId, products: Collection<UUID>): List<StoredPublication<PublicationSnapshot>> = products
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query(
                """select p.product_id,p.version,p.body $currentProduct and p.product_id in (${chunk.joinToString(",") { "?" }})
                    and p.version=(select max(v.version) from current_publication v where v.product_id=p.product_id)""",
                stored,
                group.value,
                *chunk.toTypedArray(),
            )
        }

    override fun publishedProducts(group: GroupId): List<PublishedProductRow> = db.query(
        """select p.product_id,p.version,json_unquote(json_extract(p.body,'$.product.value.code')) as code,
            json_unquote(json_extract(p.body,'$.product.value.name')) as name,
            json_unquote(json_extract(p.body,'$.output.unitCode')) as output_unit
            $currentProduct order by name,code,p.product_id,p.version desc""",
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

/** O dono da publicação `p`, no grupo. */
private const val OWNED = "join item i on i.id=p.product_id where i.group_id=?"

/** O rascunho e a publicação das fichas do produto e do subproduto: as mesmas instruções, com o corpo já serializado. */
internal object SheetTables {
    const val INSERT_DRAFT = "insert into draft(id,product_id,revision,body) values(?,?,?,?)"
    const val FIND_DRAFT = "select id,revision,body from draft where product_id=? and id=?"
    const val LOCK_DRAFT = "$FIND_DRAFT for update"
    const val UPDATE_DRAFT = "update draft set revision=?,body=?,saved_at=utc_timestamp(6) where id=?"

    /** O rascunho ainda não publicado gravado por último no cadastro. */
    private const val OPEN_DRAFT = """select d.id,d.revision,d.body,d.saved_at from draft d
           where d.product_id=? and not exists(select 1 from publication p where p.draft_id=d.id)
           order by d.saved_at desc,d.id desc limit 1"""

    fun <D : Any> openDraft(db: JdbcTemplate, owner: UUID, draft: RowMapper<D>): OpenDraft<D> = db.query(
        OPEN_DRAFT,
        { row, index ->
            OpenDraft(draft.mapRow(row, index), row.getObject("saved_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC))
        },
        owner,
    ).firstOrNull() ?: OpenDraft()

    /** As colunas de [record], da publicação `p`. */
    const val RECORD = "p.body,p.version,p.published_at,p.actor,p.actor_issuer,p.actor_snapshot"

    fun publish(db: JdbcTemplate, owner: UUID, version: Int, draft: UUID, author: PublicationAuthor, body: String) {
        db.update(
            "insert into publication(product_id,version,draft_id,actor,body,actor_issuer,actor_snapshot) values(?,?,?,?,?,?,?)",
            owner,
            version,
            draft,
            author.subject,
            body,
            author.issuer,
            author.snapshot,
        )
    }

    fun <S> record(row: ResultSet, snapshot: (String) -> S) = PublicationRecord(
        snapshot(row.getString("body")),
        row.getString("body"),
        row.getInt("version"),
        row.getObject("published_at", LocalDateTime::class.java),
        PublicationAuthor(row.getString("actor"), row.getString("actor_issuer"), row.getString("actor_snapshot")),
    )
}
