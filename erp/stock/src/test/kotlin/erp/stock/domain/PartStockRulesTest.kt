package erp.stock.domain

import erp.engineering.api.CatalogEntry
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedOutput
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.shared.kernel.DomainError
import erp.shared.kernel.Page
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.adapters.web.StockJson
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.OrderParts
import erp.stock.api.production.PartHolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.util.UUID

/** Saldo e lançamentos manuais de peças, sem banco. */
@Tag("unit")
class PartStockRulesTest {
    private fun id() = UUID.randomUUID()
    private val part = UUID.randomUUID()
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .addModule(StockJson().partEntries()).keyedEnums().build()

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private val noStages = StagedStock(emptyList(), emptyMap(), costs = true)

    private fun move(kind: PartMoveKind, quantity: Int, origin: UUID? = null, id: UUID = UUID.randomUUID()) =
        PartMove(id, part, kind, quantity, "Inventário", origin)

    private fun event(move: PartMove, physical: Int, reserved: Int) =
        PartEvent(move.id, part, move.kind, move.quantity, physical, reserved, move.reason, move.origin)

    /** Volta ao 10/10, 3.3: o saldo de uma peça soma o roteiro e os movimentos e desconta o que as separações montaram. */
    @Test fun aPartBalanceAddsTheRoutingAndManualMovesAndTakesWhatSeparationsUsed() {
        val balance = PartBalances.of(completed = 40, manual = PartBalance(5, 2), used = 12, separating = 8)
        assertEquals(PartBalance(33, 10), balance)
        assertEquals(23, balance.free)
        assertEquals(PartBalance(0, 0), PartBalances.of(null, null, null, null))
        assertEquals(PartBalance(7, 0), PartBalances.of(7, null, null, null))
    }

    /** As montadas pela conferência das OS saem do físico como as das separações (defeito do manual: contavam duas vezes). */
    @Test fun theBalancesJoinEveryReading() {
        val manual = id()
        val separated = id()
        val outside = id()
        val all = PartBalances.all(
            mapOf(part to OrderParts(10, 3), outside to OrderParts(5)),
            mapOf(manual to PartBalance(3, 1)),
            mapOf(separated to AssemblyEffect(2, 1), part to AssemblyEffect(4, 2)),
            setOf(part, manual, separated),
        )
        assertEquals(mapOf(part to PartBalance(3, 2), manual to PartBalance(3, 1), separated to PartBalance(-2, 1)), all)
        assertEquals(mapOf(outside to PartBalance(5, 0)), PartBalances.all(mapOf(outside to OrderParts(5)), emptyMap(), emptyMap(), null))
    }

    /**
     * O detalhe separa o físico pela origem: produzidas nas OS (concluídas e o excedente, menos o estorno dele), inventário e
     * ajustes, e o que a montagem usou (separações, conferência das OS e lançamentos de montagem, menos os estornos deles).
     * Sempre físico = produzidas + ajustes - montadas.
     */
    @Test fun aPartDetailSplitsWhereThePhysicalCameFrom() {
        val history = Page(emptyList<PartEntry>(), null)
        val uses = listOf(PartUse(id(), "Vila Natalina 1", 2))
        val manual = listOf(
            PartMoveTotal(PartMoveKind.OPENING, null, 20, 0),
            PartMoveTotal(PartMoveKind.RESERVE, null, 0, 3),
            PartMoveTotal(PartMoveKind.ASSEMBLY, null, -6, 0),
            PartMoveTotal(PartMoveKind.REVERSAL, PartMoveKind.ASSEMBLY, 2, 0),
            PartMoveTotal(PartMoveKind.ASSEMBLE_RESERVED, null, -2, -2),
            PartMoveTotal(PartMoveKind.LOSS, null, -1, 0),
            PartMoveTotal(PartMoveKind.REVERSAL, PartMoveKind.LOSS, 1, 0),
            PartMoveTotal(PartMoveKind.EXCESS, null, 6, 0),
            PartMoveTotal(PartMoveKind.REVERSAL, PartMoveKind.EXCESS, -2, 0),
        )
        val sheets = PartSheets(mapOf(part to uses), mapOf(part to listOf("Corte")))
        val orders = OrderParts(completed = 30, assembled = 4)
        val detail = PartDetail.of(CatalogEntry(part, "CH-A", "Chalé A"), orders, manual, AssemblyEffect(5, 10), sheets, noStages, history)
        val expected = PartDetail(part, "CH-A", "Chalé A", 34, 20, 15, 39, 11, 28, uses, history, null, emptyList(), listOf("Corte"), true)
        assertEquals(expected, detail)
        assertEquals(detail.physical, detail.produced + detail.adjusted - detail.assembled)
        assertEquals(
            """{"partId":"$part","code":"CH-A","name":"Chalé A","produced":34,"adjusted":20,"assembled":15,"physical":39,""" +
                """"reserved":11,"free":28,"usedIn":[{"productId":"${uses[0].productId}","productName":"Vila Natalina 1",""" +
                """"perKit":2}],"history":{"items":[],"next":null},"averageCost":null,"stages":[],"stageNames":["Corte"],""" +
                """"showsCosts":true,"offered":0,"holders":[]}""",
            json.writeValueAsString(detail),
        )
        val empty = PartDetail.of(
            CatalogEntry(part, "CH-A", "Chalé A"),
            null,
            emptyList(),
            null,
            PartSheets(emptyMap(), emptyMap()),
            noStages,
            history,
        )
        val none = PartDetail(part, "CH-A", "Chalé A", 0, 0, 0, 0, 0, 0, emptyList(), history, null, emptyList(), emptyList(), true)
        assertEquals(none, empty)
    }

    /**
     * R2-07, decisão de 11/12/2026: as peças dos kits separados que o roteiro do produto tomou ([OrderParts.separated]) saem da
     * reserva da separação para as usadas na montagem, no saldo e no detalhe; o livre não muda.
     */
    @Test fun partsOfSeparatedKitsTheRouteTookAreUsedNotReserved() {
        val taken = OrderParts(completed = 12, separated = 4)
        val separation = AssemblyEffect(used = 0, reserved = 8)
        assertEquals(mapOf(part to PartBalance(8, 4)), PartBalances.all(mapOf(part to taken), emptyMap(), mapOf(part to separation), null))
        val staged = StagedStock(emptyList(), emptyMap(), costs = false)
        val sheets = PartSheets(emptyMap(), emptyMap())
        val entry = CatalogEntry(part, "CH-A", "Chalé A")
        val shown = PartDetail.of(entry, taken, emptyList(), separation, sheets, staged, Page(emptyList(), null))
        assertEquals(listOf(8L, 4L, 4L, 4L), listOf(shown.physical, shown.reserved, shown.free, shown.assembled))
    }

    /**
     * As que as OS abertas guardam só reservam o que resta no estoque: das 8 guardadas, 6 já saíram antes da regra de 30/12/2026
     * (separadas para outra OS), e as 2 que restam ficam reservadas. O livre nunca fica negativo por elas.
     */
    @Test fun heldPartsAlreadyTakenReserveOnlyWhatIsLeft() {
        val balance = PartBalances.of(completed = 8, manual = null, used = 0, separating = 6, held = 8)
        assertEquals(PartBalance(8, 8, unbacked = 6), balance)
        assertEquals(listOf(0L, 2L, 0L), listOf(balance.free, balance.backed(8), balance.backed(5)))
        assertEquals(PartBalance(0, 0, unbacked = 8), PartBalances.of(8, null, 8, null, held = 8))
        assertEquals(PartBalance(8, 8), PartBalances.of(8, null, null, null, held = 8))
    }

    /**
     * ADR 0055: das 30 que a OS guarda, o ajuste tirou 10. As 30 seguem reservadas, no saldo e no detalhe, e as livres ficam em -10.
     * As que a separação já tinha levado continuam fora da reserva, e um ajuste desfeito por outro não deixa falta.
     */
    @Test fun partsWrittenOffByAnAdjustmentStayReservedForTheOrders() {
        val short = PartBalances.of(completed = 30, manual = PartBalance(-10, writtenOff = 10), used = null, separating = null, held = 30)
        assertEquals(PartBalance(20, 30), short)
        assertEquals(-10, short.free)
        val separated = PartBalances.of(completed = 8, manual = PartBalance(-1, writtenOff = 1), used = 0, separating = 6, held = 8)
        assertEquals(PartBalance(7, 8, unbacked = 6), separated)
        assertEquals(PartBalance(30, 30), PartBalances.of(30, PartBalance(0, writtenOff = 10), null, null, held = 30))
        val held = OrderParts(completed = 30, holders = listOf(PartHolder(UUID(0, 12), 12, 30)))
        val ready = PartStageTotal(part, null, -10, 0, 0, writtenOff = 10)
        val staged = StagedStock(listOf(ready, ready.copy(partId = id(), writtenOff = 99)), emptyMap(), costs = false)
        val manual = listOf(PartMoveTotal(PartMoveKind.ADJUST, null, -10, 0))
        val sheets = PartSheets(emptyMap(), emptyMap())
        val shown = PartDetail.of(CatalogEntry(part, "CH-A", "Chalé A"), held, manual, null, sheets, staged, Page(emptyList(), null))
        assertEquals(listOf(20L, 30L, -10L, 0L), listOf(shown.physical, shown.reserved, shown.free, shown.offered))
        assertEquals(listOf(30L), shown.holders.map { it.quantity })
    }

    /**
     * A2-26 (dia na fábrica): as que as OS abertas guardam ficam reservadas, no saldo e no detalhe; o detalhe diz quantas
     * livres a reserva automática oferece: as que os movimentos de pronta trouxeram menos as da reserva manual e as já dadas, nunca as do lote de uma
     * OS, e nunca menos de zero.
     */
    @Test fun heldPartsAreReservedAndTheDetailSaysWhatIsOffered() {
        val held = OrderParts(completed = 30, holders = listOf(PartHolder(UUID(0, 12), 12, 5)))
        val manual = listOf(PartMoveTotal(PartMoveKind.OPENING, null, 10, 0), PartMoveTotal(PartMoveKind.RESERVE, null, 0, 2))
        val balances = PartBalances.all(mapOf(part to held), mapOf(part to PartBalance(10, 2)), emptyMap(), null)
        assertEquals(mapOf(part to PartBalance(40, 7, holders = mapOf(12L to 5L))), balances)
        val entry = CatalogEntry(part, "CH-A", "Chalé A")
        val sheets = PartSheets(emptyMap(), emptyMap())
        fun detail(ready: PartStageTotal): List<Long> {
            val staged = StagedStock(listOf(ready), emptyMap(), costs = false)
            val shown = PartDetail.of(entry, held, manual, null, sheets, staged, Page(emptyList(), null))
            return listOf(shown.physical, shown.reserved, shown.free, shown.offered)
        }
        assertEquals(listOf(40L, 7L, 33L, 3L), detail(PartStageTotal(part, null, 10, 2, 5)))
        assertEquals(listOf(40L, 7L, 33L, 0L), detail(PartStageTotal(part, null, 2, 2, 5)))
    }

    /**
     * O histórico diz qual OS recebeu ou mandou as peças: cada movimento de sistema ganha o número da OS dele; o manual, sem
     * OS, e o da OS que o mapa não traz ficam sem número, e o JSON não leva o campo.
     */
    @Test fun theHistoryNamesTheOrderOfEachSystemMove() {
        val (first, second, gone) = listOf(id(), id(), id())
        fun entry(kind: PartMoveKind, order: UUID?) = PartEntry(id(), part, kind, 5, 0, 5, "Motivo", null, false, orderId = order)
        val entries = listOf(entry(PartMoveKind.ALLOCATE, first), entry(PartMoveKind.OPENING, null), entry(PartMoveKind.EXCESS, second))
        val history = Page(entries + entry(PartMoveKind.GIVE_BACK, gone), "c1")
        val sheets = PartSheets(emptyMap(), emptyMap())
        val detail = PartDetail.of(CatalogEntry(part, "CH-A", "Chalé A"), null, emptyList(), null, sheets, noStages, history)
        assertEquals(setOf(first, second, gone), detail.orderIds())
        val numbered = detail.numbered(mapOf(first to 12L, second to 7L))
        assertEquals(listOf(12L, null, 7L, null), numbered.history.items.map { it.orderNumber })
        assertEquals("c1", numbered.history.next)
        assertEquals(entries.map { it.id }, numbered.history.items.take(entries.size).map { it.id })
        assertTrue(""""orderNumber":12""" in json.writeValueAsString(numbered.history.items[0]))
        assertFalse("orderNumber" in json.writeValueAsString(numbered.history.items[1]))
    }

    /** A2-28 (dia na fábrica): cada linha diz quando e quem lançou, e o estorno diz o que desfez; a pessoa só com `stock.data.people`. */
    @Test fun theHistorySaysWhenWhoAndWhatAReversalUndid() {
        val at = java.time.Instant.parse("2026-12-11T13:30:00Z")
        val undo = PartEntry(id(), part, PartMoveKind.REVERSAL, 2, -2, 0, "Lançado a mais", id(), false, createdAt = at)
        val history = Page(listOf(undo.copy(actorName = "Ana", originKind = PartMoveKind.GAIN)), null)
        val sheets = PartSheets(emptyMap(), emptyMap())
        val detail = PartDetail.of(CatalogEntry(part, "CH-A", "Chalé A"), null, emptyList(), null, sheets, noStages, history)
        val shown = json.writeValueAsString(detail.people(true).history.items.single())
        assertTrue(""""createdAt":"2026-12-11T13:30:00Z"""" in shown, shown)
        assertTrue(""""actorName":"Ana"""" in shown && """"originKind":"gain"""" in shown, shown)
        val hidden = detail.people(false).history.items.single()
        assertEquals(listOf<Any?>(null, PartMoveKind.GAIN, at), listOf(hidden.actorName, hidden.originKind, hidden.createdAt))
        assertFalse("actorName" in json.writeValueAsString(PartEntry(id(), part, PartMoveKind.GAIN, 1, 1, 0, "Achado", null, false)))
    }

    private fun sheet(product: UUID, name: String, version: Int, vararg lines: Pair<UUID?, Int>, output: PublishedOutput? = null) =
        ProductionSheet(
            PublishedProduct(product, name, name, version, output?.unitCode),
            lines.map { (part, perKit) -> PublishedPiece("Peça", perKit, listOf(RouteStep("Corte")), part) },
            emptyList(),
            emptyMap<String, Quantity>(),
            output,
        )

    /** As [sheets] como o catálogo: os cabeçalhos de todas as versões, e os corpos só das versões pedidas, anotadas em [asked]. */
    private fun uses(sheets: List<ProductionSheet>, active: Set<UUID>, asked: MutableList<Set<SheetVersion>> = mutableListOf()) =
        partSheets(sheets.map { it.product }, active) { versions ->
            asked += versions
            sheets.filter { SheetVersion(it.product.productId, it.product.version) in versions }
        }.uses

    /**
     * Foco de revisão 4: a peça usada em duas fichas aparece nos dois produtos, só pela versão vigente de cada um. O produto
     * cuja última versão virou produto intermediário sai, mesmo com a v1 de kit, e o produto desativado também; só os corpos das versões
     * escolhidas são lidos.
     */
    @Test fun partUsesKeepTheLatestVersionOfEachProduct() {
        val (chalet, casinha) = id() to id()
        val (vila1, vila2, byproduct) = Triple(id(), id(), id())
        val (turned, inactive) = id() to id()
        val material = PublishedOutput(id(), "M", "Material", id(), "kg")
        val sheets = listOf(
            sheet(vila1, "Vila Natalina 1", 2, chalet to 1, casinha to 2, null to 3),
            sheet(vila2, "Vila Natalina 2", 1, chalet to 1),
            sheet(byproduct, "Produto intermediário", 1, chalet to 9, output = material),
            sheet(vila1, "Vila Natalina 1", 1, chalet to 2),
            sheet(turned, "Vila Antiga", 1, chalet to 4, casinha to 4),
            sheet(turned, "Vila Antiga", 2, chalet to 4, output = material),
            sheet(inactive, "Vila Desativada", 1, chalet to 5, casinha to 5),
        )
        val asked = mutableListOf<Set<SheetVersion>>()
        val uses = uses(sheets, setOf(vila1, vila2, byproduct, turned), asked)
        assertEquals(listOf(setOf(SheetVersion(vila1, 2), SheetVersion(vila2, 1))), asked)
        assertEquals(setOf(chalet, casinha), uses.keys)
        assertEquals(listOf(PartUse(vila1, "Vila Natalina 1", 1), PartUse(vila2, "Vila Natalina 2", 1)), uses[chalet])
        assertEquals(listOf(PartUse(vila1, "Vila Natalina 1", 2)), uses[casinha])
    }

    /** A lista de peças e o "Usada em" seguem o alfabeto do português: "Árvore" antes de "Telhado"; sem saldo, a peça vem zerada. */
    @Test fun namesFollowThePortugueseAlphabet() {
        // Ids na ordem contrária à dos nomes: o desempate pelo id não esconde a ordem pelo nome.
        val (roof, tree) = UUID(0, 1) to UUID(0, 2)
        val uses = uses(listOf(sheet(roof, "Telhado", 1, part to 1), sheet(tree, "Árvore", 1, part to 2)), setOf(roof, tree))
        assertEquals(listOf(PartUse(tree, "Árvore", 2), PartUse(roof, "Telhado", 1)), uses[part])
        val rows = partRows(
            listOf(StockItemReference(roof, "T-1", "Telhado"), StockItemReference(tree, "A-1", "Árvore")),
            mapOf(tree to PartBalance(5, 2)),
            mapOf(roof to listOf(PartUse(tree, "Árvore", 1))),
            noStages,
        )
        assertEquals(
            listOf(
                PartStockRow(tree, "A-1", "Árvore", 5, 2, 3, emptyList(), null, emptyList()),
                PartStockRow(roof, "T-1", "Telhado", 0, 0, 0, listOf(PartUse(tree, "Árvore", 1)), null, emptyList()),
            ),
            rows,
        )
        assertEquals(
            """[{"partId":"$tree","code":"A-1","name":"Árvore","physical":5,"reserved":2,"free":3,"usedIn":[],""" +
                """"averageCost":null,"stages":[]},{"partId":"$roof","code":"T-1","name":"Telhado","physical":0,"reserved":0,""" +
                """"free":0,"usedIn":[{"productId":"$tree","productName":"Árvore","perKit":1}],"averageCost":null,"stages":[]}]""",
            json.writeValueAsString(rows),
        )
    }

    @Test fun movesApplyTheirEffectWithinFreeAndManualReserve() {
        val empty = ledgerOf(emptyList())
        val (opening, created) = empty.move(move(PartMoveKind.OPENING, 10), PartBalance())
        assertTrue(created)
        assertEquals(10 to 0, opening.physical to opening.reserved)
        assertEquals(PartMoveKind.OPENING, PartMoveKind.parse("opening"))
        assertThrows<DomainError.Invalid> { PartMoveKind.parse("Opening") }

        val ledger = ledgerOf(listOf(opening))
        val balance = PartBalance(10, 0)
        assertEquals(10L, balance.free)
        assertEquals(0 to 4, ledger.move(move(PartMoveKind.RESERVE, 4), balance).first.let { it.physical to it.reserved })
        assertEquals(-3 to 0, ledger.move(move(PartMoveKind.LOSS, 3), balance).first.let { it.physical to it.reserved })
        conflict { ledger.move(move(PartMoveKind.RESERVE, 11), balance) }
        conflict { ledger.move(move(PartMoveKind.LOSS, 11), balance) }
        val lack = conflict { ledger.move(move(PartMoveKind.RELEASE, 1), balance) }
        assertEquals("Reserva manual insuficiente: 0 reservadas, 1 pedida", lack.message)
        val short = conflict { ledger.move(move(PartMoveKind.ASSEMBLY, 12), PartBalance(10, 0)) }
        assertEquals("Saldo livre insuficiente: 10 livres, 12 pedidas", short.message)
        val single = conflict { ledger.move(move(PartMoveKind.ASSEMBLY, 2), PartBalance(1, 0)) }
        assertEquals("Saldo livre insuficiente: 1 livre, 2 pedidas", single.message)
        val one =
            conflict {
                ledgerOf(listOf(opening, event(move(PartMoveKind.RESERVE, 1), 0, 1))).move(move(PartMoveKind.RELEASE, 2), balance)
            }
        assertEquals("Reserva manual insuficiente: 1 reservada, 2 pedidas", one.message)
        conflict { ledger.move(move(PartMoveKind.OPENING, 1), balance) }

        val reserve = move(PartMoveKind.RESERVE, 4)
        val reserved = ledgerOf(listOf(opening, event(reserve, 0, 4)))
        assertEquals(
            -4 to -4,
            reserved.move(move(PartMoveKind.ASSEMBLE_RESERVED, 4), PartBalance(10, 4)).first.let {
                it.physical to
                    it.reserved
            },
        )
        assertEquals(0 to -4, reserved.move(move(PartMoveKind.RELEASE, 4), PartBalance(10, 4)).first.let { it.physical to it.reserved })
    }

    @Test fun replaysAndReversalsAreExact() {
        val opening = move(PartMoveKind.OPENING, 10)
        val ledger = ledgerOf(listOf(event(opening, 10, 0)))
        val (same, created) = ledger.move(opening, PartBalance(10, 0))
        assertFalse(created)
        assertEquals(opening.id, same.id)
        conflict { ledger.move(opening.copy(quantity = 9), PartBalance(10, 0)) }
        conflict { ledger.move(opening.copy(reason = "Outro"), PartBalance(10, 0)) }

        val reversal = ledger.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(10, 0)).first
        assertEquals(-10 to 0, reversal.physical to reversal.reserved)
        conflict { ledger.move(move(PartMoveKind.REVERSAL, 9, origin = opening.id), PartBalance(10, 0)) }
        conflict { ledger.move(move(PartMoveKind.REVERSAL, 10, origin = UUID.randomUUID()), PartBalance(10, 0)) }
        assertThrows<DomainError.Invalid> { ledger.move(move(PartMoveKind.REVERSAL, 10), PartBalance(10, 0)) }
        assertThrows<DomainError.Invalid> { ledger.move(move(PartMoveKind.LOSS, 1, origin = opening.id), PartBalance(10, 0)) }

        val reserve = move(PartMoveKind.RESERVE, 4)
        val reserved = ledgerOf(listOf(event(opening, 10, 0), event(reserve, 0, 4)))
        val unreserved = reserved.move(move(PartMoveKind.REVERSAL, 4, origin = reserve.id), PartBalance(10, 4)).first
        assertEquals(0 to -4, unreserved.physical to unreserved.reserved)

        val undone = ledgerOf(listOf(event(opening, 10, 0), reversal))
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(0, 0)) }
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(20, 0)) }
        val reversalMove = move(PartMoveKind.REVERSAL, 10, origin = opening.id, id = reversal.id)
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = reversalMove.id), PartBalance(0, 0)) }
    }

    @Test fun partHistoryTravelsWithEachEffectAndTheReversalMark() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val loss = PartEntry(key, key, PartMoveKind.LOSS, 3, -3, 0, "Quebra", null, true)
        val reversal = PartEntry(key, key, PartMoveKind.REVERSAL, 3, 3, -1, "Estorno", key, false)
        assertEquals(
            """[{"id":"$key","partId":"$key","kind":"loss","quantity":3,"physical":-3,"reserved":0,"reason":"Quebra",""" +
                """"origin":null,"reversed":true,"reversible":false},{"id":"$key","partId":"$key","kind":"reversal","quantity":3,""" +
                """"physical":3,"reserved":-1,"reason":"Estorno","origin":"$key","reversed":false,"reversible":false}]""",
            json.writeValueAsString(listOf(loss, reversal)),
        )
        assertEquals("assembleReserved", PartMoveKind.ASSEMBLE_RESERVED.toString())
    }

    @Test fun pieceMovesExplainWhichBalanceIsMissing() {
        val part = id()
        val ledger = ledgerOf(emptyList())
        val free = assertThrows<DomainError.Conflict> {
            ledger.move(PartMove(id(), part, PartMoveKind.RESERVE, 20, "Separar", null), PartBalance(physical = 12))
        }
        assertEquals("Saldo livre insuficiente: 12 livres, 20 pedidas", free.message)
        val held = assertThrows<DomainError.Conflict> {
            ledger.move(PartMove(id(), part, PartMoveKind.RELEASE, 1, "Devolver", null), PartBalance(physical = 12))
        }
        assertEquals("Reserva manual insuficiente: 0 reservadas, 1 pedida", held.message)
        val opening = PartEvent(id(), part, PartMoveKind.OPENING, 5, 5, 0, "Inventário", null)
        val repeated = assertThrows<DomainError.Conflict> {
            ledgerOf(listOf(opening)).move(PartMove(id(), part, PartMoveKind.OPENING, 5, "De novo", null), PartBalance(5))
        }
        assertEquals("O inventário inicial desta peça já foi registrado", repeated.message)
    }

    /**
     * Decisão de 30/12/2026: a recusa por falta de livre diz com qual OS aberta as peças estão e o que fazer. A OS que pede não
     * aparece na própria recusa, e as que já saíram do estoque não estão com ninguém.
     */
    @Test fun aRefusalTellsWhichOrdersKeepTheParts() {
        val one = PartBalance(8, 8, holders = mapOf(12L to 8L))
        val reserve = conflict { ledgerOf(emptyList()).move(move(PartMoveKind.RESERVE, 1), one) }
        val single = ". A OS-0012 guarda peças destas: separe os produtos dela no Planejamento ou encerre-a, e a sobra fica livre"
        assertEquals("Saldo livre insuficiente: 0 livres, 1 pedida$single", reserve.message)
        val two = one.copy(holders = mapOf(13L to 3L, 12L to 5L))
        val many =
            ". As OS-0012, OS-0013 guardam peças destas: separe os produtos delas no Planejamento ou encerre-as, e a sobra fica livre"
        assertEquals(listOf(many, single), listOf(two.guidance(), two.guidance(own = 13)))
        assertEquals(listOf("", "", ""), listOf(PartBalance(3, 3).guidance(), one.guidance(own = 12), one.copy(unbacked = 8).guidance()))
    }

    /** A perda com OS sai inteira do que aquela OS guarda; sem OS, só das livres, e a recusa manda escolher a OS. */
    @Test fun aLossLeavesTheChosenOrderOrTheFreeOnes() {
        val balance = PartBalance(12, 10, holders = mapOf(12L to 8L))
        val (order, other) = UUID(0, 12) to UUID(0, 13)
        val holders = listOf(PartHolder(order, 12, 8), PartHolder(other, 13, 1))
        val ledger = ledgerOf(emptyList())
        fun from(id: UUID?, quantity: Int) = move(PartMoveKind.LOSS, quantity).copy(orderId = id)
        fun refusal(move: PartMove) = conflict { ledger.fromOrder(move, holders) }.message
        val fitting = listOf(from(null, 3), from(order, 1), from(order, 8), from(other, 1))
        assertEquals(listOf(0, 1, 8, 1), fitting.map { ledger.fromOrder(it, holders) })
        assertEquals("A OS-0012 guarda 8 peças destas, 9 pedidas", refusal(from(order, 9)))
        assertEquals("A OS-0013 guarda 1 peça destas, 2 pedidas", refusal(from(other, 2)))
        assertEquals("A OS escolhida não guarda peças destas: confira o saldo e escolha de novo", refusal(from(UUID(0, 14), 1)))
        assertEquals(0, ledger.fromOrder(from(order, 9).copy(kind = PartMoveKind.LEFTOVER), holders))
        val loss = from(order, 8)
        assertEquals(-8, ledger.move(loss, balance, fromOrder = 8).first.physical)
        assertEquals(0, ledgerOf(listOf(event(loss, -8, 0))).fromOrder(loss, emptyList()))
        // Com as livres negativas (ADR 0055), a perda da OS vale até o que há no estoque: ela não tira das livres.
        val counted = PartBalance(5, 8, holders = mapOf(12L to 8L))
        assertEquals(-5, ledger.move(from(order, 5), counted, fromOrder = 5).first.physical)
        val beyond = conflict { ledger.move(from(order, 6), counted, fromOrder = 6) }
        assertEquals("Estoque insuficiente: 5 em estoque, 6 pedidas", beyond.message)
        val short = conflict { ledger.move(from(null, 3), balance) }
        val free = "Saldo livre insuficiente: 2 livres, 3 pedidas"
        assertEquals("$free. 8 guardadas (OS-0012): se a peça era de uma OS, escolha a OS de onde ela saiu", short.message)
        assertEquals(free, conflict { ledger.move(from(null, 3), PartBalance(2)) }.message)
    }

    /** A OS que guarda mais do que resta no estoque só aparece com o que resta, e as OS vêm pelo número. */
    @Test fun theHoldersAreTheOnesStillInStock() {
        val holders = listOf(PartHolder(UUID(0, 13), 13, 2), PartHolder(UUID(0, 12), 12, 6))
        assertEquals(holders.reversed(), holders.inStock(PartBalance(8, 8)))
        assertEquals(listOf(12L to 5L, 13L to 2L), holders.inStock(PartBalance(5, 5, unbacked = 3)).map { it.number to it.quantity })
        assertEquals(emptyList<PartHolder>(), holders.inStock(PartBalance(0, 0, unbacked = 8)))
    }

    /** Só a perda de prontas chega ao que as OS guardam, e só ela diz a OS no lançamento manual. */
    @Test fun onlyTheLossOfReadyPartsNamesAnOrder() {
        val kinds = listOf(PartMoveKind.LOSS, PartMoveKind.REVERSAL, PartMoveKind.GAIN)
        assertEquals(listOf(true, true, false), kinds.map { move(it, 1).reachesHeld() })
        val loss = move(PartMoveKind.LOSS, 1).copy(orderId = UUID(0, 12))
        assertFalse(loss.copy(stage = "Corte").reachesHeld())
        loss.requireOrderOnlyInLoss()
        move(PartMoveKind.GAIN, 1).requireOrderOnlyInLoss()
        for (wrong in listOf(loss.copy(kind = PartMoveKind.GAIN), loss.copy(stage = "Corte"))) {
            val refusal = assertThrows<DomainError.Invalid> { wrong.requireOrderOnlyInLoss() }
            assertEquals("Informe a OS só na perda de peças prontas", refusal.message)
        }
    }
}
