package erp.engineering

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Service
import java.util.UUID

data class MaterialReference(val id: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String)
data class StockItemReference(val id: UUID, val code: String, val name: String)
data class StockMaterialUse(val input: StockItemReference, val parent: StockItemReference, val output: StockItemReference?)

/** Materiais disponíveis para novas movimentações do grupo, na unidade de medida de referência. */
@Service
class StockCatalog(private val db: JdbcTemplate) {
    private val activeMaterials = """
        select m.id, m.code, m.name, u.id as unit_id, u.code as unit_code from item m
        join item u on u.group_id=m.group_id and u.id=m.unit_id and u.kind='unit'
        where m.group_id=? and m.kind='material' and m.active and u.active
    """
    private val reference = RowMapper { row, _ ->
        MaterialReference(row.getObject("id", UUID::class.java), row.getString("code"), row.getString("name"),
            row.getObject("unit_id", UUID::class.java), row.getString("unit_code"))
    }

    fun list(group: String): List<MaterialReference> = db.query(activeMaterials, reference, group)

    fun find(group: String, id: UUID): MaterialReference? =
        db.query("$activeMaterials and m.id=?", reference, group, id).singleOrNull()

    /** Na transação de recebimento, conserva a unidade e o estado do cadastro até o commit. */
    fun lockForReceipt(group: String, id: UUID): MaterialReference? =
        db.query("$activeMaterials and m.id=? lock in share mode", reference, group, id).singleOrNull()

    /** Uma saída publicada continua sendo subproduto mesmo se a ficha produtora mudar de destino. */
    fun subproducts(group: String): Set<UUID> = db.query(
        """select cast(i.id as char) from item i where i.group_id=? and i.kind='material' and i.is_subproduct
           union
           select json_value(p.body,'$.output.materialId') from publication p join item i on i.id=p.product_id
           where i.group_id=? and json_value(p.body,'$.output.materialId') is not null""",
        { row, _ -> UUID.fromString(row.getString(1)) }, group, group
    ).toSet()

    private val latestPublication = """p.version=(select max(v.version) from publication v where v.product_id=i.id)"""

    /** Cada linha identifica um insumo distinto da ficha vigente e a saída intermediária, quando existe.
     * O detalhe de um acabado histórico também pode consultar a ficha de seu próprio cadastro inativo. */
    fun materialUses(group: String, product: UUID? = null): List<StockMaterialUse> = db.query(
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
                row.getObject("output_id", UUID::class.java)?.let { StockItemReference(it, row.getString("output_code"), row.getString("output_name")) }
            )
        }, group, product, product
    )

    /** Um produto ativo pode abrir estoque de kits sem ficha. A conta local conserva o histórico
     * de acabados quando o produto é desativado ou a ficha passa a produzir um intermediário. */
    fun finishedProducts(group: String, accounts: Set<UUID>, product: UUID?): List<StockItemReference> = db.query(
        """select i.id,i.code,i.name,(i.active and json_value(p.body,'$.output.materialId') is null) as eligible
           from item i left join publication p on p.product_id=i.id and $latestPublication
           where i.group_id=? and i.kind='product' and (? is null or i.id=?) order by i.code,i.id""",
        { row, _ ->
            val id = row.getObject("id", UUID::class.java)
            if (row.getBoolean("eligible") || id in accounts)
                StockItemReference(id, row.getString("code"), row.getString("name"))
            else null
        }, group, product, product
    ).filterNotNull()
}
