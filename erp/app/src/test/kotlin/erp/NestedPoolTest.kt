package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * ADR 0031: a transação de dentro (a auditoria da negativa e a reserva automática depois do commit) usa um pool próprio. Com o
 * pool principal de 2 conexões todo ocupado por quem está de fora, ela anda na hora, e não depois dos 30 s do pool.
 */
@SpringBootTest(properties = ["spring.datasource.hikari.maximum-pool-size=2"])
@AutoConfigureMockMvc
class NestedPoolTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val db: JdbcTemplate,
    val catalog: CatalogService,
    val sheets: SheetService,
    val transaction: TransactionTemplate,
    val transactions: PlatformTransactionManager,
) {
    private val account = UUID.randomUUID()
    private val group = "nested-group-$account"
    private val plant = "nested-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private fun user(id: UUID) = jwt().jwt { it.subject("$id").issuer(issuer) }

    private fun account(id: UUID) =
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, "$id", "Teste")

    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        for (stage in STAGES) db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, stage, stage)
        account(account)
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    @Test fun simultaneousDenialsAnswerAndAreAudited() {
        val stranger = UUID.randomUUID().also(::account)
        val together = CyclicBarrier(2)
        val denied = Callable {
            // A transação de quem é negado já segura a conexão quando a auditoria pede a dela.
            transaction.execute { outer ->
                db.one("select 1", Int::class.javaObjectType)
                together.await(SECONDS, TimeUnit.SECONDS)
                mvc.get("/api/units/$plant/purchases") { with(user(stranger)) }.andReturn().response.status.also { outer.setRollbackOnly() }
            }
        }
        val answers = assertTimeoutPreemptively(Duration.ofSeconds(SECONDS)) {
            Executors.newFixedThreadPool(2).use { pool -> pool.invokeAll(listOf(denied, denied)).map { it.get() } }
        }
        assertEquals(listOf(403, 403), answers)
        // As duas podem cair na mesma linha (JdbcAuditLog soma as repetidas do mesmo minuto): o que não se perde é a ocorrência.
        assertEquals(2, db.one("select sum(occurrences) from access_audit where actor=?", Int::class.javaObjectType, "$stranger"))
    }

    @Test fun theAutomaticReservationRunsWithTheMainPoolTaken() {
        val part = item(Kind.PART)
        val order = releasedOrder(part)
        val taken = CountDownLatch(1)
        val done = CountDownLatch(1)
        Executors.newSingleThreadExecutor().use { other ->
            other.submit {
                transaction.executeWithoutResult {
                    db.one("select 1", Int::class.javaObjectType)
                    taken.countDown()
                    done.await(SECONDS * 2, TimeUnit.SECONDS)
                }
            }
            try {
                taken.await(SECONDS, TimeUnit.SECONDS)
                val opening = mapOf("kind" to "opening", "quantity" to 5, "reason" to "Contagem", "stage" to STAGES.first())
                assertTimeoutPreemptively(Duration.ofSeconds(SECONDS)) {
                    send("/api/units/$plant/stock/parts/$part/movements/${UUID.randomUUID()}", opening)
                }
            } finally {
                done.countDown()
            }
        }
        val steps = read("$order/execution")["pieces"].single()["steps"]
        assertEquals("5", steps[1]["fromStock"].stringValue())
    }

    @Test fun theInnerTransactionNeverOpensAnother() {
        val inner = TransactionTemplate(transactions).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
        val pools = transaction.execute {
            inner.execute {
                val refused = assertThrows<IllegalStateException> { inner.executeWithoutResult { } }
                assertEquals("A transação de dentro não abre outra transação (ADR 0031)", refused.message)
                db.one("select @@session.max_statement_time", Double::class.javaObjectType)
            }
        }
        assertEquals(30.0, pools, "o pool da transação de dentro tem a mesma configuração")
        assertEquals("fora", transaction.execute { "fora" }, "a recusa não deixa a thread marcada")
    }

    private fun item(kind: Kind): UUID = catalog.save(GroupId(group), kind, ItemInput("${UUID.randomUUID()}", "$kind", "contagem"), null).id

    /** Uma OS liberada de 10 kits de uma peça, que corta e pinta: pede ao estoque as cortadas. */
    private fun releasedOrder(part: UUID): String {
        val product = item(Kind.PRODUCT)
        val sheet = Sheet(listOf(PieceLine(part, 1, STAGES.map { RouteStep(it) })), emptyList())
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publish(GroupId(group), product, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId(plant))
        val order = "/api/units/$plant/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to product, "version" to 1, "quantity" to 10))
        send("$order/release")
        return order
    }

    private fun send(path: String, body: Any? = null) {
        val response = mvc.put(path) {
            with(user(account))
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body ?: emptyMap<String, Any>())
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
    }

    private fun read(path: String): JsonNode =
        json.readTree(mvc.get(path) { with(user(account)) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private companion object {
        const val SECONDS = 5L
        val STAGES = listOf("Corte", "Pintura")
    }
}
