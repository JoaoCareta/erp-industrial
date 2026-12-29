package erp.engineering.adapters.persistence

import erp.engineering.adapters.FORMER_INTERMEDIATE_PRODUCT
import erp.engineering.adapters.INTERMEDIATE_PRODUCT
import erp.engineering.api.SheetVersion
import erp.engineering.application.IntermediateProductSheetRepository
import erp.engineering.application.ItemSheetRepository
import erp.engineering.application.OpenDraft
import erp.engineering.application.PublicationAuthor
import erp.engineering.application.PublicationRecord
import erp.engineering.application.PublishedProductRow
import erp.engineering.application.StoredPublication
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.ItemDraft
import erp.engineering.domain.Kind
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartSnapshot
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

/**
 * Ficha de um cadastro que não é produto nas tabelas da ficha do produto. O corpo gravado leva `kind` ([kind]), que as
 * classes do domínio não declaram; o corpo sem `kind` é de ficha de produto, como todos os gravados antes da composição. As
 * leituras da publicação ficam nos cadastros do tipo [ownerKind] que atendem hoje a [owner], condição sobre `i`.
 */
open class JdbcItemSheetRepository<S : Any, P : Any>(
    protected val db: JdbcTemplate,
    private val json: ObjectMapper,
    sheet: Class<S>,
    snapshot: Class<P>,
    private val kind: String,
    ownerKind: Kind,
    owner: String = "",
) : ItemSheetRepository<S, P> {
    private val sheets = json.readerFor(sheet).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
    private val snapshots = json.readerFor(snapshot).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
    private val ofKind = "p join item i on i.id=p.product_id where i.group_id=? and i.kind='${ownerKind.key}'$owner"
    private val owned = "from publication $ofKind"

    /** As que a Engenharia oferece, sem as excluídas (ADR 0020). */
    private val current = "from current_publication $ofKind"

    private fun body(value: Any): String = json.writeValueAsString(json.valueToTree<ObjectNode>(value).put("kind", kind))

    private val draftRow = RowMapper { row, _ ->
        ItemDraft(row.getObject("id", UUID::class.java), row.getInt("revision"), sheets.readValue<S>(row.getString("body")))
    }

    override fun insertDraft(draft: ItemDraft<S>, owner: UUID) {
        db.update(SheetTables.INSERT_DRAFT, draft.id, owner, draft.revision, body(draft.sheet))
    }

    override fun lockDraft(owner: UUID, id: UUID): ItemDraft<S>? = db.query(SheetTables.LOCK_DRAFT, draftRow, owner, id).firstOrNull()

    override fun draft(owner: UUID, id: UUID): ItemDraft<S>? = db.query(SheetTables.FIND_DRAFT, draftRow, owner, id).firstOrNull()

    override fun updateDraft(draft: ItemDraft<S>) {
        db.update(SheetTables.UPDATE_DRAFT, draft.revision, body(draft.sheet), draft.id)
    }

    override fun openDraft(owner: UUID): OpenDraft<ItemDraft<S>> = SheetTables.openDraft(db, owner, draftRow)

    override fun publish(owner: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: P) =
        SheetTables.publish(db, owner, version, draft, author, body(snapshot))

    override fun versions(group: GroupId, owner: UUID): List<Int> = db.query(
        "select p.version $current and p.product_id=? order by p.version",
        { row, _ -> row.getInt(1) },
        group.value,
        owner,
    )

    override fun publications(group: GroupId, versions: Collection<SheetVersion>): List<StoredPublication<P>> =
        versions.chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                "select p.product_id,p.version,p.body $owned and (p.product_id,p.version) in (${chunk.joinToString(",") { "(?,?)" }})",
                storedRow,
                group.value,
                *chunk.flatMap { listOf<Any>(it.productId, it.version) }.toTypedArray(),
            )
        }

    override fun publication(group: GroupId, owner: UUID, version: Int): PublicationRecord<P>? = db.query(
        "select ${SheetTables.RECORD} $owned and p.product_id=? and p.version=?",
        { row, _ -> SheetTables.record(row) { snapshots.readValue<P>(it) } },
        group.value,
        owner,
        version,
    ).firstOrNull()

    protected val storedRow = RowMapper { row, _ ->
        StoredPublication(
            row.getObject("product_id", UUID::class.java),
            row.getInt("version"),
            snapshots.readValue<P>(row.getString("body")),
        )
    }

    protected val latest = "select p.product_id,p.version,p.body $current " +
        "and p.version=(select max(v.version) from current_publication v where v.product_id=p.product_id)"

    override fun latest(group: GroupId, owners: Collection<UUID>): List<StoredPublication<P>> = owners
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query("$latest and p.product_id in (${chunk.joinToString(",") { "?" }})", storedRow, group.value, *chunk.toTypedArray())
        }

    override fun latest(group: GroupId): List<StoredPublication<P>> = db.query(latest, storedRow, group.value)
}

/**
 * Ficha do produto intermediário: `body.kind = "intermediateProduct"`, no material classificado como produto intermediário agora. O que voltou a matéria-prima
 * guarda a ficha, que não vale (nem custo calculado nem a marca de calculado em Compras) até ele voltar a produto intermediário (lacuna
 * inversa, Fase 4).
 */
@Repository
class JdbcIntermediateProductSheetRepository(db: JdbcTemplate, json: ObjectMapper) :
    JdbcItemSheetRepository<IntermediateProductSheet, IntermediateProductSnapshot>(
        db,
        json,
        IntermediateProductSheet::class.java,
        IntermediateProductSnapshot::class.java,
        INTERMEDIATE_PRODUCT,
        Kind.MATERIAL,
        " and i.is_intermediate_product",
    ),
    IntermediateProductSheetRepository {
    override fun publishedIntermediateProducts(group: GroupId): List<PublishedProductRow> = db.query(
        """select p.product_id,p.version,coalesce(json_value(p.body,'$.$INTERMEDIATE_PRODUCT.value.code'),
                json_value(p.body,'$.$FORMER_INTERMEDIATE_PRODUCT.value.code')) as code,
            coalesce(json_value(p.body,'$.$INTERMEDIATE_PRODUCT.value.name'),
                json_value(p.body,'$.$FORMER_INTERMEDIATE_PRODUCT.value.name')) as name,u.code as unit_code
            from current_publication p join item i on i.id=p.product_id join item u on u.id=i.unit_id
            where i.group_id=? and i.kind='material' and i.is_intermediate_product order by name,code,p.product_id,p.version desc""",
        { row, _ ->
            PublishedProductRow(
                row.getObject("product_id", UUID::class.java),
                row.getInt("version"),
                row.getString("code"),
                row.getString("name"),
                row.getString("unit_code"),
            )
        },
        group.value,
    )

    /**
     * Os níveis vêm numa leitura só, recursiva: a ficha vigente de cada produto intermediário alcançado diz os próximos. O `union` sem
     * repetição termina a leitura e traz cada produto intermediário uma vez.
     */
    override fun nested(group: GroupId, owners: Collection<UUID>): List<StoredPublication<IntermediateProductSnapshot>> = owners
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query(
                """with recursive reached(id) as (
                    select i.id from item i where i.group_id=? and i.id in (${chunk.joinToString(",") { "?" }})
                    union
                    select m.id from reached r join item i on i.id=r.id and i.kind='material' and i.is_intermediate_product
                        join current_publication p on p.product_id=i.id
                            and p.version=(select max(v.version) from current_publication v where v.product_id=p.product_id)
                        cross join json_table(p.body, '$.sheet.materials[*]' columns(material char($UUID_TEXT) path '$.materialId')) used
                        join item m on m.id=used.material and m.group_id=i.group_id)
                $latest and p.product_id in (select id from reached)""",
                storedRow,
                group.value,
                *chunk.toTypedArray(),
                group.value,
            )
        }.distinctBy { it.product }
}

/** Ficha da peça: `body.kind = "part"`, no cadastro de peça. */
@Repository
class JdbcPartSheetRepository(db: JdbcTemplate, json: ObjectMapper) :
    JdbcItemSheetRepository<PartSheet, PartSnapshot>(db, json, PartSheet::class.java, PartSnapshot::class.java, "part", Kind.PART)
