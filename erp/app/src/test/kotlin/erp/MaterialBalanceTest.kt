package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.harness.QueryLog
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.application.InternalLots
import erp.stock.application.MaterialAccounts
import erp.stock.application.MaterialWindows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.DispatcherServlet
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** O físico gravado na conta (ADR 0046): as leituras dão o mesmo que a soma do razão, sem percorrer o razão. */
@SpringBootTest
class MaterialBalanceTest @Autowired constructor(
    private val db: JdbcTemplate,
    private val catalog: CatalogService,
    private val windows: MaterialWindows,
    private val accounts: MaterialAccounts,
    private val lots: InternalLots,
    private val transaction: TransactionTemplate,
) {
    private val group = GroupId("balance-${UUID.randomUUID()}")
    private val plant = PlantId("$group-factory")
    private val neighbour = PlantId("$group-neighbour")
    private lateinit var unit: UUID
    private lateinit var family: UUID

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        for (id in listOf(plant.value, neighbour.value)) db.update("insert into plant(id,group_id,name) values(?,?,?)", id, group.value, id)
        unit = catalog.save(group, Kind.UNIT, ItemInput("PL", "Placa", "contagem"), null).id
        family = catalog.save(group, Kind.CATEGORY, ItemInput("MAD", "Madeira"), null).id
    }

    private fun account(name: String): UUID {
        val material = catalog.save(group, Kind.MATERIAL, ItemInput(name, name, categoryId = family, unitId = unit), null).id
        db.update(
            "insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code) values(?,?,?,?,?,'PL')",
            plant.value,
            material,
            name,
            name,
            unit,
        )
        return material
    }

    /** Um lançamento direto na tabela: a baixa e a devolução levam uma OS, os demais não. Devolve a chave dele. */
    private fun move(
        material: UUID,
        kind: String,
        quantity: String,
        at: Instant,
        source: UUID? = null,
        order: UUID = UUID.randomUUID(),
    ): UUID {
        val ofOrder = kind in setOf("consumption", "return")
        return UUID.randomUUID().also { key ->
            db.update(
                """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,actor_issuer,
                actor_subject,occurred_at) values(?,?,?,?,?,?,?,?,'teste','saldo',?)""",
                plant.value,
                material,
                key,
                kind,
                quantity.toBigDecimal(),
                source,
                order.takeIf { ofOrder },
                UUID.randomUUID().takeIf { ofOrder },
                at.utc(),
            )
        }
    }

    private fun reserve(material: UUID, quantity: Int, consumed: Int = 0, relinquished: Int = 0) = db.update(
        "insert into stock_reservation(plant_id,material_id,order_id,quantity,consumed,relinquished) values(?,?,?,?,?,?)",
        plant.value,
        material,
        UUID.randomUUID(),
        quantity,
        consumed,
        relinquished,
    )

    /**
     * A outra fábrica do grupo recebe os mesmos materiais, lançamentos (com as mesmas chaves) e reservas: a leitura que esquecesse a
     * fábrica em qualquer junção contaria em dobro.
     */
    private fun fillTheNeighbour() {
        db.update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            select ?,material_id,material_code,material_name,unit_id,unit_code from stock_account where plant_id=?""",
            neighbour.value,
            plant.value,
        )
        db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,actor_issuer,
            actor_subject,occurred_at) select ?,material_id,request_id,kind,quantity,source_id,order_id,report_id,actor_issuer,
            actor_subject,occurred_at from stock_movement where plant_id=? order by sequence_id""",
            neighbour.value,
            plant.value,
        )
        db.update(
            """insert into stock_reservation(plant_id,material_id,order_id,quantity,consumed,relinquished)
            select ?,material_id,order_id,quantity,consumed,relinquished from stock_reservation where plant_id=?""",
            neighbour.value,
            plant.value,
        )
    }

    private fun Instant.utc() = LocalDateTime.ofInstant(this, ZoneOffset.UTC)

    /**
     * As contas de antes do ADR 0046, com o razão inteiro, dizem o que cada leitura tem de dar: a baixa estornada fora da janela,
     * a estornada em parte, a de cada limite do intervalo, a reserva encerrada, a conta sem movimento e a negativa. A outra fábrica,
     * com os mesmos materiais, fica de fora.
     */
    @Test fun readingsMatchTheLedgerCalculation() {
        val end = Instant.parse("2026-11-28T13:20:00Z")
        val start = end.minus(WINDOW)
        val hour = Duration.ofHours(1)
        val (plate, glue, ink) = listOf("Chapa", "Cola", "Tinta").map(::account)
        account("Verniz")
        move(plate, "opening", "100", start.minus(WINDOW))
        move(plate, "consumption", "-10", start.plus(hour))
        val early = move(plate, "consumption", "-8", start.minus(hour))
        move(plate, "return", "8", start.plus(hour), early)
        val partly = move(plate, "consumption", "-6", end.minus(hour))
        move(plate, "return", "2.5", end.plus(hour), partly)
        val undone = move(plate, "consumption", "-3", start.plus(hour))
        move(plate, "return", "3", start.plus(hour), undone)
        move(plate, "consumption", "-4", start)
        move(plate, "consumption", "-1.000001", end)
        reserve(plate, 5, consumed = 2, relinquished = 1)
        reserve(plate, 7, consumed = 3, relinquished = 4)
        reserve(glue, 3)
        move(ink, "opening", "5", start)
        move(ink, "reversal", "-2", start.plus(hour), move(ink, "receipt", "2", start.plus(hour)))
        val order = UUID.randomUUID()
        move(ink, "consumption", "-9", start.plus(hour), order = order)
        reserve(ink, 1)
        fillTheNeighbour()

        val totals = totalsFromTheLedger(start, end)
        val read = windows.totals(plant, start, end).mapValues { (_, row) -> listOf(row.physical, row.consumed) }
        assertEquals(counted(totals), counted(read))
        assertEquals(listOf("81.499999", "14.500001"), counted(read)[plate])
        val one = windows.totals(plant, start, end, plate).mapValues { (_, row) -> listOf(row.physical, row.consumed) }
        assertEquals(counted(totals.filterKeys { it == plate }), counted(one))
        val uses = windows.uses(plant, start, end).groupBy { it.itemId to it.at.utc() }
        val used = uses.mapValues { (_, same) -> listOf(same.sumOf { it.quantity.value }) }
        assertEquals(counted(usesFromTheLedger(start, end)), counted(used))

        val balances = balancesFromTheLedger()
        val current = windows.current(plant)
        assertEquals(counted(balances), counted(current.mapValues { (_, row) -> listOf(row.physical.value, row.reserved.value) }))
        assertEquals(setOf(plate, ink), current.filterValues { it.opened }.keys)
        assertEquals(
            counted(balances.mapValues { (_, row) -> row.drop(1) }),
            counted(windows.reservedByMaterial(plant).mapValues { listOf(it.value) }),
        )
        val left = balances.mapValues { (_, row) -> row[0] - row[1] }
        assertEquals(counted(left.mapValues { listOf(it.value) }), counted(windows.free(plant, left.keys).mapValues { listOf(it.value) }))
        for ((material, quantity) in left) {
            assertEquals(Quantity.of(quantity), Quantity.of(lots.available(plant, material)))
            assertEquals(Quantity.of(balances.getValue(material)[0]), Quantity.of(accounts.physical(plant, material)))
            val held = accounts.reserved(plant, material).values.fold(BigDecimal.ZERO, BigDecimal::add)
            assertEquals(Quantity.of(balances.getValue(material)[1]), Quantity.of(held))
        }
        val alerts = windows.negative(plant).map { Triple(it.materialId, it.free, it.orderId) }
        fun free(quantity: String) = Quantity.of(quantity.toBigDecimal())
        assertEquals(listOf(Triple(glue, free("-3"), null), Triple(ink, free("-5"), order)), alerts)
    }

    /** As contas por chave, somadas e sem o zero, que uma leitura mostra e a outra omite. */
    private fun <K> counted(rows: Map<K, List<BigDecimal>>): Map<K, List<String>> =
        rows.filterValues { row -> row.any { it.signum() != 0 } }
            .mapValues { (_, row) -> row.map { it.stripTrailingZeros().toPlainString() } }

    private fun totalsFromTheLedger(start: Instant, end: Instant): Map<UUID, List<BigDecimal>> = db.query(
        """select material_id,sum(quantity),sum(case when used_at is not null then -quantity else 0 end)
            from (select material_id,quantity,case when used_at>? and used_at<=? then used_at end used_at from (
                select m.material_id,m.quantity,case m.kind when 'consumption' then m.occurred_at when 'return' then s.occurred_at
                end used_at from stock_movement m left join stock_movement s on m.kind='return' and s.plant_id=m.plant_id
                and s.material_id=m.material_id and s.request_id=m.source_id where m.plant_id=?) dated) movements
            group by material_id""",
        { row, _ -> row.getObject(1, UUID::class.java) to listOf(row.getBigDecimal(2), row.getBigDecimal(3)) },
        start.utc(),
        end.utc(),
        plant.value,
    ).toMap()

    private fun usesFromTheLedger(start: Instant, end: Instant): Map<Pair<UUID, LocalDateTime>, List<BigDecimal>> = db.query(
        """select material_id,used_at,sum(quantity) from (
                select m.material_id,-m.quantity quantity,case m.kind when 'consumption' then m.occurred_at else s.occurred_at end used_at
                from stock_movement m left join stock_movement s on m.kind='return' and s.plant_id=m.plant_id
                    and s.material_id=m.material_id and s.request_id=m.source_id
                where m.plant_id=? and m.kind in ('consumption','return')) dated
            where used_at>? and used_at<=? group by material_id,used_at""",
        { row, _ ->
            (row.getObject(1, UUID::class.java) to row.getObject(2, LocalDateTime::class.java)) to listOf(row.getBigDecimal(3))
        },
        plant.value,
        start.utc(),
        end.utc(),
    ).toMap()

    private fun balancesFromTheLedger(): Map<UUID, List<BigDecimal>> = db.query(
        """select material_id,sum(physical),sum(reserved) from (
                select material_id,quantity physical,0 reserved from stock_movement where plant_id=?
                union all
                select material_id,0,quantity-consumed-relinquished from stock_reservation where plant_id=?
            ) balance group by material_id""",
        { row, _ -> row.getObject(1, UUID::class.java) to listOf(row.getBigDecimal(2), row.getBigDecimal(3)) },
        plant.value,
        plant.value,
    ).toMap()

    /**
     * O tempo varia de máquina para máquina; a linha lida, não. Cada leitura é medida com pouco e com muito histórico (entradas,
     * baixas antigas e reservas encerradas), que na segunda vez a outra fábrica também tem, e não pode ler mais por causa dele. A
     * varredura de propósito prova que o medidor vê.
     */
    @Test fun readingsNeverWalkTheLedger() {
        val materials = listOf("Chapa", "Cola").map(::account)
        materials.forEach { reserve(it, 2) }
        history(materials, FEW)
        val few = measured(materials)
        history(materials, MANY - FEW)
        fillTheNeighbour()
        val many = measured(materials)
        val report = few.map { (name, rows) -> "$name: $rows -> ${many[name]}" }.joinToString("\n", "Linhas lidas:\n")
        assertTrue(few.values.all { it > 0 }, report)
        val grown = few.filter { (name, rows) -> many.getValue(name) - rows > (MANY - FEW) / 2 }.keys
        assertEquals(setOf(SCAN), grown) {
            val plans = readings(materials).filterKeys { it in grown - SCAN }.map { (name, read) -> "$name: ${plans(read)}" }
            plans.joinToString("\n", "$report\n")
        }
    }

    private fun history(materials: List<UUID>, times: Int) = materials.forEach { material ->
        val before = Instant.now().minus(WINDOW).minus(WINDOW)
        repeat(times) {
            move(material, "receipt", "1", before)
            move(material, "consumption", "-1", before)
            reserve(material, 1, consumed = 1)
        }
    }

    private fun measured(materials: List<UUID>): Map<String, Long> {
        // O plano não pode depender da hora em que o banco refaz as estatísticas sozinho.
        schemaOwner().execute("analyze table stock_account, stock_movement, stock_reservation")
        return readings(materials).mapValues { (_, read) -> rowsRead(read) }
    }

    private fun readings(materials: List<UUID>): Map<String, () -> Unit> {
        val now = Instant.now()
        val start = now.minus(WINDOW)
        return mapOf(
            "Lista do estoque" to { windows.current(plant) },
            "Alertas" to { windows.negative(plant) },
            "Livre" to { windows.free(plant, materials) },
            "Livre com trava" to { accounts.lockForReservation(plant, materials) },
            "Reservado" to { windows.reservedByMaterial(plant) },
            "Reservas do material" to { accounts.reserved(plant, materials.first()) },
            "Janela" to { windows.totals(plant, start, now) },
            "Consumo" to { windows.uses(plant, start, now) },
            "Físico" to { accounts.physical(plant, materials.first()) },
            SCAN to { totalsFromTheLedger(start, now) },
        )
    }

    /**
     * Os planos dos comandos de [read], com as linhas lidas de verdade. O [QueryLog] só anota o que roda numa requisição, e esta é uma
     * de mentira.
     */
    private fun plans(read: () -> Unit): List<String> {
        val request = MockHttpServletRequest().apply { setAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE, "plano") }
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
        try {
            read()
        } finally {
            RequestContextHolder.resetRequestAttributes()
        }
        return QueryLog.of(request).map { sql ->
            val parameters = QueryLog.selects.getValue(sql).toTypedArray()
            db.query("analyze format=json $sql", { row, _ -> row.getString(1) }, *parameters).joinToString("\n", "$sql\n")
        }
    }

    /** As linhas que o banco leu em [read], pelos contadores da sessão: a transação prende a conexão que os dois usam. */
    private fun rowsRead(read: () -> Unit): Long = transaction.execute {
        val start = counters()
        read()
        counters() - start
    }

    private fun counters(): Long = db.query(
        """show session status where variable_name in ('Handler_read_first','Handler_read_key','Handler_read_last','Handler_read_next',
        'Handler_read_prev','Handler_read_rnd','Handler_read_rnd_next','Handler_icp_attempts')""",
    ) { row, _ -> row.getLong(2) }.sum()

    private companion object {
        val WINDOW: Duration = Duration.ofDays(7)
        const val FEW = 20
        const val MANY = 120
        const val SCAN = "Varredura de propósito"
    }
}
