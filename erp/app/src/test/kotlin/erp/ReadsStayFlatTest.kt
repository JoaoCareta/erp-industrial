package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * A OS encerrada não pesa na leitura de quem trabalha com as abertas. O tempo varia de máquina para máquina; a linha lida, não:
 * cada tela é lida com poucas OS encerradas e de novo com muitas, e a soma das linhas que o banco leu não pode crescer com elas.
 *
 * A OS passa pela aplicação, do rascunho ao encerramento: recebe do estoque as peças que a anterior cortou a mais, Corte (placa e
 * tinta) com excedente para o estoque, Dobra no terceiro, Montagem (cola) com um apontamento estornado, separação do Planejamento e
 * conferência. Com cada OS encerrada vêm as compras e a venda dela: uma compra que fica, outra estornada, e uma venda expedida com
 * abatimento.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(SettableClockConfig::class)
class ReadsStayFlatTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
    val sheets: SheetService,
    val transaction: TransactionTemplate,
    val clock: SettableClock,
) {
    private val account = UUID.randomUUID()
    private val group = GroupId("flat-group-$account")
    private val plant = PlantId("flat-plant-$account")
    private val units = "/api/units/$plant"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject("$account").issuer(issuer) }
    private val yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1)

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID =
        catalog.save(group, kind, ItemInput("${UUID.randomUUID()}", name, "contagem", categoryId = category, unitId = unit), null).id

    private val product by lazy { item(Kind.PRODUCT, "Casinha") }
    private val unit by lazy { item(Kind.UNIT, "Unidade") }
    private lateinit var glue: UUID
    private val wall by lazy { item(Kind.PART, "Parede") }

    /** As telas medidas no dia [today]. Uma leitura nova é uma linha: o nome dela e o caminho dentro da fábrica. */
    private fun reads(today: LocalDate): Map<String, String> {
        val day = "from=$today&until=$today"
        return mapOf(
            "Peças do estoque" to "stock/parts",
            "Detalhe de uma peça" to "stock/parts/$wall",
            "Materiais" to "stock/materials",
            "Painel: etapas" to "dashboard/current/stages",
            "Painel: montagem" to "dashboard/current/assembly",
            "Painel: quinzena" to "dashboard/current/fortnight",
            "Painel: terceiros" to "dashboard/current/outsourcing",
            "Painel: alertas de estoque" to "dashboard/current/stock-alerts",
            "Painel: movimentos do dia" to "dashboard?$day",
            "Gestão: vendas do dia" to "dashboard/management/sales?$day",
            "Gestão: terceiros do dia" to "dashboard/management/outsourcing?$day",
            "Kanban" to "production-orders/kanban",
            "Resumo de Terceiros" to "outsourcing/summary",
            "Lotes em aberto" to "outsourcing?state=open,partial",
            "OS liberadas" to "production-orders?status=released",
        )
    }

    /** As leituras que acompanham o período pedido ou o cadastro inteiro: só têm o tamanho medido, no volume de um ano. */
    private fun wideReads(today: LocalDate): Map<String, String> {
        val month = "from=${today.minusDays(MONTH)}&until=$today"
        return mapOf(
            "Painel: movimentos de 30 dias" to "dashboard?$month",
            "Gestão: vendas de 30 dias" to "dashboard/management/sales?$month",
            "Vendas: texto que não existe" to "sales?q=inexistente",
            "Compras: preço em uso de um material" to "purchases/summary?materialId=$glue&$month",
        )
    }

    /** O dia da fábrica em [now], no fuso que toda fábrica tem ao nascer. */
    private fun day(now: Instant) = LocalDate.ofInstant(now, ZoneId.of("America/Sao_Paulo"))

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant.value, group.value, plant.value)
        for (step in STEPS) db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant.value, step, step)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,'Direção de teste')",
            account,
            group.value,
            issuer,
            "$account",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, account)
        publish()
    }

    @AfterEach fun systemClock() = clock.at(null)

    /** A Casinha: 2 Paredes por unidade, cada uma com a placa e a tinta no Corte e a cola na Montagem, já com saldo para tudo. */
    private fun publish() {
        val author = Actor("teste", "Engenharia")
        val family = item(Kind.CATEGORY, "Insumos")
        val inputs = listOf("Placa" to CUT, "Tinta" to CUT, "Cola" to ASSEMBLY).map { (name, step) ->
            val material = item(Kind.MATERIAL, name, family, unit)
            put("stock/materials/$material/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "1000000"))
            if (step == ASSEMBLY) glue = material
            PartInput(material, unit, "0.1".toBigDecimal(), STEPS[step])
        }
        val part = parts.create(group, wall, PartSheet(inputs, STEPS.map(::RouteStep)))
        parts.publish(group, wall, part.id, part.revision, author, plant)
        val kit = sheets.create(group, product, Sheet(listOf(PieceLine(wall, WALLS)), emptyList()))
        sheets.publish(group, product, kit.id, kit.revision, author, plant)
        send(HttpMethod.PATCH, "costs/channels/$CHANNEL", mapOf("active" to true))
        // O excedente da OS anterior à primeira: com ele, toda OS recebe [EXTRA] peças do estoque e corta o mesmo tanto.
        put(
            "stock/parts/$wall/movements/${UUID.randomUUID()}",
            mapOf("kind" to "opening", "quantity" to EXTRA, "reason" to "Contagem", "stage" to STEPS[CUT]),
        )
    }

    private fun put(path: String, body: Any? = null) = send(HttpMethod.PUT, path, body)

    private fun send(method: HttpMethod, path: String, body: Any?) {
        val response = mvc.request(method, "$units/$path") {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(200, response.status, "$path: ${response.contentAsString}")
    }

    private fun get(path: String) {
        val response = mvc.get("$units/$path") { with(admin) }.andReturn().response
        assertEquals(200, response.status, "$path: ${response.contentAsString}")
    }

    /** As [pieces] Paredes da OS apontadas na etapa [step], em [times] apontamentos iguais; o último manda [extra] ao estoque. */
    private fun report(order: UUID, step: Int, pieces: Int, times: Int, extra: Int = 0) = repeat(times) { index ->
        val excess = if (extra > 0 && index == times - 1) mapOf("excess" to extra, "excessTo" to "stock") else emptyMap()
        put(
            "production-orders/$order/reports/${UUID.randomUUID()}",
            mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to pieces / times, TOOK) + excess,
        )
    }

    /**
     * OS aberta: liberada com [EXTRA] peças do estoque, cortada em [cuts] apontamentos, com outras [EXTRA] para o estoque, e com a
     * Dobra inteira no terceiro, no lote que volta com ela.
     */
    private fun openOrder(cuts: Int = 1): Pair<UUID, UUID> {
        val (order, lot) = UUID.randomUUID() to UUID.randomUUID()
        put("production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to KITS))
        put("production-orders/$order/release")
        report(order, CUT, PIECES - EXTRA, cuts, EXTRA)
        put(
            "outsourcing/$lot",
            mapOf(
                "orderId" to order,
                "pieceIndex" to 0,
                "stepIndex" to BEND,
                "partner" to "Dobra Fácil",
                "date" to yesterday,
                "quantity" to PIECES,
                "unitPrice" to "0.50",
            ),
        )
        return order to lot
    }

    /** OS encerrada sem sobra: a Dobra voltou inteira, e tudo foi montado, conferido, com [SEPARATED] kits separados, e encerrado. */
    private fun closedOrder(cuts: Int = 1, assemblies: Int = 1): UUID {
        val (order, lot) = openOrder(cuts)
        put(
            "outsourcing/$lot/returns/${UUID.randomUUID()}",
            mapOf("date" to yesterday, "returned" to PIECES, "lost" to 0, "note" to "Volta"),
        )
        val mistake = UUID.randomUUID()
        put("production-orders/$order/reports/$mistake", mapOf("pieceIndex" to 0, "stepIndex" to ASSEMBLY, "quantity" to 1, TOOK))
        put("production-orders/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to mistake))
        report(order, ASSEMBLY, PIECES, assemblies)
        put("planning/orders/$order/separations/${UUID.randomUUID()}", mapOf("quantity" to SEPARATED))
        put("production-orders/$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to KITS))
        put("production-orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        trade()
        return order
    }

    /** A cola comprada duas vezes, com uma das compras estornada, e unidades da OS vendidas, expedidas e abatidas em parte. */
    private fun trade() {
        val bought = mapOf(
            "materialId" to glue,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "50.00",
            "date" to yesterday,
            "supplier" to "Cola Forte",
        )
        val mistaken = UUID.randomUUID()
        for (purchase in listOf(UUID.randomUUID(), mistaken)) put("purchases/$purchase", bought)
        put("purchases/$mistaken/reversal")
        val sale = UUID.randomUUID()
        val dispatch = "sales/$sale/dispatches/${UUID.randomUUID()}"
        put(
            "sales/$sale",
            mapOf(
                "productId" to product,
                "date" to yesterday,
                "quantity" to SOLD,
                "unitPrice" to "40.00",
                "channel" to "Loja",
                "channelId" to CHANNEL,
            ),
        )
        put(dispatch, mapOf("date" to yesterday, "quantity" to SOLD))
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to yesterday, "quantity" to 1, "reason" to "Abatimento"))
    }

    /**
     * As linhas que o banco leu durante [read], pelos contadores da sessão. A transação de fora prende a conexão: a rota, que o
     * MockMvc atende nesta mesma thread, e a leitura dos contadores usam a mesma.
     */
    private fun rowsRead(read: () -> Unit): Long = transaction.execute {
        val start = counters()
        assertEquals(start, counters(), "Ler os contadores não pode contar como leitura")
        read()
        counters() - start
    }

    /** `Handler_read_retry` fica fora por ser do servidor inteiro, e `Handler_read_rnd_deleted`, por contar a linha apagada. */
    private fun counters(): Long = db.query(
        """show session status where variable_name in ('Handler_read_first','Handler_read_key','Handler_read_last','Handler_read_next',
        'Handler_read_prev','Handler_read_rnd','Handler_read_rnd_next','Handler_icp_attempts')""",
    ) { row, _ -> row.getLong(2) }.sum()

    /**
     * As linhas de cada tela lida em [now]. As estatísticas são refeitas antes, para o plano não depender da hora em que o banco
     * as refaz sozinho.
     */
    private fun measured(now: Instant, reads: Map<String, String> = reads(day(now))): Map<String, Long> {
        val owner = schemaOwner()
        owner.execute("analyze table " + copiedTables(owner).keys.joinToString())
        clock.at(now)
        val scan = SCAN to rowsRead {
            db.one("select sum(quantity) from production_stage_report where plant_id=?", Long::class.javaObjectType, plant.value)
        }
        return (reads.mapValues { (_, path) -> rowsRead { get(path) } } + scan).also { clock.at(null) }
    }

    @Test fun closedOrdersNeverMakeAReadHeavier() {
        // Lida mais tarde, com as OS já fora da janela da quinzena, que conta de propósito o que foi consumido nela.
        val later = Instant.now().plus(LATER)
        repeat(OPEN) { openOrder() }
        // Numa tabela em que quase toda linha interessa, o banco lê a tabela em vez do índice, e a medida diria que a tela cresce.
        repeatOrder(closedOrder(), PAST)
        repeat(FEW) { closedOrder() }
        val few = measured(later)
        repeat(MANY - FEW) { closedOrder() }
        val many = measured(later)
        val heavier = few.filter { (name, rows) -> many.getValue(name) - rows > (MANY - FEW) / 2 }.keys
        val report = few.map { (name, rows) -> "${if (name in heavier) "CRESCE" else "plana "} $name: $rows -> ${many[name]}" }
            .joinToString("\n", "Linhas lidas com $FEW e com $MANY OS encerradas:\n")
        // A varredura de propósito tem de crescer: sem isso, o medidor ou o cenário deixou de ver as OS encerradas.
        assertEquals(setOf(SCAN), heavier, report)
        assertTrue(few.values.all { it > 0 }, report)
    }

    /**
     * O volume de um ano, medido à mão: 2.000 OS encerradas, 150 mil apontamentos e 200 mil baixas de material. Só roda com
     * `ERP_YEAR_VOLUME=measure`, num banco descartável; a tabela sai na saída do teste, com 2.000 vendas e 4.000 compras do mesmo
     * material.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_YEAR_VOLUME", matches = "measure")
    fun aYearOfOrdersIsMeasured() {
        repeat(OPEN) { openOrder() }
        repeatOrder(closedOrder(cuts = 25, assemblies = 50), YEAR - 1)
        assertEquals(YEAR + OPEN, count("production_order"))
        assertEquals(YEAR * 76 + OPEN, count("production_stage_report"))
        assertEquals(YEAR, count("product_sale"))
        val today = day(Instant.now())
        val reads = reads(today) + wideReads(today)
        val rows = measured(Instant.now(), reads)
        val lines = reads.map { (name, path) -> "| $name | ${rows[name]} | ${median(path)} |" }
        println("| Leitura | Linhas lidas | Mediana (ms) |\n|---|---:|---:|\n" + lines.joinToString("\n"))
    }

    private fun count(table: String): Int = db.one("select count(*) from $table where plant_id=?", Int::class.javaObjectType, plant.value)

    /** A mediana de [RUNS] leituras de [path], em milissegundos. */
    private fun median(path: String): Long = List(RUNS) {
        val start = Instant.now()
        get(path)
        Duration.between(start, Instant.now()).toMillis()
    }.sorted()[RUNS / 2]

    /**
     * As tabelas com linhas de uma OS e a condição que acha as dela, com a OS como parâmetro. As voltas do terceiro vêm antes do lote,
     * e a OS, por último: a cópia do lote ou da OS já somada no total (ADR 0045 e 0051) não as aceitaria mais.
     */
    private fun orderTables(owner: JdbcTemplate): Map<String, String> = listOf("external_return", "external_supplement", "external_closure")
        .associateWith { "shipment_id in (select id from external_shipment where order_id=?)" } + owner.queryForList(
        """select c.table_name from information_schema.columns c join information_schema.tables t
        on t.table_schema=c.table_schema and t.table_name=c.table_name
        where c.table_schema=database() and c.column_name='order_id' and t.table_type='BASE TABLE'""",
        String::class.java,
    ).filterNotNull().associateWith { "order_id=?" } + ("production_order" to "id=?")

    /** As da OS e as do [trade] dela, que não têm a OS: só a primeira encerrada é repetida, e na hora só existem as linhas dela. */
    private fun copiedTables(owner: JdbcTemplate) = orderTables(owner) +
        listOf("material_purchase", "product_sale", "sale_dispatch", "sale_return_event").associateWith { "? is not null" } +
        ("stock_movement" to "(order_id=? or kind in ('receipt','reversal'))")

    /**
     * Repete [times] vezes, no banco, tudo que a OS encerrada [order] e o [trade] dela gravaram: cada chave vira outra, a mesma em
     * toda tabela, e as datas se espalham pelo ano até hoje. O total que não é por OS ([TOTALS]) é multiplicado, e só serve o que
     * nasce todo das OS. O físico do material e o dos movimentos de peças já acompanham cada cópia, pelos gatilhos dos lançamentos.
     */
    private fun repeatOrder(order: UUID, times: Int) = schemaOwner().execute(
        ConnectionCallback { connection ->
            val owner = JdbcTemplate(SingleConnectionDataSource(connection, true))
            // O lote e o retorno que o liberou apontam um para o outro.
            owner.execute("set foreign_key_checks=0")
            for ((table, ofOrder) in copiedTables(owner)) {
                val columns = columns(owner, table, times)
                owner.update(
                    """insert into $table(${columns.keys.joinToString()}) select ${columns.values.joinToString()}
                    from $table cross join seq_1_to_$times where plant_id=? and $ofOrder""",
                    plant.value,
                    order,
                )
            }
            for ((table, total) in TOTALS) owner.update("update $table set $total=$total*? where plant_id=?", times + 1, plant.value)
        },
    )

    /** As colunas graváveis de [table] e o valor de cada uma na cópia `seq` de [times]; o que é do catálogo fica como está. */
    private fun columns(owner: JdbcTemplate, table: String, times: Int): Map<String, String> = owner.query(
        """select column_name,data_type from information_schema.columns where table_schema=database() and table_name=?
        and is_generated='NEVER' and extra<>'auto_increment' order by ordinal_position""",
        { row, _ -> row.getString(1) to row.getString(2) },
        table,
    ).associate { (name, type) ->
        "`$name`" to when {
            name in CATALOG -> "`$name`"
            // O MariaDB só aceita o UUID com versão e variante válidas: o 13º dígito vira 4, e o 17º, 8.
            type == "uuid" -> "insert(insert(md5(concat(`$name`,seq)),13,1,'4'),17,1,'8')"
            type in setOf("date", "datetime") -> "date_sub(`$name`,interval ($times-seq) div $PER_DAY day)"
            else -> "`$name`"
        }
    }

    private companion object {
        val STEPS = listOf("Corte", "Dobra", "Montagem")
        const val CUT = 0
        const val BEND = 1
        const val ASSEMBLY = 2
        const val KITS = 50
        const val WALLS = 2
        const val PIECES = KITS * WALLS
        const val EXTRA = 25
        const val SEPARATED = 10
        const val SOLD = 2
        const val CHANNEL = "whatsapp"

        const val OPEN = 3

        /** Com 50, o histórico do detalhe da peça já enche a primeira página, que é o que a tela lê. */
        const val FEW = 50
        const val MANY = 100

        /** As encerradas antes da medida, iguais nas duas leituras. */
        const val PAST = 1000
        const val SCAN = "Varredura de propósito"
        val LATER: Duration = Duration.ofDays(90)

        const val YEAR = 2000
        const val PER_DAY = 6
        const val RUNS = 5
        const val MONTH = 30L
        val CATALOG = setOf("product_id", "part_id", "material_id", "unit_id", "material_unit")
        val TOTALS = listOf(
            "finished_stock" to "produced",
            "production_settled_part" to "completed",
            "production_settled_part" to "assembled",
            "external_settled_total" to "lots",
            "external_settled_total" to "planned",
            "external_settled_total" to "delivered",
            "external_settled_total" to "lost",
        )
    }
}
