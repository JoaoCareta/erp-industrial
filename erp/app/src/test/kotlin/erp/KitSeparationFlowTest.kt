package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.harness.Command
import erp.harness.Races
import erp.harness.race
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Dia na fábrica, rodada 2: a separação do Planejamento, o kit perdido e a conferência na OS de kit com roteiro do produto
 * (Montagem → Embalagem). A Casinha leva 4 Paredes cortadas; peça física conta uma vez só, no Estoque, no Kanban e no
 * Planejamento.
 */
@SpringBootTest
@AutoConfigureMockMvc
class KitSeparationFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
) {
    private val account = UUID.randomUUID()
    private val group = "separation-group-$account"
    private val plant = "separation-plant-$account"
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/$plant"
    private val orders = "$units/production-orders"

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

    private fun item(kind: Kind, name: String): UUID =
        catalog.save(GroupId(group), kind, ItemInput(UUID.randomUUID().toString(), name, "contagem"), null).id
    private val house by lazy { item(Kind.PRODUCT, "Casinha") }
    private val wall by lazy { item(Kind.PART, "Parede") }

    private fun send(path: String, body: Any? = null, status: Int = 200): JsonNode {
        val response = mvc.put(path) {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /** A Casinha: 4 Paredes cortadas por kit, montadas e embaladas no roteiro do produto ([steps]; sem ele, a conferência monta). */
    private fun publish(steps: List<RouteStep> = listOf(RouteStep("Montagem"), RouteStep("Embalagem"))) {
        val pieces = listOf(PieceLine(wall, 4, listOf(RouteStep("Corte"))))
        val draft = sheets.create(GroupId(group), house, Sheet(pieces, emptyList(), productSteps = steps))
        sheets.publishIn(db, plant, GroupId(group), house, draft, draft.revision, Actor("teste", "Engenharia"))
    }

    private fun released(kits: Int): UUID = UUID.randomUUID().also {
        send("$orders/$it", mapOf("productId" to house, "version" to 1, "quantity" to kits))
        send("$orders/$it/release")
    }

    private fun opening(quantity: Int) = send(
        "$units/stock/parts/$wall/movements/${UUID.randomUUID()}",
        mapOf("kind" to "opening", "quantity" to quantity, "reason" to "Contagem"),
    )

    private fun report(order: UUID, piece: Int, step: Int, done: Int, lost: Int = 0, status: Int = 200) = send(
        "$orders/$order/reports/${UUID.randomUUID()}",
        mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to done, "lost" to lost, TOOK),
        status,
    )

    /** Remessa a um terceiro da OS [order] ([lot]: unidade, quantidade e, por peça, a peça e a etapa); devolve o caminho dela. */
    private fun dispatch(order: UUID, lot: Map<String, Any>): String = "$units/outsourcing/${UUID.randomUUID()}".also {
        send(it, lot + mapOf("orderId" to order, "partner" to "Montagens Rápidas", "unitPrice" to "2", "date" to "2026-12-12"))
    }

    private fun back(shipment: String, returned: Int, lost: Int = 0) = send(
        "$shipment/returns/${UUID.randomUUID()}",
        mapOf("date" to "2026-12-12", "returned" to returned, "lost" to lost, "note" to "Volta"),
    )

    private fun separation(order: UUID, key: UUID = UUID.randomUUID()) = "$units/planning/orders/$order/separations/$key"

    private fun receive(order: UUID, kits: Int, status: Int = 200) =
        send("$orders/$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to kits), status)

    /** Parede no Estoque: físico, reservadas, livres e usadas na montagem; e a capacidade de montagem do Planejamento. */
    private fun stock(): List<Long> = read("$units/stock/parts/$wall").let { detail ->
        listOf("physical", "reserved", "free", "assembled").map { detail[it].longValue() }
    } + read("$units/planning/products/$house/versions/1/capacity")["kits"].longValue()

    /** A Montagem da OS no Kanban: disponíveis e, deles, os do estoque (a separação). */
    private fun assembly(order: UUID): List<String> = read("$orders/$order/execution")["pieces"].values()
        .single { it.has("product") }["steps"][0].let { step -> listOf(step["available"].stringValue(), step["fromStock"].stringValue()) }

    /** A OS na separação do Planejamento. */
    private fun choice(order: UUID): JsonNode = read("$units/planning/products/$house/versions/1/orders").values()
        .single { it["orderId"].stringValue() == order.toString() }

    /** Os kits conferidos de cada separação da OS, no Planejamento. */
    private fun checked(order: UUID): List<Int> = choice(order)["separations"].values().map { it["consumed"].intValue() }

    private fun refused(path: String, message: String, body: Any? = null) =
        assertEquals(Text.sentence(message), send(path, body, 409)["error"].stringValue())

    /**
     * R2-07: a OS de 3 kits recebeu do Estoque as 8 Paredes prontas de 2 e os montou e embalou; as 4 do 3º se perderam no Corte,
     * e a contagem achou outras 4, livres. A separação de 1 kit tira as 4 livres (a OS não guarda mais nenhuma) e o
     * kit entra na Montagem "do estoque". Conferir os 2 kits da OS não confere a separação; cancelar depois que a Montagem tomou o kit dela é recusado; o kit dela embalado e
     * conferido a confere. Em nenhum passo o Estoque mostra mais Paredes do que existem.
     */
    @Test fun aSeparationAfterTheOrdersOwnKitsTakesTheFreePartsAndReachesTheAssembly() {
        publish()
        opening(8)
        val order = released(3)
        report(order, 0, 0, 0, lost = 4)
        found(4)
        assertEquals(listOf(12L, 8L, 4L, 0L, 1L), stock())
        report(order, 1, 0, 2)
        report(order, 1, 1, 2)
        assertEquals(listOf(4L, 0L, 4L, 8L, 1L), stock())
        val key = UUID.randomUUID()
        send(separation(order, key), mapOf("quantity" to 1))
        assertEquals(listOf(4L, 4L, 0L, 8L, 0L), stock())
        assertEquals(listOf("1", "1"), assembly(order))
        receive(order, 2)
        assertEquals(listOf(0), checked(order))
        assertEquals(listOf(4L, 4L, 0L, 8L, 0L), stock())
        report(order, 1, 0, 1)
        refused("${separation(order, key)}/cancellation", USED)
        assertEquals(listOf("0", "0"), assembly(order))
        report(order, 1, 1, 1)
        receive(order, 1)
        assertEquals(listOf(1), checked(order))
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
    }

    /**
     * Decisão de 30/12/2026: a peça cortada fica com a OS que a cortou enquanto ela está aberta. As 8 Paredes da 1ª OS aparecem
     * reservadas, fora da capacidade, e a separação da 2ª é recusada; a 1ª as vê como dela, e o Corte ainda se estorna. Encerrada
     * a 1ª, a sobra vai para a 2ª, que as separa.
     */
    @Test fun aSeparationNeverTakesPartsCutForAnOpenOrder() {
        publish()
        val first = released(2)
        val cut = report(first, 0, 0, 8)["reports"].values().single()["requestId"].stringValue()
        val second = released(2)
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
        refused(separation(second), "Saldo livre insuficiente para Parede. $KEPT", mapOf("quantity" to 1))
        assertEquals(8L, choice(first)["held"][wall.toString()].longValue())
        assertFalse(choice(second)["held"].has(wall.toString()))
        send("$orders/$first/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut))
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L), stock())
        report(first, 0, 0, 8)
        send("$orders/$first/closure", mapOf("reason" to "Lote encerrado"))
        send(separation(second), mapOf("quantity" to 2))
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
        assertEquals(listOf("2", "2"), assembly(second))
    }

    private fun move(kind: String, quantity: Int, key: UUID = UUID.randomUUID(), origin: UUID? = null) =
        send(movement(key), mapOf("kind" to kind, "quantity" to quantity, "reason" to "Quebrou", "origin" to origin))

    /** A contagem achou mais [quantity] Paredes prontas: o ajuste do estoque leva o físico até elas. */
    private fun found(quantity: Int) {
        val physical = stock().first()
        val body = mapOf("current" to physical, "target" to physical + quantity)
        send("$units/stock/parts/$wall/adjustments/${UUID.randomUUID()}", body, 204)
    }

    private fun movement(key: UUID = UUID.randomUUID()) = "$units/stock/parts/$wall/movements/$key"

    /** O pedido da perda de [quantity] Paredes que saíram da OS [order]; nula é das livres. */
    private fun loss(quantity: Int, order: UUID?) =
        mapOf("kind" to "loss", "quantity" to quantity, "reason" to "Quebrou", "orderId" to order)

    /**
     * A Parede que quebra enquanto a OS a guarda sai da OS que quem lança escolhe. Das 8, 4 se perdem: a OS guarda as outras 4, e
     * só 1 kit chega à Montagem. Repetir a perda não tira mais nada, passar do que a OS guarda é recusado, e o estorno devolve as 4.
     */
    @Test fun aPartKeptByAnOpenOrderCanBeLostAndComesBack() {
        publish()
        val order = released(2)
        report(order, 0, 0, 8)
        val reserve = mapOf("kind" to "reserve", "quantity" to 1, "reason" to "Separar")
        refused(movement(), "Saldo livre insuficiente: 0 livres, 1 pedida. $KEPT", reserve)
        val choose = "se a peça era de uma OS, escolha a OS de onde ela saiu"
        refused(movement(), "Saldo livre insuficiente: 0 livres, 4 pedidas. 8 guardadas (OS-0001): $choose", loss(4, null))
        assertEquals(listOf("2", "0"), assembly(order))
        val lost = UUID.randomUUID()
        repeat(2) { send(movement(lost), loss(4, order)) }
        refused(movement(lost), "Confira o saldo, a origem e os dados do movimento", loss(4, null))
        assertEquals(listOf(4L, 4L, 0L, 0L, 0L), stock())
        assertEquals(listOf("1", "0"), assembly(order))
        assertEquals(4L, choice(order)["held"][wall.toString()].longValue())
        assertEquals(listOf("$order OS 1 guarda 4"), holders())
        refused(movement(), "A OS-0001 guarda 4 peças destas, 5 pedidas", loss(5, order))
        refused(movement(), "A OS escolhida não guarda peças destas: confira o saldo e escolha de novo", loss(1, UUID.randomUUID()))
        for (other in listOf(mapOf("kind" to "opening"), mapOf("stage" to "Corte"))) send(movement(), loss(1, order) + other, 400)
        move("reversal", 4, origin = lost)
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
        assertEquals(listOf("2", "0"), assembly(order))
        val last = UUID.randomUUID()
        send(movement(last), loss(4, order))
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(4L, 0L, 4L, 0L, 1L), stock())
        assertEquals(emptyList<String>(), holders())
        // Encerrada, a OS não guarda mais nada: a repetição não grava, a perda nova é recusada, e o estorno devolve às livres.
        send(movement(last), loss(4, order))
        refused(movement(), "A OS escolhida não guarda peças destas: confira o saldo e escolha de novo", loss(1, order))
        assertEquals(listOf(4L, 0L, 4L, 0L, 1L), stock())
        move("reversal", 4, origin = last)
        assertEquals(listOf(8L, 0L, 8L, 0L, 2L), stock())
    }

    /** O ajuste do estoque leva as Paredes prontas a [target]. */
    private fun adjusted(target: Int) = send(
        "$units/stock/parts/$wall/adjustments/${UUID.randomUUID()}",
        mapOf("current" to stock().first(), "target" to target),
        204,
    )

    /**
     * ADR 0055: a 1ª OS guarda 8 Paredes e a 2ª, 4; a contagem achou 9. As 12 seguem reservadas, e as livres ficam em -3. A
     * separação tira só o que há: a da 2ª e a dos 2 kits da 1ª são recusadas, e a de 1 kit da 1ª passa. A perda sai da OS escolhida,
     * e a contagem que acha as 3 zera a falta.
     */
    @Test fun anAdjustmentBelowWhatTheOrdersKeepLeavesTheFreePartsNegative() {
        publish()
        val (first, second) = listOf(2, 1).map { kits -> released(kits).also { order -> report(order, 0, 0, kits * 4) } }
        assertEquals(listOf(12L, 12L, 0L, 0L, 0L), stock())
        adjusted(9)
        assertEquals(listOf(9L, 12L, -3L, 0L, 0L), stock())
        assertEquals(8L, choice(first)["held"][wall.toString()].longValue())
        refused(separation(second), "Saldo livre insuficiente para Parede. $KEPT", mapOf("quantity" to 1))
        val rival = KEPT.replace("OS-0001", "OS-0002")
        refused(separation(first), "Saldo livre insuficiente para Parede. $rival", mapOf("quantity" to 2))
        send(separation(first), mapOf("quantity" to 1))
        assertEquals(listOf(9L, 12L, -3L, 0L, 0L), stock())
        send(movement(), loss(4, first))
        assertEquals(listOf(5L, 8L, -3L, 0L, 0L), stock())
        adjusted(8)
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
    }

    /**
     * ADR 0055: com 2 vendidas a expedir, o ajuste leva o produto de 2 para 0, e o disponível fica em -2. A conferência corrigida
     * para mais entra no estoque; a corrigida para menos fica retida.
     */
    @Test fun aRecountUpwardsEntersEvenWithNegativeAvailable() {
        publish(steps = emptyList())
        opening(16)
        val order = released(4)
        val receipt = UUID.randomUUID()
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 2))
        sell(2)
        val product = "$units/stock/products/$house"
        send("$product/adjustments/${UUID.randomUUID()}", mapOf("current" to 2, "target" to 0), 204)
        fun balance() = read(product).let { shown -> listOf("physical", "available").map { shown[it].longValue() } }
        assertEquals(listOf(0L, -2L), balance())
        fun recount(revision: Int, counted: Int) = send(
            "$orders/$order/corrections/${UUID.randomUUID()}",
            mapOf("receiptId" to receipt, "revision" to revision, "counted" to counted, "reason" to "Recontagem"),
        )["state"].stringValue()
        assertEquals("applied", recount(0, 3))
        assertEquals(listOf(1L, -1L), balance())
        assertEquals(3L, read("$orders/$order/finished-receipts")["received"].longValue())
        assertEquals("pending", recount(1, 2))
    }

    /** Duas OS guardam 4 Paredes cada uma, e há 4 livres: a perda sai só da OS escolhida, e nem as livres a repõem. */
    @Test fun aLostPartLeavesOnlyTheChosenOrder() {
        publish()
        val (first, second) = List(2) { released(1).also { order -> report(order, 0, 0, 4) } }
        found(4)
        assertEquals(listOf(12L, 8L, 4L, 0L, 1L), stock())
        assertEquals(listOf("$first OS 1 guarda 4", "$second OS 2 guarda 4"), holders())
        send(movement(), loss(4, first))
        assertEquals(listOf(8L, 4L, 4L, 0L, 1L), stock())
        assertEquals(listOf("0", "1"), listOf(first, second).map { assembly(it).first() })
        assertEquals(listOf("$second OS 2 guarda 4"), holders())
        send(movement(), loss(1, null))
        assertEquals(listOf(7L, 4L, 3L, 0L, 0L), stock())
    }

    /** As OS que guardam a Parede, como a tela as oferece na perda. */
    private fun holders(): List<String> = read("$units/stock/parts/$wall")["holders"].values()
        .map { "${it["orderId"].stringValue()} OS ${it["number"].longValue()} guarda ${it["quantity"].longValue()}" }

    /**
     * A separação feita antes de a OS guardar as concluídas não gravou as que tirou dela. A OS guarda só as outras 4, e as que
     * chegam depois ficam livres.
     */
    @Test fun anOldSeparationNoLongerLeavesItsPartsWithTheOrder() {
        publish()
        val order = released(2)
        report(order, 0, 0, 8)
        send(separation(order), mapOf("quantity" to 1))
        db.update("update assembly_component set held=0 where plant_id=? and order_id=?", plant, order)
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
        assertEquals(4L, choice(order)["held"][wall.toString()].longValue())
        assertEquals(listOf("2", "1"), assembly(order))
        found(4)
        assertEquals(listOf(12L, 8L, 4L, 0L, 1L), stock())
    }

    /**
     * R2-07, passo 4: a Montagem tomou 1 dos 2 kits que as 8 Paredes da OS fecham, e a separação de 1 kit tira as outras 4 que
     * a OS guarda; a Montagem mostra "1 disponível · 1 do estoque". Depois que ela aponta o kit separado, cancelar é recusado,
     * e as Paredes dele passam de Reservadas para "Usadas na montagem" (decisão de 11/12/2026).
     */
    @Test fun aSeparatedKitTheAssemblyTookCannotBeCancelled() {
        publish()
        opening(8)
        val order = released(5)
        report(order, 1, 0, 1)
        assertEquals(listOf(4L, 4L, 0L, 4L, 0L), stock())
        val key = UUID.randomUUID()
        send(separation(order, key), mapOf("quantity" to 1))
        assertEquals(listOf("1", "1"), assembly(order))
        assertEquals(listOf(4L, 4L, 0L, 4L, 0L), stock())
        report(order, 1, 0, 1)
        assertEquals(listOf("0", "0"), assembly(order))
        refused("${separation(order, key)}/cancellation", USED)
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
    }

    /**
     * R2-03 e R2-07, decisões de 11/12/2026 (opção (b)): a separação de 2 kits tira as 8 Paredes que a OS guarda. O kit separado
     * que a Montagem toma leva as 4 Paredes dele de Reservadas para "Usadas na montagem"; o que ela perde, a separação dá por
     * consumido, e as Paredes dele não voltam ao livre, nem no encerramento. O outro, embalado e conferido, a confere.
     */
    @Test fun aSeparatedKitLostInTheRouteIsConsumedAndItsPartsDoNotComeBack() {
        publish()
        opening(8)
        val order = released(2)
        send(separation(order), mapOf("quantity" to 2))
        assertEquals(listOf(8L, 8L, 0L, 0L, 0L), stock())
        report(order, 1, 0, 1)
        assertEquals(listOf(4L, 4L, 0L, 4L, 0L), stock())
        report(order, 1, 0, 0, lost = 1)
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
        val lost = choice(order)["separations"].values().single()
        assertEquals(listOf(1, 1), listOf(lost["consumed"].intValue(), lost["lost"].intValue()))
        report(order, 1, 1, 1)
        receive(order, 1)
        assertEquals(listOf(2), checked(order))
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
    }

    /**
     * R2-07, decisão de 11/12/2026 (opção (b)): a Montagem tomou os 2 kits separados. Enquanto há kit separado no roteiro sem
     * conferência, o encerramento é recusado e diz quantos e o que fazer; conferido um e apontada a perda do outro na
     * Embalagem, a OS encerra sem devolver Parede ao livre.
     */
    @Test fun anUncheckedSeparatedKitInTheRouteHoldsTheClosure() {
        publish()
        opening(8)
        val order = released(2)
        send(separation(order), mapOf("quantity" to 2))
        report(order, 1, 0, 2)
        val closure = "$orders/$order/closure"
        val reason = mapOf("reason" to "Lote encerrado")
        fun refusal() = send(closure, reason, 409)["error"].stringValue()
        assertEquals(Text.sentence("Há 2 unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda"), refusal())
        report(order, 1, 1, 1)
        receive(order, 1)
        assertEquals(Text.sentence("Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda"), refusal())
        report(order, 1, 1, 0, lost = 1)
        send(closure, reason)
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
    }

    /**
     * R2-03: o kit perdido na Montagem ou na Embalagem leva as peças dele. As 12 Paredes que a OS de 3 kits recebeu do Estoque
     * vão todas para "Usadas na montagem", com 1 kit perdido em cada etapa; nenhuma volta ao livre, nem como "Sobra da OS" no
     * encerramento.
     */
    @Test fun aKitLostInTheProductRouteTakesItsParts() {
        publish()
        opening(12)
        val order = released(3)
        assertEquals(listOf(12L, 12L, 0L, 0L, 0L), stock())
        report(order, 1, 0, 2, lost = 1)
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
        report(order, 1, 1, 1, lost = 1)
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
        receive(order, 1)
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
    }

    /**
     * R2-06: a OS de 2 kits recebeu do Estoque 8 das 12 Paredes e as guarda; o Planejamento diz quantas, e a separação de 1 kit
     * as usa primeiro: as 4 livres seguem livres, e a capacidade segue em 1 kit, como a prévia mostra. A segunda separação usa
     * as outras 4; cancelar a primeira devolve as dela à OS.
     */
    @Test fun theSeparationPreviewKnowsWhichPartsTheOrderHolds() {
        publish()
        opening(12)
        val order = released(2)
        assertEquals(listOf(12L, 8L, 4L, 0L, 1L), stock())
        assertEquals(8L, choice(order)["held"][wall.toString()].longValue())
        assertEquals(2, choice(order)["remaining"].intValue())
        val first = UUID.randomUUID()
        send(separation(order, first), mapOf("quantity" to 1))
        assertEquals(listOf(12L, 8L, 4L, 0L, 1L), stock())
        assertEquals(4L, choice(order)["held"][wall.toString()].longValue())
        assertEquals(1, choice(order)["remaining"].intValue())
        send(separation(order), mapOf("quantity" to 1))
        assertEquals(listOf(0L, 0L), listOf(choice(order)["held"][wall.toString()].longValue(), choice(order)["remaining"].longValue()))
        send("${separation(order, first)}/cancellation")
        assertEquals(listOf(4L, 1L), listOf(choice(order)["held"][wall.toString()].longValue(), choice(order)["remaining"].longValue()))
    }

    /**
     * R2-02: a OS de 3 kits montou os 3 e embalou 2; 1 se perdeu na Embalagem. "Por conferir" fica em 2, a recusa diz quantos
     * kits a última etapa tem para conferir, e o Planejamento não oferece kit a separar: a Montagem já tomou o lote inteiro.
     */
    @Test fun aKitLostInThePackingIsNotLeftToCheckNorToSeparate() {
        publish()
        opening(12)
        val order = released(3)
        report(order, 1, 0, 3)
        report(order, 1, 1, 2, lost = 1)
        assertEquals(2, read("$orders/$order/finished-receipts")["remaining"].intValue())
        assertEquals(0, choice(order)["remaining"].intValue())
        val whole = "A etapa Montagem já tem as unidades do lote inteiro desta OS."
        assertEquals(whole, send(separation(order), mapOf("quantity" to 1), 409)["error"].stringValue())
        val unfinished = "A conferência passa do que a última etapa do roteiro concluiu"
        assertEquals("$unfinished: ela tem 2 unidades para conferir.", receive(order, 3, 409)["error"].stringValue())
        assertEquals(0, receive(order, 2)["remaining"].intValue())
        assertEquals("$unfinished: ela não tem unidade para conferir.", receive(order, 1, 409)["error"].stringValue())
        assertEquals(0, choice(order)["remaining"].intValue())
    }

    /**
     * R2-02: os kits a separar do Planejamento são os que a separação aceita. A OS de 5 kits montou 2 com as 8 Paredes que
     * recebeu: cabem mais 3; com mais 8 Paredes e outros 2 montados, cabe 1. A recusa diz o mesmo número.
     */
    @Test fun theKitsToSeparateAreTheOnesTheSeparationAccepts() {
        publish()
        opening(8)
        val order = released(5)
        report(order, 1, 0, 2)
        assertEquals(3, choice(order)["remaining"].intValue())
        val more = send(separation(order), mapOf("quantity" to 4), 409)["error"].stringValue()
        assertEquals("A etapa Montagem só recebe mais 3 unidades nesta OS.", more)
        found(8)
        report(order, 1, 0, 2)
        assertEquals(1, choice(order)["remaining"].intValue())
        val one = send(separation(order), mapOf("quantity" to 2), 409)["error"].stringValue()
        assertEquals("A etapa Montagem só recebe mais 1 unidade nesta OS.", one)
    }

    /**
     * R2-09: a OS de 4 kits encerrada com 1 conferido, 1 embalado e não conferido, 1 perdido na Embalagem e 1 parado nela. O
     * saldo da conferência diz o que o roteiro produziu (2 embalados) além dos conferidos e dos perdidos: só 1 não foi produzido.
     */
    @Test fun aClosedOrderTellsTheProducedFromTheNotProduced() {
        publish()
        opening(16)
        val order = released(4)
        report(order, 1, 0, 4)
        report(order, 1, 1, 2, lost = 1)
        receive(order, 1)
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        val totals = read("$orders/$order/finished-receipts")
        assertEquals(listOf(1L, 2L, 1L, 2L), listOf("received", "remaining", "lost", "produced").map { totals[it].longValue() })
        // A encerrada sai da separação; a liberada depois dela, sem peça nem apontamento, oferece o lote inteiro.
        assertEquals(2, choice(released(2))["remaining"].intValue())
    }

    /**
     * R1-07, decisão de 11/12/2026: a remessa por kit leva as Paredes prontas que a OS guarda, como os kits conferidos. A OS de 3
     * kits recebeu do Estoque as 12 Paredes; mandar 2 kits à Montagem externa passa 8 delas a "Usadas na montagem" e deixa 4
     * reservadas. O terceiro devolve os 2, a OS monta, embala e confere o 3º e encerra: nenhuma Parede volta ao livre como
     * "Sobra da OS".
     */
    @Test fun kitsSentToAPartnerTakeTheOrdersReadyParts() {
        publish()
        opening(12)
        val order = released(3)
        assertEquals(listOf(12L, 12L, 0L, 0L, 0L), stock())
        val shipment = "$units/outsourcing/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to order, "contractUnit" to "kit", "quantity" to 2, "partner" to "Montagem externa", "unitPrice" to "2")
        send(shipment, lot + ("date" to "2026-11-26"))
        assertEquals(listOf(4L, 4L, 0L, 8L, 0L), stock())
        send("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 2, "lost" to 0, "note" to "Entregues"))
        assertEquals(listOf(4L, 4L, 0L, 8L, 0L), stock())
        // T2-09: os 2 kits mandados levaram as Paredes deles e saíram da Montagem, que fica com 1 kit.
        assertEquals(listOf("1", "0"), assembly(order))
        report(order, 1, 0, 2, status = 409)
        report(order, 1, 0, 1)
        report(order, 1, 1, 1)
        receive(order, 1)
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
    }

    /**
     * T2-09 (a OS-0004 do terceiro dia): a OS de 5 kits sem roteiro do produto tem as Paredes de todos prontas. A Montagem externa
     * recebe 2 kits, devolve 1, perde 1, recebe 1 de complemento e o devolve: 3 kits levaram Paredes, e o perdido lá não volta a
     * ser kit. "Por conferir" fica em 2, a conferência de 3 é recusada com o motivo, e o saldo do produto fica com os 4 que existem.
     */
    @Test fun aKitLostAtThePartnerIsNotLeftToCheck() {
        publish(steps = emptyList())
        opening(20)
        val order = released(5)
        val shipment = dispatch(order, mapOf("contractUnit" to "kit", "quantity" to 2))
        back(shipment, returned = 1, lost = 1)
        send("$shipment/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-12-12", "quantity" to 1, "note" to "Reposição"))
        back(shipment, returned = 1)
        assertEquals(listOf(8L, 8L, 0L, 12L, 0L), stock())
        val totals = read("$orders/$order/finished-receipts")
        assertEquals(listOf(2L, 2L), listOf("received", "checkable").map { totals[it].longValue() })
        val refusal = receive(order, 3, 409)["error"].stringValue()
        assertEquals("$UNFINISHED e não foi ao terceiro: ela tem 2 unidades para conferir.", refusal)
        val checked = receive(order, 2)
        assertEquals(listOf(4L, 0L), listOf(checked["stock"].longValue(), checked["checkable"].longValue()))
        assertEquals(listOf(0L, 0L, 0L, 20L, 0L), stock())
    }

    /**
     * Validação dos achados 7 e 8 do manual: a OS de 3 unidades manda 2 ao terceiro, que devolve 1 e perde 1, e monta a 3ª. A da
     * fábrica fica por conferir com o lote ainda aberto, com o complemento no terceiro e depois da volta dele; a Montagem não
     * fica negativa, e a unidade montada e não conferida aparece como produzida.
     */
    @Test fun aLossAtThePartnerDoesNotHideTheUnitTheFactoryMade() {
        publish()
        opening(12)
        val order = released(3)
        val shipment = dispatch(order, mapOf("contractUnit" to "kit", "quantity" to 2))
        back(shipment, returned = 1, lost = 1)
        report(order, 1, 0, 1)
        report(order, 1, 1, 1)
        fun totals() = read("$orders/$order/finished-receipts").let { totals ->
            listOf("received", "checkable", "remaining", "produced", "partnerLost").map { totals[it].longValue() }
        }
        assertEquals(listOf(1L, 1L, 1L, 2L, 1L), totals())
        send("$shipment/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-12-12", "quantity" to 1, "note" to "Reposição"))
        assertEquals(listOf("0", "0"), assembly(order))
        assertEquals(listOf(1L, 1L, 2L, 2L, 1L), totals())
        back(shipment, returned = 1)
        assertEquals(listOf(2L, 1L, 1L, 3L, 1L), totals())
        receive(order, 1)
        assertEquals(listOf(3L, 0L, 0L, 3L, 1L), totals())
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 12L, 0L), stock())
    }

    /**
     * Achados 7, 8 e 13 do manual: a OS de 3 unidades tem 2 separadas e vai inteira ao terceiro, que devolve 2 e perde 1. A
     * Montagem não oferece as unidades de novo, a conferência interna e a correção para mais são recusadas, o Planejamento não
     * tem o que separar, a perda aparece no resumo, as Paredes das 2 separadas saem uma vez só e a OS encerra.
     */
    @Test fun separatedKitsMountedByAPartnerCountOnce() {
        publish()
        opening(12)
        val other = released(1)
        val order = released(3)
        // As 12 prontas ficaram com as duas OS; a de 3 usa as dela na separação de 2 e deixa a 3ª para a peça própria.
        send(separation(order), mapOf("quantity" to 2))
        val first = dispatch(order, mapOf("contractUnit" to "kit", "quantity" to 2))
        assertEquals(listOf("0", "0"), assembly(order))
        val excess = mapOf("contractUnit" to "kit", "quantity" to 2, "orderId" to order, "partner" to "Montagens Rápidas")
        refused(
            "$units/outsourcing/${UUID.randomUUID()}",
            "Quantidade acima do que a OS ainda pode mandar a terceiros: até 1 produto",
            excess + mapOf("unitPrice" to "2", "date" to "2026-12-12"),
        )
        val second = dispatch(order, mapOf("contractUnit" to "kit", "quantity" to 1))
        back(first, returned = 1, lost = 1)
        back(second, returned = 1)
        assertEquals(listOf("0", "0"), assembly(order))
        report(order, 1, 0, 1, status = 409)
        receive(order, 1, 409)
        assertEquals(listOf(2, 0), listOf(checked(order).single(), choice(order)["remaining"].intValue()))
        val totals = read("$orders/$order/finished-receipts")
        val expected = mapOf("received" to 2L, "remaining" to 0L, "lost" to 0L, "partnerLost" to 1L, "checkable" to 0L)
        assertEquals(expected, expected.keys.associateWith { totals[it].longValue() })
        val line = read("$orders/$order/receipt-lines").values().first()
        val raised = mapOf("receiptId" to line["id"].stringValue(), "revision" to line["revision"].intValue(), "counted" to 2)
        send("$orders/$order/corrections/${UUID.randomUUID()}", raised + ("reason" to "Contagem"), 409)
        send("$first/closure/${UUID.randomUUID()}")
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(4L, 4L, 0L, 8L), stock().take(4))
        assertEquals(1, choice(other)["remaining"].intValue())
    }

    /**
     * A OS que perdeu o corte inteiro não recebe reserva das Paredes que chegam: a separação as tira do saldo livre, e essas
     * unidades também vão ao terceiro na etapa do produto.
     */
    @Test fun partsSeparatedFromFreeStockGoToAPartner() {
        publish()
        val order = released(5)
        report(order, 0, 0, 0, lost = 20)
        opening(20)
        assertEquals(listOf(20L, 0L, 20L), stock().take(3))
        send(separation(order), mapOf("quantity" to 5))
        val lot = mapOf("contractUnit" to "kit", "stepIndex" to 0, "quantity" to 3)
        dispatch(order, lot)
        assertEquals(listOf("2", "2"), assembly(order))
        refused(
            "$units/outsourcing/${UUID.randomUUID()}",
            "Quantidade acima do que espera na etapa Montagem desta OS: até 2 produtos",
            lot + mapOf("orderId" to order, "partner" to "Montagens Rápidas", "unitPrice" to "2", "date" to "2026-12-12"),
        )
    }

    /**
     * As 3 unidades vão ao terceiro sem Parede pronta, e ele as monta com as peças dele: devolve 2 e perde 1. A separação de 2,
     * feita depois com as Paredes livres, passa pela Montagem sem registrar a perda dele; as 2 são conferidas e a OS encerra.
     */
    @Test fun aLossOfThePartnersOwnUnitsStaysOutOfTheSeparation() {
        publish()
        val order = released(6)
        val shipment = dispatch(order, mapOf("contractUnit" to "kit", "quantity" to 3))
        back(shipment, returned = 2, lost = 1)
        send("$shipment/closure/${UUID.randomUUID()}")
        report(order, 0, 0, 0, lost = 24)
        opening(8)
        send(separation(order), mapOf("quantity" to 2))
        fun separated() = choice(order)["separations"].values().single().let { listOf(it["consumed"].intValue(), it["lost"].intValue()) }
        report(order, 1, 0, 1)
        assertEquals(listOf(0, 0), separated())
        report(order, 1, 0, 1)
        report(order, 1, 1, 2)
        assertEquals(listOf(0, 0), separated())
        receive(order, 2)
        assertEquals(listOf(2, 0), separated())
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
    }

    /**
     * O complemento repõe a perda do terceiro com as unidades separadas que ainda esperam na etapa do produto: das 5 separadas, 4
     * vão à Montagem externa, que devolve 1 e perde 3; só a 5ª espera, e o complemento de 2 passa dela.
     */
    @Test fun aSupplementTakesTheSeparatedKitsThatWaitInTheStep() {
        publish()
        val order = released(5)
        report(order, 0, 0, 0, lost = 20)
        opening(20)
        send(separation(order), mapOf("quantity" to 5))
        val shipment = dispatch(order, mapOf("contractUnit" to "kit", "stepIndex" to 0, "quantity" to 4))
        back(shipment, returned = 1, lost = 3)
        assertEquals(listOf("1", "1"), assembly(order))
        fun supplement(quantity: Int) = mapOf("date" to "2026-12-12", "quantity" to quantity, "note" to "Reposição")
        refused(
            "$shipment/supplements/${UUID.randomUUID()}",
            "O complemento passa do que espera na etapa Montagem desta OS: até 1 produto",
            supplement(2),
        )
        send("$shipment/supplements/${UUID.randomUUID()}", supplement(1))
        assertEquals(listOf("0", "0"), assembly(order))
    }

    /**
     * Achado 9 do manual (decisão de 22/12/2026: o material da etapa feita fora é do terceiro; a fábrica consome o das etapas
     * antes e depois): o terceiro faz só a Montagem das 2 unidades separadas e devolve 1, que segue para a Embalagem da fábrica;
     * a perdida lá sai da separação. A unidade embalada é conferida e a OS encerra.
     */
    @Test fun thePartnerDoesOneStepOfTheProductAndTheFactoryTheNext() {
        publish()
        opening(8)
        val order = released(2)
        send(separation(order), mapOf("quantity" to 2))
        val choices = read("$units/outsourcing/orders").values().single()
        assertEquals(listOf("Montagem", "Embalagem"), choices["productSteps"].values().map { it.stringValue() })
        val shipment = dispatch(order, mapOf("contractUnit" to "kit", "stepIndex" to 0, "quantity" to 2))
        assertEquals("Casinha · Montagem", read(shipment)["piece"].stringValue())
        assertEquals(listOf("0", "0"), assembly(order))
        assertEquals(listOf(0L, 0L, 0L, 8L), stock().take(4))
        back(shipment, returned = 1, lost = 1)
        // A devolvida não entra pronta no estoque: espera na Embalagem.
        val before = read("$orders/$order/finished-receipts")
        assertEquals(listOf(0L, 0L, 1L), listOf("stock", "checkable", "partnerLost").map { before[it].longValue() })
        report(order, 1, 0, 1, status = 409)
        report(order, 1, 1, 2, status = 409)
        report(order, 1, 1, 1)
        assertEquals(0L, receive(order, 1)["remaining"].longValue())
        assertEquals(listOf(2, 0), listOf(checked(order).single(), choice(order)["remaining"].intValue()))
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(0L, 0L, 0L, 8L), stock().take(4))
    }

    /**
     * T2-09, o vizinho por peça: sem roteiro do produto, o terceiro corta as 8 Paredes da OS de 2 kits e perde 4 (a perda dele é
     * perda da etapa). As outras 4 fecham 1 kit: "Por conferir" é 1, e conferir 2 é recusado.
     */
    @Test fun aPieceLostAtThePartnerLeavesTheKitsItCompletes() {
        publish(steps = emptyList())
        val order = released(2)
        val shipment = dispatch(order, mapOf("contractUnit" to "piece", "pieceIndex" to 0, "stepIndex" to 0, "quantity" to 8))
        back(shipment, returned = 4, lost = 4)
        assertEquals(1L, read("$orders/$order/finished-receipts")["checkable"].longValue())
        assertEquals("$UNFINISHED: ela tem 1 unidade para conferir.", receive(order, 2, 409)["error"].stringValue())
        assertEquals(0L, receive(order, 1)["checkable"].longValue())
    }

    /**
     * Terceiro dia, T2-11 (decisão do usuário: deixar refazer a recontagem): a conferência de 4 kits tem 3 vendidos. Recontada
     * para 0 por engano, abre divergência, que retém o saldo. Recontada de novo para 4 com motivo, a divergência fecha sem mexer
     * no saldo, e a repetição devolve o mesmo. Recontada para 2, abre outra; refeita para 3, a nova substitui a aberta e se
     * aplica. Aplicada, a conferência segue a revisão nova, e a recontagem velha é recusada.
     */
    @Test fun aWrongRecountIsRedoneWhileTheDivergenceIsOpen() {
        publish(steps = emptyList())
        opening(16)
        val order = released(4)
        val receipt = UUID.randomUUID()
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 4))
        sell(3)
        val corrections = "$orders/$order/corrections"
        fun recount(key: UUID, revision: Int, counted: Int, reason: String, status: Int = 200) = send(
            "$corrections/$key",
            mapOf("receiptId" to receipt, "revision" to revision, "counted" to counted, "reason" to reason),
            status,
        )
        val wrong = UUID.randomUUID()
        assertEquals("pending", recount(wrong, 0, 0, "Contei errado")["state"].stringValue())
        assertEquals(3L, read("$orders/$order/finished-receipts")["missing"].longValue())
        val back = UUID.randomUUID()
        repeat(2) {
            val closed = recount(back, 0, 4, "Eram 4 mesmo")
            val shown = listOf("id", "state", "resolution").map { closed[it].stringValue() }
            assertEquals(listOf(wrong.toString(), "replaced", "Eram 4 mesmo"), shown)
        }
        val totals = read("$orders/$order/finished-receipts")
        assertEquals(listOf(true, 1L), listOf(totals["missing"].isNull, totals["stock"].longValue()))
        refused("$corrections/$wrong/resolution", REDONE, mapOf("reason" to "Baixa"))
        val short = UUID.randomUUID()
        assertEquals("pending", recount(short, 0, 2, "Faltam 2")["state"].stringValue())
        val redone = recount(UUID.randomUUID(), 0, 3, "Falta 1")
        assertEquals(listOf("applied", "4", "3"), listOf("state", "prior", "counted").map { redone[it].asString() })
        val states = read("$orders/corrections?order=$order")["items"].values().map { it["state"].stringValue() + " " + it["resolution"] }
        assertEquals(listOf("applied null", "replaced \"Falta 1\"", "replaced \"Eram 4 mesmo\""), states)
        val after = read("$orders/$order/finished-receipts")
        assertEquals(listOf(3L, 0L), listOf(after["received"].longValue(), after["stock"].longValue()))
        val stale = recount(UUID.randomUUID(), 0, 2, "Velha", 409)["error"].stringValue()
        assertEquals("Esta conferência já foi corrigida; consulte a revisão atual.", stale)
        val same = recount(UUID.randomUUID(), 1, 3, "Igual", 409)["error"].stringValue()
        assertEquals("A quantidade recontada é igual à vigente desta conferência.", same)
        // T1-18: o Histórico de acessos diz a OS, a conferência e de quanto para quanto, com o motivo; a repetição não grava.
        val number = read("$orders/$order")["number"].longValue()
        assertEquals(
            listOf(
                "production.recount OS $number/4->0 unidades · Contei errado",
                "production.recount.replace OS $number/4->0 unidades · Eram 4 mesmo",
                "production.recount OS $number/4->2 unidades · Faltam 2",
                "production.recount.replace OS $number/4->2 unidades · Falta 1",
                "production.recount OS $number/4->3 unidades · Falta 1",
            ),
            audits(order, receipt),
        )
    }

    /**
     * Terceiro dia, T1-18: a recontagem que o saldo não cobre e a conciliação dela entram no Histórico de acessos, com a OS, a
     * conferência (o id dela no alvo) e de quanto para quanto, e o motivo de cada uma.
     */
    @Test fun theRecountAndItsReconciliationGoToTheAccessHistory() {
        publish(steps = emptyList())
        opening(12)
        val order = released(3)
        val receipt = UUID.randomUUID()
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 2))
        sell(1)
        val correction = "$orders/$order/corrections/${UUID.randomUUID()}"
        val held = send(correction, mapOf("receiptId" to receipt, "revision" to 0, "counted" to 0, "reason" to "Caixas vazias"))
        assertEquals("pending", held["state"].stringValue())
        receive(order, 1)
        repeat(2) { send("$correction/resolution", mapOf("reason" to "Kit conferido depois")) }
        val number = read("$orders/$order")["number"].longValue()
        val recounted = "production.recount OS $number/2->0 unidades · Caixas vazias"
        val resolved = "production.recount.resolve OS $number/2->0 unidades · Kit conferido depois"
        assertEquals(listOf(recounted, resolved), audits(order, receipt))
    }

    /**
     * A1 (21/12/2026): a separação de 2 kits passou pela Montagem e pela Embalagem, e a conferência dos 2 foi recontada para 1.
     * O kit separado sem conferência segura o encerramento, e não há etapa onde apontar a perda dele. A conferência aponta a perda
     * (0 conferidas e 1 perdida): "Por conferir" zera, a separação fica consumida, as Paredes do kit perdido seguem usadas e a OS
     * encerra; a OS encerrada separa a perda depois do roteiro do produzido e não recebido. A repetição da chave não perde de
     * novo, e a mesma chave com outro número é recusada. O Histórico de acessos diz a OS e quantas.
     */
    @Test fun aKitLostAfterTheRouteLetsTheOrderClose() {
        publish()
        opening(8)
        val order = released(2)
        send(separation(order), mapOf("quantity" to 2))
        report(order, 1, 0, 2)
        report(order, 1, 1, 2)
        val receipt = UUID.randomUUID()
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 2))
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 1, "reason" to "Caixa vazia")
        assertEquals("applied", send("$orders/$order/corrections/${UUID.randomUUID()}", recount)["state"].stringValue())
        val closure = "$orders/$order/closure"
        val reason = mapOf("reason" to "Lote encerrado")
        val held = "Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda"
        refused(closure, held, reason)
        val open = read("$orders/$order/finished-receipts")
        assertEquals(listOf(1L, 0L, 1L), listOf("checkable", "finishedLost", "remaining").map { open[it].longValue() })
        assertTrue(open["finishedLossAllowed"].booleanValue())
        val loss = "$orders/$order/finished-receipts/${UUID.randomUUID()}"
        repeat(2) {
            val totals = send(loss, mapOf("quantity" to 0, "lost" to 1))
            val shown = listOf("received", "checkable", "finishedLost", "remaining", "lost").map { totals[it].longValue() }
            assertEquals(listOf(1L, 0L, 1L, 0L, 0L), shown)
        }
        refused(loss, "Confira a liberação, o saldo da OS e o lote informado", mapOf("quantity" to 0, "lost" to 2))
        val consumed = choice(order)["separations"].values().single()
        assertEquals(listOf(2, 1), listOf(consumed["consumed"].intValue(), consumed["lost"].intValue()))
        send(closure, reason)
        assertEquals(listOf(0L, 0L, 0L, 8L, 0L), stock())
        val closed = read("$orders/$order/finished-receipts")
        val totals = listOf("received", "remaining", "lost", "finishedLost", "produced").map { closed[it].longValue() }
        assertEquals(listOf(1L, 0L, 0L, 1L, 2L), totals)
        val number = read("$orders/$order")["number"].longValue()
        val audited = db.queryForList(
            "select reason from access_audit where action='production.finished.loss' and target=?",
            String::class.java,
            "$plant/$order",
        )
        assertEquals(listOf("OS $number: perda de 1 unidades depois do roteiro"), audited)
    }

    /**
     * A1, decisão 2: conferidas e perdidas cabem juntas no "Por conferir"; a recusa diz quantas ele tem. A conferência e a perda
     * na mesma chave entram juntas.
     */
    @Test fun aLossAfterTheRouteFitsTheKitsToCheck() {
        publish()
        opening(12)
        val order = released(3)
        report(order, 1, 0, 3)
        report(order, 1, 1, 3)
        receive(order, 1)
        val beyond = "A perda passa do que terminou o roteiro sem conferência: ela tem 2 unidades para conferir"
        refused("$orders/$order/finished-receipts/${UUID.randomUUID()}", beyond, mapOf("quantity" to 2, "lost" to 1))
        val both = send("$orders/$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1, "lost" to 1))
        assertEquals(listOf(2L, 0L, 1L), listOf("received", "checkable", "finishedLost").map { both[it].longValue() })
    }

    /** A1, decisão 1: sem roteiro do produto, a unidade se forma na conferência, e a conferência não aponta perda. */
    @Test fun aLossAfterTheRouteNeedsTheProductRoute() {
        publish(steps = emptyList())
        opening(4)
        val loose = released(1)
        assertFalse(read("$orders/$loose/finished-receipts")["finishedLossAllowed"].booleanValue())
        val refusal = send("$orders/$loose/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 0, "lost" to 1), 400)
        assertEquals(Text.sentence("A perda depois do roteiro exige o roteiro do produto na ficha"), refusal["error"].stringValue())
    }

    /**
     * A1, ADR 0010: a perda corre contra uma rival e contra a repetição dela. Com 1 unidade para conferir, só uma de duas
     * perdas de chaves diferentes passa; a mesma chave duas vezes perde uma vez só.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/finished-receipts/{requestId}")
    fun aLossAfterTheRouteIsRecordedOnce() {
        publish()
        opening(16)
        val loss = json.writeValueAsString(mapOf("quantity" to 0, "lost" to 1))
        fun losing(order: UUID, key: UUID = UUID.randomUUID()) = Command(HttpMethod.PUT, "$orders/$order/finished-receipts/$key", loss)
        val rivals = released(2)
        report(rivals, 1, 0, 2)
        report(rivals, 1, 1, 2)
        receive(rivals, 1)
        assertEquals(listOf(200, 409), mvc.race(admin, losing(rivals), losing(rivals)))
        assertEquals(1L, read("$orders/$rivals/finished-receipts")["finishedLost"].longValue())
        val repeated = released(2)
        report(repeated, 1, 0, 2)
        report(repeated, 1, 1, 2)
        val twice = losing(repeated)
        assertEquals(listOf(200, 200), mvc.race(admin, twice, twice))
        val totals = read("$orders/$repeated/finished-receipts")
        assertEquals(listOf(1L, 1L), listOf(totals["finishedLost"].longValue(), totals["checkable"].longValue()))
    }

    /** As correções da conferência [receipt] no Histórico de acessos, da mais antiga à mais nova: ação, alvo sem os ids e motivo. */
    private fun audits(order: UUID, receipt: UUID): List<String> = db.queryForList(
        "select action,target,reason from access_audit where target like ? order by id",
        "$plant/$order/$receipt/%",
    ).map { "${it["action"]} ${it["target"].toString().split('/').drop(3).joinToString("/")} · ${it["reason"]}" }

    /**
     * Sem roteiro do produto, a peça separada conta uma vez só: a OS de 2 unidades recebeu do Estoque as 4 Paredes de 1, e a
     * separação de 1 unidade tira essas mesmas 4. "Por conferir" segue em 1, e conferir 2 é recusado.
     */
    @Test fun aSeparationOfTheOrdersOwnPartsDoesNotAddAUnitToCheck() {
        publish(steps = emptyList())
        opening(4)
        val order = released(2)
        assertEquals(1L, read("$orders/$order/finished-receipts")["checkable"].longValue())
        send(separation(order), mapOf("quantity" to 1))
        assertEquals(1L, read("$orders/$order/finished-receipts")["checkable"].longValue())
        assertEquals("$UNFINISHED: ela tem 1 unidade para conferir.", receive(order, 2, 409)["error"].stringValue())
        val checked = receive(order, 1)
        assertEquals(listOf(1L, 0L), listOf(checked["stock"].longValue(), checked["checkable"].longValue()))
        assertEquals(listOf(0L, 0L, 0L, 4L, 0L), stock())
    }

    /** A recontagem segue a mesma conta: com as peças de 1 unidade, separadas e conferidas, corrigir de 1 para 2 é recusado. */
    @Test fun aRecountDoesNotAddTheSeparatedUnitTwice() {
        publish(steps = emptyList())
        opening(4)
        val order = released(2)
        send(separation(order), mapOf("quantity" to 1))
        val receipt = UUID.randomUUID()
        send("$orders/$order/finished-receipts/$receipt", mapOf("quantity" to 1))
        val more = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 2, "reason" to "Recontagem")
        val beyond = "A correção passa do que a última etapa do roteiro terminou: as conferências somariam 2 de no máximo 1 unidades"
        refused("$orders/$order/corrections/${UUID.randomUUID()}", "$beyond. Aponte antes a produção que falta", more)
        assertEquals(1L, read("$orders/$order/finished-receipts")["stock"].longValue())
    }

    /** A venda de [kits] da Casinha no WhatsApp da fábrica, que os reserva no saldo do produto. */
    private fun sell(kits: Int) {
        mvc.patch("$units/costs/channels/whatsapp") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"active":true}"""
        }.andExpect { status { isOk() } }
        val sale = mapOf("date" to "2026-12-12", "productId" to house, "quantity" to kits, "unitPrice" to "10", "channel" to "WhatsApp")
        send("$units/sales/${UUID.randomUUID()}", sale + ("channelId" to "whatsapp"))
    }

    private companion object {
        const val REDONE = "A recontagem foi refeita, e esta divergência já está fechada"
        const val UNFINISHED = "A conferência passa do que a última etapa do roteiro concluiu"
        const val KEPT = "A OS-0001 guarda peças destas: separe os produtos dela no Planejamento ou encerre-a, e a sobra fica livre"
        const val USED = "A etapa Montagem já usou unidades desta separação: estorne os apontamentos dela antes de cancelar"
    }
}
