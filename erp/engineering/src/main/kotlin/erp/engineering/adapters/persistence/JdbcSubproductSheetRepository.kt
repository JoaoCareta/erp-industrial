package erp.engineering.adapters.persistence

import erp.engineering.application.PublicationAuthor
import erp.engineering.application.PublicationRecord
import erp.engineering.application.StoredPublication
import erp.engineering.application.SubproductSheetRepository
import erp.engineering.domain.SubproductDraft
import erp.engineering.domain.SubproductSheet
import erp.engineering.domain.SubproductSnapshot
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
 * Ficha do subproduto nas tabelas da ficha do produto. O corpo gravado leva `kind = "subproduct"`, que as classes do
 * domínio não declaram; o corpo sem `kind` é de ficha de produto, como todos os gravados antes da composição.
 */
@Repository
class JdbcSubproductSheetRepository(private val db: JdbcTemplate, private val json: ObjectMapper) : SubproductSheetRepository {
    private val sheets = json.readerFor(SubproductSheet::class.java).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
    private val snapshots = json.readerFor(SubproductSnapshot::class.java).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
    private val owned = "from publication p join item i on i.id=p.product_id where i.group_id=? and i.kind='material'"

    private fun body(value: Any): String = json.writeValueAsString(json.valueToTree<ObjectNode>(value).put("kind", "subproduct"))

    private val draftRow = RowMapper { row, _ ->
        SubproductDraft(row.getObject("id", UUID::class.java), row.getInt("revision"), sheets.readValue(row.getString("body")))
    }

    override fun insertDraft(draft: SubproductDraft, subproduct: UUID) {
        db.update(SheetTables.INSERT_DRAFT, draft.id, subproduct, draft.revision, body(draft.sheet))
    }

    override fun lockDraft(subproduct: UUID, id: UUID): SubproductDraft? =
        db.query(SheetTables.LOCK_DRAFT, draftRow, subproduct, id).firstOrNull()

    override fun draft(subproduct: UUID, id: UUID): SubproductDraft? =
        db.query(SheetTables.FIND_DRAFT, draftRow, subproduct, id).firstOrNull()

    override fun updateDraft(draft: SubproductDraft) {
        db.update(SheetTables.UPDATE_DRAFT, draft.revision, body(draft.sheet), draft.id)
    }

    override fun openDraft(subproduct: UUID): SubproductDraft? = db.query(SheetTables.OPEN_DRAFT, draftRow, subproduct).firstOrNull()

    override fun publish(subproduct: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: SubproductSnapshot) =
        SheetTables.publish(db, subproduct, version, draft, author, body(snapshot))

    override fun versions(group: GroupId, subproduct: UUID): List<Int> =
        db.query("select p.version $owned and p.product_id=? order by p.version", { row, _ -> row.getInt(1) }, group.value, subproduct)

    override fun publication(group: GroupId, subproduct: UUID, version: Int): PublicationRecord<SubproductSnapshot>? = db.query(
        "select ${SheetTables.RECORD} $owned and p.product_id=? and p.version=?",
        { row, _ -> SheetTables.record(row) { snapshots.readValue<SubproductSnapshot>(it) } },
        group.value,
        subproduct,
        version,
    ).firstOrNull()

    override fun latest(group: GroupId, subproducts: Collection<UUID>): List<StoredPublication<SubproductSnapshot>> = subproducts
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            db.query(
                """select p.product_id,p.version,p.body $owned and p.product_id in (${chunk.joinToString(",") { "?" }})
                   and p.version=(select max(v.version) from publication v where v.product_id=p.product_id)""",
                { row, _ ->
                    StoredPublication(
                        row.getObject("product_id", UUID::class.java),
                        row.getInt("version"),
                        snapshots.readValue<SubproductSnapshot>(row.getString("body")),
                    )
                },
                group.value,
                *chunk.toTypedArray(),
            )
        }
}
