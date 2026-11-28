package erp.engineering

import erp.engineering.domain.Sheet
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal
import java.util.UUID

data class PublishedProduct(val productId: UUID, val code: String, val name: String, val version: Int, val outputUnitCode: String? = null)
data class PublishedPiece(val name: String, val perKit: Int, val steps: List<String>, val partId:UUID?=null)
data class PublishedRequirement(val materialId: UUID, val name: String, val unitId: UUID, val unitCode: String, val perKit: BigDecimal)
data class PublishedOutput(val materialId: UUID, val materialCode: String, val materialName: String, val unitId: UUID, val unitCode: String)
data class ProductionSheet(val product: PublishedProduct, val pieces: List<PublishedPiece>, val materials: List<PublishedRequirement>, val stageMinutes: Map<String,BigDecimal>, val output: PublishedOutput? = null)

private data class MaterialNames(val material: Item, val unit: Item, val category: Item)
private data class SavedSheet(val product: Item, val sheet: Sheet, val parts: List<Item>, val materials: List<MaterialNames>, val output: PublishedOutput? = null)

/** Lê apenas publicações imutáveis, inclusive os nomes e as unidades vigentes naquela versão. */
@Service
class ProductionCatalog(private val db: JdbcTemplate, private val json: ObjectMapper) {
    fun products(group: String): List<PublishedProduct> = db.query(
        """select p.product_id,p.version,json_unquote(json_extract(p.body,'$.product.value.code')) as code,
            json_unquote(json_extract(p.body,'$.product.value.name')) as name,json_unquote(json_extract(p.body,'$.output.unitCode')) as output_unit
            from publication p join item i on i.id=p.product_id where i.group_id=?
            order by name,code,p.product_id,p.version desc""", { row, _ ->
            PublishedProduct(row.getObject("product_id",UUID::class.java), row.getString("code"),row.getString("name"),row.getInt("version"),row.getString("output_unit"))
        }, group)

    fun sheet(group: String, product: UUID, version: Int): ProductionSheet {
        val body = db.queryForList("""select p.body from publication p join item i on i.id=p.product_id
            where i.group_id=? and p.product_id=? and p.version=?""",String::class.java,group,product,version)
            .singleOrNull() ?: throw ResponseStatusException(HttpStatus.NOT_FOUND,"Ficha publicada ausente")
        return decodeSheet(product,version,body)
    }

    /** Lê as fichas de todas as versões em uma consulta para comparar alternativas de montagem. */
    fun sheets(group:String): List<ProductionSheet> = db.query("""select p.product_id,p.version,p.body
        from publication p join item i on i.id=p.product_id where i.group_id=?
        order by i.code,p.product_id,p.version desc""", { row,_ ->
        decodeSheet(row.getObject("product_id",UUID::class.java),row.getInt("version"),row.getString("body"))
    },group)

    private fun decodeSheet(product:UUID,version:Int,body:String):ProductionSheet {
        val saved = json.readValue<SavedSheet>(body)
        val pieces = saved.sheet.pieces.zip(saved.parts) { line, part -> PublishedPiece(part.value.name,line.quantity,line.steps,line.partId) }
        val materials = saved.sheet.materials.zip(saved.materials) { line, names ->
            PublishedRequirement(line.materialId,names.material.value.name,line.unitId,names.unit.value.code,line.quantity)
        }
        val minutes = mutableMapOf<String,BigDecimal>()
        saved.sheet.pieces.forEach { piece -> piece.minutesPerKit().forEach { (step,time) -> minutes.merge(step,time,BigDecimal::add) } }
        return ProductionSheet(PublishedProduct(product,saved.product.value.code,saved.product.value.name,version,saved.output?.unitCode),pieces,materials,minutes,saved.output)
    }
}
