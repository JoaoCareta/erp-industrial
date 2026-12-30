package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Um ano em volta de hoje: o maior período que a API aceita (P5.2). */
val ANY_YEAR = java.time.LocalDate.now(java.time.ZoneOffset.UTC).let { "from=${it.minusMonths(6)}&until=${it.plusMonths(6)}" }

/**
 * A fábrica de teste das OS, com o carrinho de quatro rodas e os atalhos da API que os testes de Produção, Vendas, Compras,
 * Terceiros, Painel, Planejamento e Custos usam. Cada teste tem a própria fábrica.
 */
abstract class OrderScenario {
    @Autowired protected lateinit var mvc: MockMvc

    @Autowired protected lateinit var db: JdbcTemplate

    @Autowired protected lateinit var json: ObjectMapper

    @Autowired protected lateinit var catalog: CatalogService

    @Autowired protected lateinit var sheets: SheetService

    protected val account = UUID.randomUUID()
    protected val group = "os-group-$account"
    protected val plant = "os-plant-$account"
    protected val base = "/api/units/$plant/production-orders"
    protected fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(System.getenv("OIDC_ISSUER")) }
    protected val admin = user(account)

    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            System.getenv("OIDC_ISSUER"),
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    protected fun item(kind: Kind, name: String, categoryId: UUID? = null, unitId: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = categoryId, unitId = unitId),
        null,
    ).id

    protected val product by lazy { item(Kind.PRODUCT, "Carrinho de madeira") }
    protected val wheel by lazy { item(Kind.PART, "Roda") }
    protected val category by lazy { item(Kind.CATEGORY, "Madeira") }
    protected val unit by lazy { item(Kind.UNIT, "Placa") }
    protected fun plate() = item(Kind.MATERIAL, "Placa de MDF", category, unit)

    protected fun publish(vararg lines: Pair<UUID, String>, times: Map<String, java.math.BigDecimal> = emptyMap()): Int {
        val sheet = Sheet(
            listOf(PieceLine(wheel, 4, listOf(RouteStep("Corte"), RouteStep("Montagem")), stageMinutes = times)),
            lines.map { (id, perKit) -> MaterialLine(id, unit, perKit.toBigDecimal()) },
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        return sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
    }

    protected fun stock(material: UUID) = "/api/units/$plant/stock/materials/$material"

    protected fun put(path: String, body: Any? = null, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.put(path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    /** A leitura sem o nome de quem registrou: a resposta da gravação não o traz (achado 18 do manual). */
    protected fun JsonNode.unsigned(): JsonNode = (deepCopy() as ObjectNode).putNull("actorName")

    protected fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    protected fun open(material: UUID, quantity: String = "100") =
        put("${stock(material)}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to quantity))

    protected fun parts(part: UUID) = "/api/units/$plant/stock/parts/$part"

    /** Lançamento manual de peça no Estoque, como administrador. */
    protected fun movePart(part: UUID, kind: String, quantity: Any, reason: String = "Inventário", status: Int = 200) =
        put("${parts(part)}/movements/${UUID.randomUUID()}", mapOf("kind" to kind, "quantity" to quantity, "reason" to reason), status)

    protected fun command(kits: Int = 100, version: Int = 1) = mapOf("productId" to product, "version" to version, "quantity" to kits)

    /** Toda venda sai de um canal cadastrado e habilitado (C8); aqui, o WhatsApp da fábrica de teste. */
    protected val channel by lazy {
        mvc.patch("/api/units/$plant/costs/channels/whatsapp") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"active":true}"""
        }.andExpect { status { isOk() } }
        "whatsapp"
    }

    protected fun saleOf(vararg fields: Pair<String, Any>) = mapOf(*fields, "channelId" to channel)

    protected fun balances(material: UUID, physical: String, reserved: String, available: String) {
        val current = get(stock(material))
        assertEquals(listOf(physical, reserved, available), listOf("physical", "reserved", "available").map { current[it].stringValue() })
    }

    /** Operador com as [keys] só no [sector] da fábrica. */
    protected fun sectorOperator(sector: String, vararg keys: String) = operator(*keys.map { it to sector }.toTypedArray())

    /** Conta gerenciada com as [rules] (chave → setor) liberadas. */
    protected fun operator(vararg rules: Pair<String, String>): RequestPostProcessor {
        val member = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            member,
            group,
            System.getenv("OIDC_ISSUER"),
            member.toString(),
            "Operador",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        for ((key, sector) in rules) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
                plant,
                member,
                key,
                sector,
            )
        }
        return user(member)
    }

    /** OS de kits com 30 conferidos, 29 vendidos e uma recontagem para 28 retida por falta de saldo. */
    protected fun pendingRecount(): Triple<UUID, UUID, String> {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        repeat(2) { put(order, command()) }
        put("$order/release")
        finishRouting(order)
        val receipt = UUID.randomUUID()
        repeat(2) { put("$order/finished-receipts/$receipt", mapOf("quantity" to 30)) }
        put(
            "/api/units/$plant/sales/${UUID.randomUUID()}",
            saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 29, "unitPrice" to "10", "channel" to "Loja"),
        )
        val correction = "$order/corrections/${UUID.randomUUID()}"
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 28, "reason" to "Recontagem física")
        repeat(2) { assertEquals("pending", put(correction, recount)["state"].stringValue()) }
        return Triple(id, receipt, correction)
    }

    protected fun grantOperation(account: UUID, action: String, enabled: Boolean) {
        db.update(
            """insert into operational_grant(group_id,plant_id,account_id,action,enabled) values(?,?,?,?,?)
                on duplicate key update enabled=values(enabled)""",
            group,
            plant,
            account,
            action,
            enabled,
        )
    }

    /** As chamadas (rota e corpo) partem juntas, como dois cliques ao mesmo tempo; devolve os status em ordem crescente. */
    protected fun raced(vararg calls: Pair<String, Any?>): List<Int> {
        val barrier = CyclicBarrier(calls.size)
        return Executors.newFixedThreadPool(calls.size).use { pool ->
            pool.invokeAll(
                calls.map { (path, body) ->
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put(path) {
                            with(admin)
                            if (body != null) {
                                contentType = MediaType.APPLICATION_JSON
                                content = json.writeValueAsString(body)
                            }
                        }.andReturn().response.status
                    }
                },
            ).map { it.get(20, TimeUnit.SECONDS) }.sorted()
        }
    }

    protected fun kits(sales: String) =
        get("$sales/products").single()["balance"].let { b -> listOf("physical", "reserved", "available").map { b[it].intValue() } }

    protected fun compete(commands: List<Pair<String, Any>>): List<Int> {
        val barrier = CyclicBarrier(commands.size)
        return Executors.newFixedThreadPool(commands.size).use { pool ->
            val tasks = commands.map { (path, input) ->
                Callable {
                    barrier.await(10, TimeUnit.SECONDS)
                    mvc.put(path) {
                        with(admin)
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(input)
                    }.andReturn().response.status
                }
            }
            pool.invokeAll(tasks, 20, TimeUnit.SECONDS).map { it.get() }
        }
    }

    /** Conclui todas as etapas da OS liberada: a conferência só aceita o que a última etapa terminou (auditoria N1). */
    protected fun finishRouting(order: String, reported: Int = 0) {
        val detail = get(order)
        val units = detail["quantity"].intValue()
        detail["pieces"].forEachIndexed { piece, line ->
            for (step in 0 until line["steps"].size()) {
                val first = if (piece == 0 && step == 0) reported else 0
                put("$order/reports/${UUID.randomUUID()}", work(piece, step, units * line["perKit"].intValue() - first))
            }
        }
    }

    /** O apontamento de quem não iniciou a etapa: leva quanto tempo levou (início e fim da tarefa). */
    protected fun work(piece: Int = 0, step: Int = 0, quantity: Int = 1, material: UUID? = null, used: String = "1") = mapOf(
        "pieceIndex" to piece,
        "stepIndex" to step,
        "quantity" to quantity,
        "consumption" to material?.let { mapOf("materialId" to it, "quantity" to used) },
        TOOK,
    )

    protected fun race(first: String, second: String): List<Int> {
        val barrier = CyclicBarrier(2)
        return Executors.newFixedThreadPool(2).use { pool ->
            pool.invokeAll(
                listOf(first, second).map { path ->
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put("$path/release") { with(admin) }.andReturn().response.status
                    }
                },
            ).map { it.get(20, TimeUnit.SECONDS) }.sorted()
        }
    }
}
