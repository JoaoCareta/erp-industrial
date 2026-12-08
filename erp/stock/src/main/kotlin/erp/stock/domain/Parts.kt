package erp.stock.domain

import erp.engineering.api.CatalogEntry
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.shared.kernel.Keyed
import erp.shared.kernel.Page
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.AssemblyEffect
import erp.stock.api.PartBalance
import java.util.UUID

/** O saldo de cada peça na fábrica, das leituras do roteiro, dos lançamentos manuais e das separações. */
object PartBalances {
    /**
     * Peças concluídas no roteiro ([completed]), mais os movimentos manuais ([manual]), menos o que as separações já
     * montaram ([used]); a reserva soma a manual e a das separações em aberto ([separating]). O que falta conta zero.
     */
    fun of(completed: Long?, manual: PartBalance?, used: Long?, separating: Long?): PartBalance {
        val moved = manual ?: PartBalance()
        return PartBalance((completed ?: 0) + moved.physical - (used ?: 0), moved.reserved + (separating ?: 0))
    }

    /** O saldo ([of]) de cada peça que aparece em alguma das leituras; com [parts], só o delas. */
    fun all(
        completed: Map<UUID, Long>,
        manual: Map<UUID, PartBalance>,
        separations: Map<UUID, AssemblyEffect>,
        parts: Set<UUID>?,
    ): Map<UUID, PartBalance> = (completed.keys + manual.keys + separations.keys).filter { parts == null || it in parts }
        .associateWith { of(completed[it], manual[it], separations[it]?.used, separations[it]?.reserved) }
}

/** Produto cuja ficha vigente usa a peça, com quantas entram num kit. */
data class PartUse(val productId: UUID, val productName: String, val perKit: Int)

/** Linha da aba Peças. */
data class PartStockRow(
    val partId: UUID,
    val code: String,
    val name: String,
    val physical: Long,
    val reserved: Long,
    val free: Long,
    val usedIn: List<PartUse>,
)

/**
 * Linhas da aba Peças: cada peça com o saldo ([balances], zerado se ela não tem nenhum) e onde é usada ([uses]), na ordem
 * alfabética do português e, no empate, pelo id.
 */
fun partRows(parts: List<StockItemReference>, balances: Map<UUID, PartBalance>, uses: Map<UUID, List<PartUse>>): List<PartStockRow> =
    parts.map {
        val balance = balances[it.id] ?: PartBalance()
        PartStockRow(it.id, it.code, it.name, balance.physical, balance.reserved, balance.free, uses[it.id].orEmpty())
    }.sortedWith(compareBy<PartStockRow, String>(Text.ALPHABETICAL) { it.name }.thenBy { it.partId })

/**
 * Por peça, onde ela é usada: dos produtos ativos ([active]), como nos insumos das fichas vigentes, só a última versão
 * publicada de cada um ([published]); se ela tem saída (subproduto), o produto fica de fora, e as linhas sem `partId`
 * também. Só os corpos das versões escolhidas são lidos, de uma vez ([read]). Cada lista sai pelo nome do produto.
 */
fun partUses(
    published: List<PublishedProduct>,
    active: Set<UUID>,
    read: (Set<SheetVersion>) -> List<ProductionSheet>,
): Map<UUID, List<PartUse>> {
    val kits = published.filter { it.productId in active }.groupBy { it.productId }.values
        .map { versions -> versions.maxBy { it.version } }
        .filter { it.outputUnitCode == null }
        .mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
    val uses = read(kits).flatMap { sheet ->
        val product = sheet.product
        sheet.pieces.mapNotNull { piece -> piece.partId?.let { it to PartUse(product.productId, product.name, piece.perKit) } }
    }
    val order = compareBy<PartUse, String>(Text.ALPHABETICAL) { it.productName }.thenBy { it.productId }
    return uses.groupBy({ it.first }, { it.second }).mapValues { (_, list) -> list.sortedWith(order) }
}

/** Saldo de uma peça com a origem do físico e uma página do histórico de lançamentos. */
data class PartDetail(
    val partId: UUID,
    val code: String,
    val name: String,
    val produced: Long,
    val adjusted: Long,
    val assembled: Long,
    val physical: Long,
    val reserved: Long,
    val free: Long,
    val usedIn: List<PartUse>,
    val history: Page<PartEntry>,
) {
    companion object {
        private val ASSEMBLING = setOf(PartMoveKind.ASSEMBLY, PartMoveKind.ASSEMBLE_RESERVED)

        /**
         * Produzidas nas OS ([completed]), lançamentos manuais ([manual]) e separações ([effect]), como em [PartBalances.of].
         * Montadas = usadas pelas separações + o que os lançamentos de montagem tiraram, líquido dos estornos deles; os
         * demais lançamentos são inventário e ajustes. Assim, físico = produzidas + ajustes - montadas.
         */
        fun of(
            part: CatalogEntry,
            completed: Long?,
            manual: List<PartMoveTotal>,
            effect: AssemblyEffect?,
            usedIn: List<PartUse>,
            history: Page<PartEntry>,
        ): PartDetail {
            val moved = PartBalance(manual.sumOf { it.physical }, manual.sumOf { it.reserved })
            val balance = PartBalances.of(completed, moved, effect?.used, effect?.reserved)
            val (assembly, adjustments) = manual.partition { (it.reverses ?: it.kind) in ASSEMBLING }
            val adjusted = adjustments.sumOf { it.physical }
            val assembled = (effect?.used ?: 0) - assembly.sumOf { it.physical }
            return PartDetail(
                part.id, part.code, part.name, completed ?: 0, adjusted, assembled,
                balance.physical, balance.reserved, balance.free, usedIn, history,
            )
        }
    }
}

enum class PartMoveKind(override val key: String, val physical: Int, val reserved: Int) : Keyed {
    OPENING("opening", 1, 0),
    RESERVE("reserve", 0, 1),
    RELEASE("release", 0, -1),
    LOSS("loss", -1, 0),
    ASSEMBLY("assembly", -1, 0),
    ASSEMBLE_RESERVED("assembleReserved", -1, -1),
    REVERSAL("reversal", 0, 0),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<PartMoveKind>(text)) { "Tipo de movimento inválido" }
    }
}

data class PartEvent(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val physical: Int,
    val reserved: Int,
    val reason: String,
    val origin: UUID?,
)

/** Linha do histórico de peças: o servidor diz se o movimento já foi estornado, sem a tela precisar do histórico inteiro. */
data class PartEntry(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val physical: Int,
    val reserved: Int,
    val reason: String,
    val origin: UUID?,
    val reversed: Boolean,
)

/** Soma dos lançamentos manuais de uma peça de um [kind]; no estorno, [reverses] é o tipo da origem. */
data class PartMoveTotal(val kind: PartMoveKind, val reverses: PartMoveKind?, val physical: Long, val reserved: Long)

data class PartMove(val id: UUID, val partId: UUID, val kind: PartMoveKind, val quantity: Int, val reason: String, val origin: UUID?)

private const val MOVE_CONFLICT = "Confira o saldo, a origem e os dados do movimento"

/** Número com a palavra no singular ou no plural: "1 pedida", "0 pedidas". */
private fun counted(count: Long, one: String, many: String) = "$count ${if (count == 1L) one else many}"

/**
 * Movimentos manuais de peças. Abertura uma única vez por peça; estorno exige a origem, devolve exatamente o seu efeito
 * e não pode ser estornado. O reservado nunca fica negativo e o livre nunca fica abaixo de zero.
 */
class PartLedger(private val events: List<PartEvent>) {
    /** Devolve o evento existente numa repetição idêntica, ou o novo evento a gravar. */
    fun move(move: PartMove, current: PartBalance): Pair<PartEvent, Boolean> {
        events.find { it.id == move.id }?.let {
            ensureNoConflict(
                it.kind == move.kind && it.quantity == move.quantity && it.reason == move.reason &&
                    it.origin == move.origin && it.partId == move.partId,
            ) { MOVE_CONFLICT }
            return it to false
        }
        val part = events.filter { it.partId == move.partId }
        ensure((move.kind == PartMoveKind.REVERSAL) == (move.origin != null)) { "Informe a origem somente no estorno" }
        val (physical, reserved) = effect(move, part)
        val manual = part.sumOf { it.reserved.toLong() }
        ensureNoConflict(manual + reserved >= 0) {
            val asked = counted(-reserved.toLong(), "pedida", "pedidas")
            "Reserva manual insuficiente: ${counted(manual, "reservada", "reservadas")}, $asked"
        }
        val taken = reserved - physical
        ensureNoConflict(current.free - taken >= 0) {
            val asked = counted(taken.toLong(), "pedida", "pedidas")
            "Saldo livre insuficiente: ${counted(current.free, "livre", "livres")}, $asked"
        }
        return PartEvent(move.id, move.partId, move.kind, move.quantity, physical, reserved, move.reason, move.origin) to true
    }

    private fun effect(move: PartMove, part: List<PartEvent>): Pair<Int, Int> = when (move.kind) {
        PartMoveKind.REVERSAL -> {
            val source = part.find { it.id == move.origin } ?: conflict(MOVE_CONFLICT)
            ensureNoConflict(
                source.quantity == move.quantity && source.kind != PartMoveKind.REVERSAL &&
                    part.none { it.origin == source.id },
            ) { MOVE_CONFLICT }
            -source.physical to -source.reserved
        }
        PartMoveKind.OPENING -> {
            ensureNoConflict(part.none { it.kind == PartMoveKind.OPENING }) {
                "O inventário inicial desta peça já foi registrado"
            }
            move.quantity to 0
        }
        else -> move.kind.physical * move.quantity to move.kind.reserved * move.quantity
    }
}
