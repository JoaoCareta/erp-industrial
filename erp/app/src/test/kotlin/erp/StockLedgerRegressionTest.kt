package erp

import erp.access.api.PlantAccess
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.planning.application.PartPlanning
import erp.production.application.OrderClosing
import erp.production.application.OrderCreation
import erp.production.application.OrderRelease
import erp.production.application.ReportReversals
import erp.production.application.SignedRequest
import erp.production.application.StageReporting
import erp.production.domain.Consumption
import erp.production.domain.StageCommand
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.planning.MaterialBalances
import erp.stock.application.MaterialLedgerService
import erp.stock.domain.MovementKind
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.random.Random

@SpringBootTest
@AutoConfigureMockMvc
class StockLedgerRegressionTest @Autowired constructor(
    private val stock: MaterialLedgerService,
    private val planning: PartPlanning,
    private val windows: MaterialBalances,
    private val creation: OrderCreation,
    private val release: OrderRelease,
    private val closing: OrderClosing,
    private val execution: StageReporting,
    private val reversals: ReportReversals,
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val mvc: MockMvc,
    private val json: ObjectMapper,
    private val db: JdbcTemplate,
) {
    private val group = "ledger-${UUID.randomUUID()}"
    private val plant = "$group-factory"
    private val actor = Actor("test", "ledger-operator")
    private val operator = Actor(actor.issuer, actor.subject)
    private fun operating(plant: String = this.plant) = PlantAccess(PlantId(plant), GroupId(group), operator, "Operador")
    private lateinit var unit: UUID
    private lateinit var material: UUID
    private lateinit var product: UUID
    private lateinit var part: UUID
    private val planner by lazy {
        val account = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            issuer,
            account.toString(),
            "Planejamento",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
        jwt().jwt { it.subject(account.toString()).issuer(issuer) }
    }

    private fun put(path: String, body: Any, status: Int = 200): JsonNode {
        val response = mvc.put("/api/units/$plant/$path") {
            with(planner)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun createOrder(productId: UUID, quantity: Int): UUID = UUID.randomUUID().also {
        creation.create(GroupId(group), PlantId(plant), it, productId, 1, quantity, operator)
    }

    private fun producer(outputUnit: UUID): UUID {
        val productId = catalog.save(GroupId(group), Kind.PRODUCT, ItemInput("INT", "Intermediário"), null).id
        val draft = sheets.create(
            GroupId(group),
            productId,
            Sheet(
                listOf(PieceLine(part, 1, listOf(RouteStep("Corte")))),
                emptyList(),
                StockOutput(material, outputUnit),
            ),
        )
        sheets.publishIn(db, plant, GroupId(group), productId, draft, draft.revision, Actor("teste", "Engenharia"))
        val order = createOrder(productId, 20)
        release.release(GroupId(group), PlantId(plant), order, operator)
        // A conferência só aceita o que a última etapa concluiu (auditoria N1).
        execution.report(operating(), order, UUID.randomUUID(), StageCommand(0, 0, 20, typedMinutes = 30))
        put("costs/internal-orders/$order/estimate", mapOf("unitCost" to "2", "source" to "Ficha de ensaio"))
        return order
    }

    @Test fun protectedInternalLotsReconcileConsumptionAcrossTwoReceipts() {
        publish(BigDecimal.ONE)
        val opening = UUID.randomUUID()
        stock.open(GroupId(group), PlantId(plant), material, opening, actor, 20.toBigDecimal(), unit)
        val early = createOrder(product, 5)
        release.release(GroupId(group), PlantId(plant), early, operator)
        fun consume(id: UUID, quantity: Int) = execution.report(
            operating(),
            id,
            UUID.randomUUID(),
            StageCommand(0, 0, 1, listOf(Consumption(material, Quantity.of(quantity.toBigDecimal()))), typedMinutes = 30),
        )
        consume(early, 5)

        val producer = producer(unit)
        val receipts = "production-orders/$producer/finished-receipts"
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        put("$receipts/$first", mapOf("quantity" to 4))
        put("$receipts/$second", mapOf("quantity" to 6))
        val before = stock.balance(GroupId(group), PlantId(plant), material)
        assertEquals("25", before.available.toString())
        put("stock/materials/$material/reversals/${UUID.randomUUID()}", mapOf("sourceId" to opening), 409)
        assertEquals(before, stock.balance(GroupId(group), PlantId(plant), material))

        val later = createOrder(product, 7)
        release.release(GroupId(group), PlantId(plant), later, operator)
        consume(later, 7)
        val draws = db.query(
            """select r.request_id,c.quantity from internal_receipt r join internal_consumption c
            on c.plant_id=r.plant_id and c.receipt_movement=r.movement_id where r.plant_id=? and r.order_id=?""",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getBigDecimal(2).intValueExact() },
            plant,
            producer,
        ).toMap()
        assertEquals(mapOf(first to 4, second to 3), draws)
        assertEquals("18", stock.balance(GroupId(group), PlantId(plant), material).available.toString())
    }

    /** A conferência só aceita inclusão: do que está gravado, muda apenas o que as baixas usaram (ADR 0052). */
    @Test fun anInternalReceiptOnlyChangesWhatItsConsumptionsUsed() {
        val order = producer(unit)
        put("production-orders/$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 4))
        fun set(assignment: String) = db.update("update internal_receipt set $assignment where plant_id=? and order_id=?", plant, order)
        val columns = db.queryForList(
            """select column_name,data_type from information_schema.columns where table_schema=database()
            and table_name='internal_receipt' and column_name not in ('consumed','remaining')""",
        ).associate { it["column_name"].toString() to it["data_type"].toString() }
        assertTrue(columns.keys.containsAll(listOf("accepted", "movement_id", "actor_name")), "$columns")
        for ((column, type) in columns) {
            val other = when (type) {
                "uuid" -> "uuid()"
                "int" -> "$column+1"
                "datetime" -> "$column+interval 1 second"
                else -> "concat($column,'x')"
            }
            val refused = assertThrows(DataAccessException::class.java, { set("$column=$other") }, column)
            assertTrue(refused.message.orEmpty().contains("Lançamento só aceita inclusão"), "$column: ${refused.message}")
        }
        assertEquals(1, set("consumed=consumed+1"))
        assertEquals(1, set("consumed=consumed-1"))
    }

    @Test fun mismatchedOutputUnitRollsBackTheEntireInternalReceipt() {
        stock.open(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, BigDecimal.TEN, unit)
        val otherUnit = catalog.save(GroupId(group), Kind.UNIT, ItemInput("M", "Metros", "comprimento"), null).id
        val old = catalog.get(GroupId(group), material, Kind.MATERIAL)
        assertThrows(DomainError.Conflict::class.java) {
            catalog.edit(GroupId(group), Kind.MATERIAL, old.value.copy(unitId = otherUnit), material)
        }
        // Dado anterior à trava do cadastro (auditoria 2.15): a unidade já tinha sido trocada com saldo.
        db.update("update item set unit_id=? where id=?", otherUnit, material)
        val order = producer(otherUnit)
        val path = "production-orders/$order/finished-receipts/${UUID.randomUUID()}"
        repeat(2) { put(path, mapOf("quantity" to 3), 409) }
        val current = stock.balance(GroupId(group), PlantId(plant), material)
        assertEquals("10", current.physical.toString())
        assertEquals(MovementKind.OPENING, current.movements.single().kind)
        assertEquals(
            0,
            db.queryForObject(
                "select count(*) from internal_receipt where plant_id=? and order_id=?",
                Int::class.java,
                plant,
                order,
            ),
        )
    }

    @Test fun assemblyUsesFrozenPartsAndOnlyOutstandingKitsOfAReleasedFinishedOrder() {
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(part, 2, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, 1, Actor("teste", "Engenharia"))
        val order = createOrder(product, 2)
        val key = UUID.randomUUID()
        val path = "planning/orders/$order/separations/$key"
        val one = mapOf("quantity" to 1)
        put(path, one, 409)
        release.release(GroupId(group), PlantId(plant), order, operator)
        for (invalid in listOf(1.5, 2147483648L, 0)) put(path, mapOf("quantity" to invalid), 400)
        put(path, mapOf("quantity" to 3), 409)
        put(path, one, 409)
        // Legacy OS rows have no component UUID; the pinned publication determines what can be reserved.
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where plant_id=? and id=?", plant, order)
        // O intermediário libera antes do inventário: liberado depois, receberia as peças prontas livres (Decisão 7 do estoque de peças).
        val intermediate = producer(unit)
        put("stock/parts/$part/movements/${UUID.randomUUID()}", mapOf("kind" to "opening", "quantity" to 4, "reason" to "Contagem física"))
        val separated = put(path, one)
        assertEquals(separated, put(path, one))
        put(path, mapOf("quantity" to 2), 409)
        put("planning/orders/$intermediate/separations/${UUID.randomUUID()}", one, 409)
        assertEquals(product, planning.assembly(GroupId(group), PlantId(plant)).single().productId)
        assertEquals(1L, planning.capacity(GroupId(group), PlantId(plant), product, 1).kits)
        val freshMaterial = windows.between(
            GroupId(group),
            PlantId(plant),
            Instant.now().minus(1, ChronoUnit.HOURS),
            Instant.now(),
        ).single()
        assertEquals(
            listOf("0", "0", "0", "0"),
            listOf(freshMaterial.physical, freshMaterial.reserved, freshMaterial.available, freshMaterial.consumed).map { it.toString() },
        )
    }

    @BeforeEach fun createFactory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        fun item(kind: Kind, data: ItemInput) = catalog.save(GroupId(group), kind, data, null).id
        unit = item(Kind.UNIT, ItemInput("PL", "Placa", "contagem"))
        val category = item(Kind.CATEGORY, ItemInput("MDF", "Madeira"))
        material = item(Kind.MATERIAL, ItemInput("CH", "Chapa", categoryId = category, unitId = unit))
        product = item(Kind.PRODUCT, ItemInput("KT", "Kit"))
        part = item(Kind.PART, ItemInput("PC", "Peça"))
    }

    private fun publish(perKit: BigDecimal) {
        val sheet = Sheet(listOf(PieceLine(part, 1, listOf(RouteStep("Corte")))), listOf(MaterialLine(material, unit, perKit)))
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
    }

    /** A quinzena lê cada baixa no instante dela, no intervalo (início, fim]; a reposição soma o mesmo intervalo. */
    @Test fun materialUsesFollowTheWindowBoundsAtTheEvaluationInstant() {
        publish(BigDecimal.ONE)
        stock.open(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, 62.toBigDecimal(), unit)
        val order = UUID.randomUUID()
        creation.create(GroupId(group), PlantId(plant), order, product, 1, 60, operator)
        release.release(GroupId(group), PlantId(plant), order, operator)
        val asOf = Instant.parse("2026-11-28T13:20:00Z")
        val start = asOf.minus(168, ChronoUnit.HOURS)
        val consumptions = listOf(
            start.minusSeconds(60) to 8,
            start to 4,
            start.plusSeconds(60) to 2,
            asOf to 1,
            asOf.plus(1, ChronoUnit.DAYS) to 16,
        )
        for ((instant, quantity) in consumptions) {
            val report = UUID.randomUUID()
            execution.report(
                operating(),
                order,
                report,
                StageCommand(0, 0, 1, listOf(Consumption(material, Quantity.of(quantity.toBigDecimal()))), typedMinutes = 30),
            )
            val updated = db.rewritingLedger("stock_movement") {
                db.update(
                    "update stock_movement set occurred_at=? where plant_id=? and order_id=? and report_id=?",
                    LocalDateTime.ofInstant(instant, ZoneOffset.UTC),
                    plant,
                    order,
                    report,
                )
            }
            assertEquals(1, updated)
        }

        fun check(at: Instant, consumption: String, uses: List<Pair<Instant, String>>) {
            val row = windows.between(GroupId(group), PlantId(plant), at.minus(168, ChronoUnit.HOURS), at).single {
                it.materialId ==
                    material
            }
            assertEquals("2", row.available.toString())
            assertEquals(consumption, row.consumed.toString(), at.toString())
            val read = windows.uses(PlantId(plant), at.minus(168, ChronoUnit.HOURS), at).filter { it.itemId == material }
            assertEquals(uses, read.map { it.at to it.quantity.toString() }.sortedBy { it.first }, at.toString())
        }
        // A baixa de 167h59 ainda conta. Um minuto depois cruza o limite inferior exclusivo.
        check(asOf, "3", listOf(start.plusSeconds(60) to "2", asOf to "1"))
        check(asOf.plusSeconds(60), "1", listOf(asOf to "1"))
    }

    /**
     * Economia: o estorno devolve a baixa ao estoque e a janela de consumo deixa de contá-la. A devolução desconta no instante
     * da baixa: o estorno de hoje de uma baixa anterior à janela não deixa o consumo da janela negativo.
     */
    @Test fun aReversedReportLeavesTheConsumptionWindow() {
        publish(BigDecimal.ONE)
        stock.open(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, 10.toBigDecimal(), unit)
        val order = createOrder(product, 5)
        release.release(GroupId(group), PlantId(plant), order, operator)
        val (recent, old) = UUID.randomUUID() to UUID.randomUUID()
        for ((report, quantity) in listOf(recent to 3, old to 2)) {
            val used = StageCommand(0, 0, 1, listOf(Consumption(material, Quantity.of(quantity.toBigDecimal()))), typedMinutes = 30)
            execution.report(operating(), order, report, used)
        }
        val before = LocalDateTime.now(ZoneOffset.UTC).minusDays(30)
        db.rewritingLedger("stock_movement") {
            db.update("update stock_movement set occurred_at=? where plant_id=? and report_id=?", before, plant, old)
        }
        fun consumed(): String {
            val now = Instant.now()
            val window = windows.between(GroupId(group), PlantId(plant), now.minus(1, ChronoUnit.HOURS), now.plusSeconds(60), material)
            val uses = windows.uses(PlantId(plant), now.minus(1, ChronoUnit.HOURS), now.plusSeconds(60)).filter { it.itemId == material }
            assertEquals(window.single().consumed, uses.fold(Quantity.ZERO) { total, use -> total + use.quantity })
            return window.single().consumed.toString()
        }
        assertEquals("3", consumed())
        // Na mesma etapa, o estorno vai do apontamento mais novo ao mais antigo (revisão final da Economia, I1).
        for (report in listOf(old, recent)) {
            reversals.reverse(GroupId(group), PlantId(plant), order, SignedRequest(UUID.randomUUID(), operator, "Operador"), report)
        }
        assertEquals("0", consumed())
    }

    /** Volta ao 10/10, 9.4: a reposição de um material lê só o extrato e as reservas dele, com o mesmo saldo. */
    @Test fun aMaterialWindowReadsOnlyThatMaterial() {
        val paper = catalog.save(GroupId(group), Kind.CATEGORY, ItemInput("PAP", "Papel"), null).id
        val other = catalog.save(GroupId(group), Kind.MATERIAL, ItemInput("CX", "Caixa", categoryId = paper, unitId = unit), null).id
        stock.open(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, 5.toBigDecimal(), unit)
        stock.open(GroupId(group), PlantId(plant), other, UUID.randomUUID(), actor, 7.toBigDecimal(), unit)
        val end = Instant.now()
        val start = end.minus(168, ChronoUnit.HOURS)
        val all = windows.between(GroupId(group), PlantId(plant), start, end)
        val one = windows.between(GroupId(group), PlantId(plant), start, end, material)
        assertEquals(setOf(material, other), all.map { it.materialId }.toSet())
        assertEquals(all.filter { it.materialId == material }, one)
        assertEquals(listOf("5"), one.map { it.physical.toString() })
    }

    /** As contas do grupo cujo físico gravado não é a soma do razão delas (ADR 0046). */
    private fun balancesOffTheLedger(): List<Map<String, Any?>> = db.queryForList(
        """select a.plant_id,a.material_id,a.physical,coalesce(sum(m.quantity),0) ledger from stock_account a
            left join stock_movement m on m.plant_id=a.plant_id and m.material_id=a.material_id
            where a.group_id=? group by a.plant_id,a.material_id,a.physical having a.physical<>ledger""",
        group,
    )

    @AfterEach fun everyTestLeavesTheBalanceOnTheLedger() = assertEquals(emptyList<Map<String, Any?>>(), balancesOffTheLedger())

    /** Cada comando que lança move o físico gravado junto com o razão; a repetição e a recusa não o movem (ADR 0046). */
    @Test fun theAccountBalanceMatchesTheLedger() {
        publish(BigDecimal.ONE)
        fun check(command: String, expected: String) {
            val physical = db.one(
                "select physical from stock_account where plant_id=? and material_id=?",
                BigDecimal::class.java,
                plant,
                material,
            )
            assertEquals(expected, physical.stripTrailingZeros().toPlainString(), command)
            assertEquals(emptyList<Map<String, Any?>>(), balancesOffTheLedger(), command)
        }
        stock.open(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, "20.25".toBigDecimal(), unit)
        check("inventário inicial", "20.25")
        val receipt = UUID.randomUUID()
        repeat(2) {
            stock.receive(GroupId(group), PlantId(plant), material, receipt, actor, Quantity.of(5.toBigDecimal()), unit)
            check("entrada e a repetição dela", "25.25")
        }
        stock.reverse(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, receipt)
        check("estorno da entrada", "20.25")
        assertThrows(DomainError.Conflict::class.java) {
            stock.reverse(GroupId(group), PlantId(plant), material, UUID.randomUUID(), actor, receipt)
        }
        check("estorno recusado", "20.25")
        val order = createOrder(product, 5)
        release.release(GroupId(group), PlantId(plant), order, operator)
        check("reserva da OS", "20.25")
        val report = UUID.randomUUID()
        val used = StageCommand(0, 0, 1, listOf(Consumption(material, Quantity.of(3.toBigDecimal()))), typedMinutes = 30)
        execution.report(operating(), order, report, used)
        check("baixa do apontamento", "17.25")
        reversals.reverse(GroupId(group), PlantId(plant), order, SignedRequest(UUID.randomUUID(), operator, "Operador"), report)
        check("devolução do apontamento", "20.25")
        val producer = producer(unit)
        put("production-orders/$producer/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 4))
        check("produção interna", "24.25")
    }

    private data class LedgerEntry(val kind: MovementKind, val key: UUID, val cents: Int, val origin: UUID? = null)
    private data class Step(val description: String, val reservedDelta: Int = 0, val entry: LedgerEntry? = null, val submit: () -> Unit)

    @Test fun generatedStockCommandsReconcileAfterEveryCommitAndReplay() {
        publish("0.25".toBigDecimal())
        for (seed in listOf(17, 73, 521)) {
            val isolatedPlant = "$group-$seed"
            db.update("insert into plant(id,group_id,name) values(?,?,?)", isolatedPlant, group, isolatedPlant)
            checkGeneratedSequence(seed, isolatedPlant)
        }
    }

    private fun checkGeneratedSequence(seed: Int, plant: String) {
        val random = Random(seed)
        fun key() = UUID.nameUUIDFromBytes(random.nextBytes(16))
        fun units(cents: Int) = BigDecimal.valueOf(cents.toLong(), 2)
        val expected = mutableListOf<LedgerEntry>()
        var reserved = 0
        val history = mutableListOf<Step>()

        fun verify(label: String) {
            val trace = "seed=$seed, ${history.joinToString(" → ") { it.description }} → $label"
            val balance = stock.balance(GroupId(group), PlantId(plant), material)
            // O extrato vem do mais recente para o mais antigo (P5.1); a sequência gerada é cronológica.
            val ledger = balance.movements.reversed().map {
                LedgerEntry(
                    it.kind,
                    it.reportId ?: it.requestId,
                    it.quantity.value.movePointRight(2).intValueExact(),
                    it.orderId ?: it.sourceId,
                )
            }
            val physical = expected.sumOf { it.cents }
            assertEquals(expected, ledger, trace)
            assertEquals(physical, balance.physical.value.movePointRight(2).intValueExact(), trace)
            assertEquals(reserved, balance.reserved.value.movePointRight(2).intValueExact(), trace)
            assertEquals(physical - reserved, balance.available.value.movePointRight(2).intValueExact(), trace)
            assertEquals(emptyList<Map<String, Any?>>(), balancesOffTheLedger(), trace)
        }
        fun commit(step: Step) {
            step.submit()
            reserved += step.reservedDelta
            step.entry?.let(expected::add)
            verify(step.description)
            history.add(step)
            // Reenvia uma operação já confirmada, inclusive depois de outros movimentos.
            val previous = history.random(random)
            previous.submit()
            verify("replay ${previous.description}")
        }

        val opening = key()
        commit(
            Step("inventário", entry = LedgerEntry(MovementKind.OPENING, opening, 10000)) {
                stock.open(GroupId(group), PlantId(plant), material, opening, actor, units(10000), unit)
            },
        )
        val chains = mutableListOf<ArrayDeque<Step>>()
        repeat(3) { index ->
            val receipt = key()
            val reversal = key()
            val cents = random.nextInt(1, 1300)
            chains.add(
                ArrayDeque(
                    listOf(
                        Step("entrada $index", entry = LedgerEntry(MovementKind.RECEIPT, receipt, cents)) {
                            stock.receive(GroupId(group), PlantId(plant), material, receipt, actor, Quantity.of(units(cents)), unit)
                        },
                        Step("estorno $index", entry = LedgerEntry(MovementKind.REVERSAL, reversal, -cents, receipt)) {
                            stock.reverse(GroupId(group), PlantId(plant), material, reversal, actor, receipt)
                        },
                    ),
                ),
            )
            val order = key()
            val kits = random.nextInt(4, 25)
            val required = kits * 25
            val consumed = random.nextInt(1, required)
            val report = key()
            val command = StageCommand(0, 0, 1, listOf(Consumption(material, Quantity.of(units(consumed)))), typedMinutes = 30)
            chains.add(
                ArrayDeque(
                    listOf(
                        Step("reserva OS $index", required) {
                            creation.create(GroupId(group), PlantId(plant), order, product, 1, kits, operator)
                            release.release(GroupId(group), PlantId(plant), order, operator)
                        },
                        Step("consumo OS $index", -consumed, LedgerEntry(MovementKind.CONSUMPTION, report, -consumed, order)) {
                            execution.report(operating(plant), order, report, command)
                        },
                        Step("encerra OS $index", consumed - required) {
                            val reading = erp.access.api.RecordScope(erp.shared.kernel.GroupId(plant), true, emptySet(), true) { _, _ ->
                                true
                            }
                            closing.close(PlantId(plant), order, operator, erp.shared.kernel.Reason.of("Fim do lote"), null, reading)
                        },
                    ),
                ),
            )
        }

        // Dentro de cada OS ou entrada, a ordem causal é mantida. As cadeias se intercalam conforme a semente.
        while (chains.isNotEmpty()) {
            val index = random.nextInt(chains.size)
            val chain = chains[index]
            commit(chain.removeFirst())
            if (chain.isEmpty()) chains.removeAt(index)
        }
        for (step in history.shuffled(random)) {
            step.submit()
            verify("replay final ${step.description}")
        }
    }
}
