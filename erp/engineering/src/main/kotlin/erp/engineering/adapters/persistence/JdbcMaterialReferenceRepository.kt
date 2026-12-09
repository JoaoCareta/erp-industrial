package erp.engineering.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.engineering.api.SheetKind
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
import erp.shared.kernel.stored
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.readValue
import java.time.LocalDateTime
import java.util.UUID

/** Um UUID em texto, como a coluna `char(36)` dos ids. */
internal const val UUID_TEXT = 36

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

    override fun named(group: GroupId, names: Collection<String>): List<MaterialReference> = names.chunked(IN_CHUNK).flatMap { chunk ->
        // A coluna é binária: os dois lados passam por `lower` para não perder o nome que só muda a caixa.
        db.query(
            "$activeMaterials and lower(m.name) in (${chunk.joinToString(",") {
                "lower(?)"
            }})",
            reference,
            group.value,
            *chunk.toTypedArray(),
        )
    }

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

    /** Só a ficha do subproduto tem um material como dono; a do produto, que também lista materiais, fica de fora. */
    override fun inSubproductSheet(group: GroupId, material: UUID): Boolean = db.one(
        """select exists(select 1 from item i join publication p on p.product_id=i.id and $latestPublication
           cross join json_table(p.body, '$.sheet.materials[*]' columns(material_id char($UUID_TEXT) path '$.materialId')) used
           where i.group_id=? and i.kind='material' and used.material_id=?)""",
        Boolean::class.java,
        group.value,
        material.toString(),
    )

    /**
     * O detalhe de um acabado histórico também pode consultar a ficha de seu próprio cadastro inativo. A ficha do produto e a
     * do subproduto listam `sheet.materials`; a da peça, `sheet.inputs`; a versão do produto pelas fichas das peças leva os
     * insumos delas congelados em `partSheets`, e as etapas das peças e do roteiro do produto, os parâmetros de material.
     * A saída do subproduto é ele mesmo; a peça não tem saída (composição, 4.9).
     */
    override fun materialUses(group: GroupId, product: UUID?): List<StockMaterialUse> = db.query(
        """select distinct m.id as input_id,m.code as input_code,m.name as input_name,i.id,i.code,i.name,
                  if(i.kind='material','subproduct',i.kind) as sheet_kind,
                  output_item.id as output_id,output_item.code as output_code,output_item.name as output_name
           from item i join publication p on p.product_id=i.id and $latestPublication
           cross join json_table(p.body, '$' columns(
               nested path '$.sheet.materials[*]' columns(listed char($UUID_TEXT) path '$.materialId'),
               nested path '$.sheet.inputs[*]' columns(input char($UUID_TEXT) path '$.materialId'),
               nested path '$.partSheets[*].snapshot.sheet.inputs[*]' columns(frozen char($UUID_TEXT) path '$.materialId'),
               nested path '$.sheet.pieces[*].steps[*].parameters[*]' columns(piece_step char($UUID_TEXT) path '$.materialId'),
               nested path '$.sheet.productSteps[*].parameters[*]' columns(product_step char($UUID_TEXT) path '$.materialId'))) used
           join item m on m.id=coalesce(used.listed,used.input,used.frozen,used.piece_step,used.product_step) and m.group_id=i.group_id and m.kind='material'
           left join item output_item on output_item.group_id=i.group_id and output_item.kind='material'
               and output_item.id=if(i.kind='material',i.id,json_value(p.body,'$.output.materialId'))
           where i.group_id=? and (i.kind in ('product','part') or (i.kind='material' and i.is_subproduct))
               and ((? is null and i.active) or i.id=?)
           order by field(i.kind,'material','part','product'),i.code,i.id,m.code,m.id""",
        { row, _ ->
            StockMaterialUse(
                StockItemReference(row.getObject("input_id", UUID::class.java), row.getString("input_code"), row.getString("input_name")),
                StockItemReference(row.getObject("id", UUID::class.java), row.getString("code"), row.getString("name")),
                row.getObject("output_id", UUID::class.java)?.let {
                    StockItemReference(it, row.getString("output_code"), row.getString("output_name"))
                },
                stored<SheetKind>(row.getString("sheet_kind")),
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

    override fun partCandidates(group: GroupId): List<Pair<StockItemReference, Boolean>> = db.query(
        "select id,code,name,active from item where group_id=? and kind='part' order by code,id",
        { row, _ ->
            StockItemReference(row.getObject("id", UUID::class.java), row.getString("code"), row.getString("name")) to
                row.getBoolean("active")
        },
        group.value,
    )
}
