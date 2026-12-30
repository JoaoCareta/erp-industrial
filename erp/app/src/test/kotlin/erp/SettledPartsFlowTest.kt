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
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * ADR 0045: a OS encerrada soma as peças dela num total gravado, e o Estoque não relê a história dela. O saldo é o de sempre: cada
 * passo confere a tela com o total e com a mesma conta refeita do zero, pelos apontamentos, conferências e movimentos
 * ([fromHistory]). A Casinha leva 4 Paredes, que passam pelo Corte e pela Dobra.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SettledPartsFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val transaction: TransactionTemplate,
) {
    private val account = UUID.randomUUID()
    private val group = GroupId("settled-group-$account")
    private val plant = "settled-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject("$account").issuer(issuer) }
    private val units = "/api/units/$plant"
    private val orders = "$units/production-orders"
    private val closing = mapOf("reason" to "Lote encerrado")

    private fun item(kind: Kind, name: String): UUID =
        catalog.save(group, kind, ItemInput("${UUID.randomUUID()}", name, "contagem"), null).id
    private val house by lazy { item(Kind.PRODUCT, "Casinha") }
    private val wall by lazy { item(Kind.PART, "Parede") }

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group.value, plant)
        val signed = "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,'Teste')"
        db.update(signed, account, group.value, issuer, "$account")
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, account)
        val pieces = listOf(PieceLine(wall, 4, listOf(RouteStep("Corte"), RouteStep("Dobra"))))
        val draft = sheets.create(group, house, Sheet(pieces, emptyList()))
        sheets.publishIn(db, plant, group, house, draft, draft.revision, Actor("teste", "Engenharia"))
    }

    private fun send(path: String, body: Any? = null, status: Int = 200): JsonNode {
        val response = mvc.put(path) {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, "$path: ${response.contentAsString}")
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, "$path: ${response.contentAsString}")
        return json.readTree(response.contentAsString)
    }

    private fun released(kits: Int): UUID = UUID.randomUUID().also {
        send("$orders/$it", mapOf("productId" to house, "version" to 1, "quantity" to kits))
        send("$orders/$it/release")
    }

    private fun report(order: UUID, step: Int, done: Int, excess: Int = 0, excessTo: String = "stock") = send(
        "$orders/$order/reports/${UUID.randomUUID()}",
        mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to done, TOOK) +
            if (excess > 0) mapOf("excess" to excess, "excessTo" to excessTo) else emptyMap(),
    )

    private fun move(kind: String, quantity: Int, key: UUID = UUID.randomUUID(), origin: UUID? = null, order: UUID? = null) = send(
        "$units/stock/parts/$wall/movements/$key",
        mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem", "origin" to origin, "orderId" to order),
    )

    /** [pieces] Paredes da OS mandadas à Dobra de um terceiro; devolve o caminho da remessa. */
    private fun bentOutside(order: UUID, pieces: Int): String = "$units/outsourcing/${UUID.randomUUID()}".also {
        val lot = mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to pieces, "partner" to "Dobra Fácil", "unitPrice" to "2")
        send(it, lot + mapOf("orderId" to order, "date" to DAY))
    }

    private fun back(shipment: String, returned: Int, lost: Int = 0) =
        send("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to DAY, "returned" to returned, "lost" to lost, "note" to "Volta"))

    private fun recount(order: UUID, receipt: UUID, revision: Int, counted: Int, key: UUID = UUID.randomUUID()): JsonNode {
        val body = mapOf("receiptId" to receipt, "revision" to revision, "counted" to counted, "reason" to "Recontagem física")
        return send("$orders/$order/corrections/$key", body)
    }

    /** Parede no Estoque: produzidas, físico, reservadas, livres e usadas na montagem; e a capacidade do Planejamento. */
    private fun stock(): List<Long> = read("$units/stock/parts/$wall").let { detail ->
        listOf("produced", "physical", "reserved", "free", "assembled").map { detail[it].longValue() }
    } + read("$units/planning/products/$house/versions/1/capacity")["kits"].longValue()

    /** O total gravado da Parede: concluídas e usadas nas OS encerradas. */
    private fun settled(): List<Long> = db.query(
        "select completed,assembled from production_settled_part where plant_id=? and part_id=?",
        { row, _ -> listOf(row.getLong(1), row.getLong(2)) },
        plant,
        wall,
    ).singleOrNull().orEmpty()

    /** As OS da fábrica como as encerradas antes da migração: sem soma gravada, contadas pela história. */
    private fun unsettle() {
        db.update("update production_order set parts_settled_at=null where plant_id=?", plant)
        db.update("update assembly_separation set settled=false where plant_id=?", plant)
        db.update("delete from production_settled_part where plant_id=?", plant)
    }

    /** O [stock] com tudo refeito do zero: as OS pela história e os movimentos somados de novo. Nada fica gravado. */
    private fun fromHistory(): List<Long> = transaction.execute { status ->
        status.setRollbackOnly()
        unsettle()
        db.update("delete from piece_movement_total where plant_id=?", plant)
        db.update(
            """insert into piece_movement_total(plant_id,part_id,stage,kind,reverses,physical,reserved,quantity)
            select m.plant_id,m.part_id,coalesce(m.stage,''),m.kind,coalesce(o.kind,''),sum(m.physical_delta),sum(m.reserved_delta),
            sum(m.quantity) from piece_movement m left join piece_movement o on o.plant_id=m.plant_id and o.id=m.origin
            where m.plant_id=? group by m.plant_id,m.part_id,coalesce(m.stage,''),m.kind,coalesce(o.kind,'')""",
            plant,
        )
        stock()
    }

    private fun assertStock(vararg expected: Long) {
        assertEquals(expected.toList(), stock())
        assertEquals(expected.toList(), fromHistory())
    }

    /**
     * Tudo o que mexe numa peça, numa OS de 5 Casinhas: 20 Paredes cortadas e 4 de excedente, 8 dobradas pelo terceiro e as outras
     * na fábrica, com o excedente pronto no estoque; 1 kit separado pelo Planejamento e 3 conferidos, um deles o separado; e 6 que
     * quebram, as 4 livres e 2 das que a OS guardava. Devolve a OS, ainda aberta, e a conferência dela.
     */
    private fun wholeStory(): Pair<UUID, UUID> {
        val order = released(5)
        val receipt = UUID.randomUUID()
        report(order, 0, 20, excess = 4, excessTo = "next")
        val shipment = bentOutside(order, 8)
        report(order, 1, 12, excess = 4)
        back(shipment, 8)
        send("$units/planning/orders/$order/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 3))
        move("loss", 4)
        move("loss", 2, order = order)
        return order to receipt
    }

    /** O encerramento só solta as que a OS guardava, a "Sobra da OS": físico, produzidas e usadas ficam iguais. */
    @Test fun closingNeverChangesAPartBalance() {
        val (order) = wholeStory()
        assertStock(24, 6, 6, 0, 12, 0)
        send("$orders/$order/closure", closing)
        assertStock(24, 6, 0, 6, 12, 1)
        assertEquals(listOf(20L, 12L), settled())
        // Repetir o encerramento não soma de novo.
        send("$orders/$order/closure", closing)
        assertEquals(listOf(20L, 12L), settled())
        assertStock(24, 6, 0, 6, 12, 1)
    }

    /**
     * Recontar uma OS encerrada muda as usadas pela diferença, também quando a unidade a menos é a da separação: 4 Paredes voltam
     * ao livre, e saem de novo quando a contagem é refeita.
     */
    @Test fun recountingAClosedOrderMovesTheSettledParts() {
        val (order, receipt) = wholeStory()
        send("$orders/$order/closure", closing)
        recount(order, receipt, 0, 2)
        assertEquals(listOf(20L, 8L), settled())
        assertStock(24, 10, 0, 10, 8, 2)
        recount(order, receipt, 1, 3)
        assertEquals(listOf(20L, 12L), settled())
        assertStock(24, 6, 0, 6, 12, 1)
    }

    /** A unidade já vendida segura a recontagem, que não mexe no total até a resolução. */
    @Test fun aPendingRecountOnlyMovesTheTotalWhenResolved() {
        val (order, receipt) = wholeStory()
        send("$orders/$order/closure", closing)
        mvc.patch("$units/costs/channels/whatsapp") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"active":true}"""
        }.andExpect { status { isOk() } }
        val sale = mapOf("date" to DAY, "productId" to house, "quantity" to 3, "unitPrice" to "10", "channel" to "WhatsApp")
        send("$units/sales/${UUID.randomUUID()}", sale + ("channelId" to "whatsapp"))
        val key = UUID.randomUUID()
        assertEquals("pending", recount(order, receipt, 0, 2, key)["state"].stringValue())
        assertEquals(listOf(20L, 12L), settled())
        // Outra OS, com as Paredes que sobraram, repõe a unidade no saldo do produto, e a divergência se resolve.
        val other = released(1)
        send("$orders/$other/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))
        send("$orders/$order/corrections/$key/resolution", mapOf("reason" to "Conferência complementar"))
        assertEquals(listOf(20L, 8L), settled())
        assertEquals(fromHistory(), stock())
    }

    /**
     * O total acompanha a história em tudo que vem depois do encerramento: a perda no estoque e o estorno dela, a recontagem, outra
     * OS encerrada e, no lote com peça perdida no terceiro, a reposição, que chega com a OS já encerrada.
     */
    @Test fun settledPartsMatchTheHistory() {
        val (first, receipt) = wholeStory()
        send("$orders/$first/closure", closing)
        val loss = UUID.randomUUID()
        move("loss", 2, loss)
        assertStock(24, 4, 0, 4, 12, 1)
        move("reversal", 2, origin = loss)
        assertStock(24, 6, 0, 6, 12, 1)
        val second = released(5)
        assertEquals(fromHistory(), stock())
        val waiting = stock()
        report(second, 0, 14)
        val shipment = bentOutside(second, 8)
        back(shipment, 6, lost = 2)
        send("$orders/$second/closure", closing)
        assertEquals(listOf(26L, 12L), settled())
        assertEquals(waiting[0] + 6, stock()[0])
        assertEquals(fromHistory(), stock())
        send("$shipment/supplements/${UUID.randomUUID()}", mapOf("date" to DAY, "quantity" to 2, "note" to "Reposição"))
        back(shipment, 2)
        assertEquals(listOf(28L, 12L), settled())
        assertEquals(waiting[0] + 8, stock()[0])
        assertEquals(fromHistory(), stock())
        recount(first, receipt, 0, 1)
        assertEquals(listOf(28L, 4L), settled())
        assertEquals(fromHistory(), stock())
    }

    /** A OS encerrada antes da migração segue contada pela história, ao lado da que já se somou, e a recontagem dela também. */
    @Test fun anOrderClosedBeforeTheTotalStillCountsByItsHistory() {
        val (old, receipt) = wholeStory()
        send("$orders/$old/closure", closing)
        unsettle()
        assertStock(24, 6, 0, 6, 12, 1)
        recount(old, receipt, 0, 2)
        assertEquals(emptyList<Long>(), settled())
        assertStock(24, 10, 0, 10, 8, 2)
        val next = released(1)
        send("$orders/$next/closure", closing)
        assertStock(24, 10, 0, 10, 8, 2)
        assertEquals(1, unsettledOrders())
    }

    private fun unsettledOrders(): Int = db.one(
        "select count(*) from production_order where plant_id=? and closed_at is not null and parts_settled_at is null",
        Int::class.javaObjectType,
        plant,
    )

    /** Outro lote da [order], ainda aberto, igual ao que ela mandou: o já liberado tem a trava dele (ADR 0051). */
    private fun openLot(order: UUID): UUID = UUID.randomUUID().also {
        val copied = "order_id,piece_index,step_index,partner,shipped,quantity,unit_price,contract_unit,actor_subject,actor_issuer"
        // O número vem do gatilho; o `select` só não pode deixar a coluna de fora.
        db.update(
            """insert into external_shipment(plant_id,id,plant_lot_number,$copied)
            select plant_id,?,0,$copied from external_shipment where order_id=? limit 1""",
            it,
            order,
        )
    }

    /**
     * Quem muda a história de uma OS já somada sem reabrir a soma, como a versão anterior da API numa volta, é recusado pelo banco:
     * o total nunca fica diferente em silêncio. O resto da linha continua livre, e a OS que ninguém somou também.
     */
    @Test fun theDatabaseRefusesAChangeThatSkipsTheTotal() {
        val (order, receipt) = wholeStory()
        val recounted = "update finished_kit_receipt set effective_quantity=2,revision=revision+1 where plant_id=? and request_id=?"
        val returned = "insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer) " +
            "values(?,?,?,?,1,0,'Volta','teste','teste')"
        val supplied = "insert into external_supplement(plant_id,shipment_id,id,supplied,quantity,note,actor_subject,actor_issuer) " +
            "values(?,?,?,?,1,'Reposição','teste','teste')"
        fun skipping() {
            db.update(recounted, plant, receipt)
            db.update(returned, plant, openLot(order), UUID.randomUUID(), DAY)
            db.update(supplied, plant, openLot(order), UUID.randomUUID(), DAY)
        }
        fun undone(change: () -> Unit) = transaction.executeWithoutResult {
            it.setRollbackOnly()
            change()
        }
        undone(::skipping)
        send("$orders/$order/closure", closing)
        for (change in listOf(
            { db.update(recounted, plant, receipt) },
            { db.update(returned, plant, openLot(order), UUID.randomUUID(), DAY) },
            { db.update(supplied, plant, openLot(order), UUID.randomUUID(), DAY) },
        )) {
            val refused = assertThrows<DataAccessException> { undone { change() } }
            assertTrue("As peças desta OS já estão no total" in refused.message.orEmpty(), refused.message)
        }
        unsettle()
        undone(::skipping)
        assertStock(24, 6, 0, 6, 12, 1)
    }

    private companion object {
        const val DAY = "2026-12-12"
    }
}
