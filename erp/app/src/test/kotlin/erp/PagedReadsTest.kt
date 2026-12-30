package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.harness.QueryLog
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** As listas paginadas continuam a leitura pelo índice da ordem, sem repetir nem pular linha com data e hora iguais. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PagedReadsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val catalog: CatalogService,
    private val db: JdbcTemplate,
    private val json: ObjectMapper,
) {
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }

    private fun get(path: String): JsonNode {
        val response = mvc.get("/api/units/eduk/$path") { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /** Todas as páginas de [path], uma depois da outra: a chave de cada item. */
    private fun pages(path: String, key: String): List<String> = generateSequence(get(path)) { page ->
        page["next"].takeUnless { it.isNull }?.let { get("$path?after=${it.stringValue()}") }
    }.flatMap { page -> page["items"].toList().map { it[key].stringValue() } }.toList()

    @Test fun salesWithTheSameDateAndTimeAreReadOnceAndByTheIndex() {
        val product = catalog.save(GroupId("mundo-eduk"), Kind.PRODUCT, ItemInput(UUID.randomUUID().toString(), "Relógio"), null).id
        db.update("insert into finished_stock(plant_id,product_id,opening) values('eduk',?,0)", product)
        db.update(
            """insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_subject,actor_issuer,created_at)
            select 'eduk',uuid(),?,date_add('2026-01-01',interval seq div 90 day),'Loja',1,1,'s','i',date_add('2026-01-01',interval seq div 40 hour)
            from seq_1_to_$SALES""",
            product,
        )
        val ordered = db.queryForList(
            "select request_id from product_sale where plant_id='eduk' order by sale_date desc,created_at desc,request_id desc",
            String::class.java,
        )
        assertEquals(ordered, pages("sales", "id"))
        val (next, parameters) = QueryLog.selects.entries.single {
            "product_sale" in it.key &&
                "(sale_date,created_at,request_id)<" in it.key
        }
        val (type, index, rows) = db.query(
            "explain $next",
            { row, _ -> Triple(row.getString("type"), row.getString("key"), row.getInt("rows")) },
            *parameters.toTypedArray(),
        ).single()
        assertEquals("range" to "product_sale_page", type to index)
        // A última página parte da data dela, sem reler as mais novas.
        assertTrue(rows < SALES / 2, "leu $rows linhas de $SALES")
    }

    /** As reservas liberadas têm páginas próprias, do mesmo tamanho das do extrato. */
    @Test fun releasedReservationsAreReadPageByPage() {
        fun item(kind: Kind, unit: UUID? = null, category: UUID? = null): UUID {
            val input = ItemInput("${UUID.randomUUID()}", "Placa", "contagem", categoryId = category, unitId = unit)
            return catalog.save(GroupId("mundo-eduk"), kind, input, null).id
        }
        val unit = item(Kind.UNIT)
        val material = item(Kind.MATERIAL, unit, item(Kind.CATEGORY))
        db.update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            values('eduk',?,'P','Placa',?,'PL')""",
            material,
            unit,
        )
        // A reserva que ainda prende o material não foi liberada.
        for ((rows, relinquished) in listOf(SALES to 1, 1 to 0)) {
            db.update(
                """insert into stock_reservation(plant_id,material_id,order_id,quantity,relinquished)
                select 'eduk',?,uuid(),1,? from seq_1_to_$rows""",
                material,
                relinquished,
            )
        }
        val ordered = db.queryForList(
            "select order_id from stock_reservation where plant_id='eduk' and material_id=? and relinquished>0 order by order_id",
            String::class.java,
            material,
        )
        val path = "stock/materials/$material"
        val pages = generateSequence(get(path)) { page ->
            page["releasesNext"]?.takeUnless { it.isNull }?.let { get("$path?releasesAfter=${it.stringValue()}") }
        }.map { page -> page["releases"].toList().map { it["orderId"].stringValue() } }.toList()
        assertEquals(listOf(Page.SIZE, Page.SIZE, SALES - 2 * Page.SIZE), pages.map { it.size })
        assertEquals(ordered, pages.flatten())
    }

    private companion object {
        /** Mais que duas páginas: a segunda e a terceira partem do cursor. */
        const val SALES = 250
    }
}
