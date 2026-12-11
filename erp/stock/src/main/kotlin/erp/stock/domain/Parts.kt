package erp.stock.domain

import com.fasterxml.jackson.annotation.JsonInclude
import erp.engineering.api.CatalogEntry
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.Text
import erp.shared.kernel.UnitCost
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.AssemblyEffect
import erp.stock.api.OrderParts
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

    /**
     * O saldo ([of]) de cada peça que aparece em alguma das leituras; com [parts], só o delas. As montadas pela conferência das
     * OS ([OrderParts.assembled]) saem como as das separações.
     */
    fun all(
        completed: Map<UUID, OrderParts>,
        manual: Map<UUID, PartBalance>,
        separations: Map<UUID, AssemblyEffect>,
        parts: Set<UUID>?,
    ): Map<UUID, PartBalance> = (completed.keys + manual.keys + separations.keys).filter { parts == null || it in parts }
        .associateWith {
            val used = (separations[it]?.used ?: 0) + (completed[it]?.assembled ?: 0)
            of(completed[it]?.completed, manual[it], used, separations[it]?.reserved)
        }
}

/** Produto cuja ficha vigente usa a peça, com quantas entram num kit. */
data class PartUse(val productId: UUID, val productName: String, val perKit: Int)

/** Linha da aba Peças: o saldo e o custo médio são da pronta; [stages], as etapas em que a peça parou. */
data class PartStockRow(
    val partId: UUID,
    val code: String,
    val name: String,
    val physical: Long,
    val reserved: Long,
    val free: Long,
    val usedIn: List<PartUse>,
    val averageCost: Money?,
    val stages: List<PartStageRow>,
)

/**
 * Linhas da aba Peças: cada peça com o saldo pronto ([balances], zerado se ela não tem nenhum), as etapas ([staged]) e onde é
 * usada ([uses]), na ordem alfabética do português e, no empate, pelo id.
 */
fun partRows(
    parts: List<StockItemReference>,
    balances: Map<UUID, PartBalance>,
    uses: Map<UUID, List<PartUse>>,
    staged: StagedStock,
): List<PartStockRow> = parts.map {
    val balance = balances[it.id] ?: PartBalance()
    PartStockRow(
        it.id, it.code, it.name, balance.physical, balance.reserved, balance.free, uses[it.id].orEmpty(),
        staged.average(it.id, null), staged.rows(it.id),
    )
}.sortedWith(compareBy<PartStockRow, String>(Text.ALPHABETICAL) { it.name }.thenBy { it.partId })

/** Das fichas vigentes, por peça: onde ela é usada ([uses]) e as etapas em que pode parar no estoque ([stages]). */
data class PartSheets(val uses: Map<UUID, List<PartUse>>, val stages: Map<UUID, List<String>>)

/**
 * Por peça, onde ela é usada: dos produtos ativos ([active]), como nos insumos das fichas vigentes, só a última versão
 * publicada de cada um ([published]); se ela tem saída (subproduto), o produto fica de fora, e as linhas sem `partId`
 * também. Só os corpos das versões escolhidas são lidos, de uma vez ([read]). Cada lista sai pelo nome do produto. Das
 * mesmas fichas saem as etapas da peça, na ordem dos roteiros, sem a última de cada um: depois dela a peça é pronta.
 */
fun partSheets(published: List<PublishedProduct>, active: Set<UUID>, read: (Set<SheetVersion>) -> List<ProductionSheet>): PartSheets {
    val kits = published.filter { it.productId in active }.groupBy { it.productId }.values
        .map { versions -> versions.maxBy { it.version } }
        .filter { it.outputUnitCode == null }
        .mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
    val pieces = read(kits).flatMap { sheet -> sheet.pieces.mapNotNull { piece -> piece.partId?.let { Triple(it, sheet.product, piece) } } }
    val order = compareBy<PartUse, String>(Text.ALPHABETICAL) { it.productName }.thenBy { it.productId }
    val uses = pieces.groupBy({ it.first }, { (_, product, piece) -> PartUse(product.productId, product.name, piece.perKit) })
    val stages = pieces.groupBy({ it.first }, { (_, _, piece) -> piece.steps.dropLast(1).map { it.name } })
    return PartSheets(uses.mapValues { (_, list) -> list.sortedWith(order) }, stages.mapValues { (_, names) -> names.flatten().distinct() })
}

/**
 * Saldo pronto de uma peça com a origem do físico, o custo médio, as etapas em que ela parou, as etapas em que pode parar
 * ([stageNames]) e uma página do histórico de lançamentos.
 */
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
    val averageCost: Money?,
    val stages: List<PartStageRow>,
    val stageNames: List<String>,
    /** A conta vê custos do estoque (`stock.data.costs`): a tela mostra o custo médio e pede o custo do inventário. */
    val showsCosts: Boolean,
) {
    /** As OS dos movimentos de sistema desta página do histórico. */
    fun orderIds(): Set<UUID> = history.items.mapNotNullTo(mutableSetOf()) { it.orderId }

    /** O histórico com o número de cada OS ([numbers]: OS → número); a OS fora do mapa fica sem número. */
    fun numbered(numbers: Map<UUID, Long>) =
        copy(history = history.map { page -> page.map { it.copy(orderNumber = it.orderId?.let(numbers::get)) } })

    companion object {
        private val ASSEMBLING = setOf(PartMoveKind.ASSEMBLY, PartMoveKind.ASSEMBLE_RESERVED)

        /**
         * As peças das OS ([orders]), lançamentos manuais ([manual]) e separações ([effect]), como em [PartBalances.all].
         * Produzidas = concluídas nas OS + o excedente que os apontamentos mandaram ao estoque, líquido dos estornos dele.
         * Montadas = usadas pelas separações + as que a conferência das OS montou + o que os lançamentos de montagem tiraram,
         * líquido dos estornos deles; os demais lançamentos são inventário e ajustes. Assim, físico = produzidas + ajustes -
         * montadas, tudo da pronta. O custo do histórico só aparece para quem vê custos ([StagedStock.costs]).
         */
        fun of(
            part: CatalogEntry,
            orders: OrderParts?,
            manual: List<PartMoveTotal>,
            effect: AssemblyEffect?,
            sheets: PartSheets,
            staged: StagedStock,
            history: Page<PartEntry>,
        ): PartDetail {
            val moved = PartBalance(manual.sumOf { it.physical }, manual.sumOf { it.reserved })
            val used = (effect?.used ?: 0) + (orders?.assembled ?: 0)
            val balance = PartBalances.of(orders?.completed, moved, used, effect?.reserved)
            val (assembly, others) = manual.partition { (it.reverses ?: it.kind) in ASSEMBLING }
            val (excess, adjustments) = others.partition { (it.reverses ?: it.kind) == PartMoveKind.EXCESS }
            val produced = (orders?.completed ?: 0) + excess.sumOf { it.physical }
            val adjusted = adjustments.sumOf { it.physical }
            val assembled = used - assembly.sumOf { it.physical }
            val ready = staged.totals.find { it.partId == part.id && it.stage == null }
            val shown = history.map { page ->
                page.map { it.copy(unitCost = it.unitCost?.takeIf { staged.costs }, reversible = it.reversibleWith(ready)) }
            }
            return PartDetail(
                part.id, part.code, part.name, produced, adjusted, assembled, balance.physical, balance.reserved,
                balance.free, sheets.uses[part.id].orEmpty(), shown, staged.average(part.id, null), staged.rows(part.id),
                sheets.stages[part.id].orEmpty(), staged.costs,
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

    /** Ajuste para mais: entra pelo custo médio atual. */
    GAIN("gain", 1, 0),

    /** Excedente que o apontamento manda para o estoque. */
    EXCESS("excess", 1, 0),

    /** Reserva automática para uma OS; na pronta, sem efeito físico (a peça segue no saldo pronto). */
    ALLOCATE("allocate", -1, 0),

    /** Devolução da OS no encerramento. */
    GIVE_BACK("giveBack", 1, 0),
    ;

    /** Os de sistema nascem só dos serviços, nunca da rota manual, e se desfazem pela OS. */
    val manual get() = this !in SYSTEM

    /** Vale fora da pronta; os demais (reserva e montagem) só na pronta. */
    val anyStage get() = this in STAGED || !manual

    override fun toString() = key

    companion object {
        private val SYSTEM = setOf(EXCESS, ALLOCATE, GIVE_BACK)
        private val STAGED = setOf(OPENING, GAIN, LOSS, REVERSAL)

        /** O tipo de um lançamento manual: os de sistema também são recusados. */
        fun parse(text: String) = ensureNotNull(keyed<PartMoveKind>(text)?.takeIf { it.manual }) { "Tipo de movimento inválido" }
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
    val stage: String? = null,
    val unitCost: UnitCost? = null,
    val orderId: UUID? = null,
    /** Custo médio da peça·etapa depois deste movimento. */
    val average: UnitCost? = null,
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
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val stage: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val unitCost: Money? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val orderId: UUID? = null,
    /** O número da OS do movimento de sistema, para a tela dizer qual OS recebeu ou mandou as peças ([PartDetail.numbered]). */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val orderNumber: Long? = null,
    /** O estorno ainda cabe ([reversibleWith]): a tela só oferece "Estornar movimento" com ele. */
    val reversible: Boolean = false,
) {
    /**
     * Manual, não estorno nem estornado e, na pronta, sem levar peças que a reserva automática já deu a uma OS: [ready] é o total
     * da pronta da peça ([takesGivenParts], a mesma regra do [PartLedger]).
     */
    fun reversibleWith(ready: PartStageTotal?): Boolean {
        val given = takesGivenParts(stage, -physical, ready?.allocated ?: 0, ready?.physical ?: 0)
        return kind.manual && kind != PartMoveKind.REVERSAL && !reversed && !given
    }
}

/**
 * Na pronta, a reserva automática não tira o físico: o livre ainda conta as peças dadas às OS ([given]). O estorno que tira
 * [physical] da pronta leva só o que os movimentos de pronta ([moved]) trouxeram menos o já dado; além disso, leva peças já
 * reservadas para uma OS. Fora da pronta ([stage]) e sem reserva automática vale só o livre.
 */
fun takesGivenParts(stage: String?, physical: Int, given: Long, moved: Long): Boolean =
    stage == null && given != 0L && physical < 0 && given - physical > moved

/** Soma dos lançamentos manuais de uma peça de um [kind]; no estorno, [reverses] é o tipo da origem. */
data class PartMoveTotal(val kind: PartMoveKind, val reverses: PartMoveKind?, val physical: Long, val reserved: Long)

/** Movimento pedido; [stage] nulo é a pronta. */
data class PartMove(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val reason: String,
    val origin: UUID?,
    val stage: String? = null,
    val unitCost: UnitCost? = null,
    val orderId: UUID? = null,
)

private const val MOVE_CONFLICT = "Confira o saldo, a origem e os dados do movimento"

/** Número com a palavra no singular ou no plural: "1 pedida", "0 pedidas". */
private fun counted(count: Long, one: String, many: String) = "$count ${if (count == 1L) one else many}"

/**
 * Movimentos de peças, por peça·etapa ([PartMove.stage]; nulo é a pronta). Abertura uma única vez por peça·etapa; fora da
 * pronta só os tipos [PartMoveKind.anyStage]; estorno exige a origem na mesma etapa, devolve exatamente o seu efeito, não
 * pode ser estornado e, se a origem é de sistema, só pela OS ([PartMove.orderId]). O reservado nunca fica negativo e o
 * livre ([PartLedger.move] recebe o saldo da peça·etapa) nunca fica abaixo de zero. Cada evento leva o custo médio depois dele.
 */
class PartLedger(private val events: List<PartEvent>) {
    /** Devolve o evento existente numa repetição idêntica, ou o novo evento a gravar. */
    fun move(move: PartMove, current: PartBalance): Pair<PartEvent, Boolean> {
        events.find { it.id == move.id }?.let {
            ensureNoConflict(
                it.kind == move.kind && it.quantity == move.quantity && it.reason == move.reason && it.origin == move.origin &&
                    it.partId == move.partId && it.stage == move.stage && it.unitCost == move.unitCost && it.orderId == move.orderId,
            ) { MOVE_CONFLICT }
            return it to false
        }
        ensureNoConflict(move.stage == null || move.kind.anyStage) { "Esta operação vale só para peças prontas" }
        val part = events.filter { it.partId == move.partId && it.stage == move.stage }
        ensure((move.kind == PartMoveKind.REVERSAL) == (move.origin != null)) { "Informe a origem somente no estorno" }
        val source = move.origin?.let { origin -> part.find { it.id == origin } ?: conflict(MOVE_CONFLICT) }
        val (physical, reserved) = effect(move, part, source)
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
        requireNotGiven(move, source, part, physical)
        // Na pronta, perdas e montagens podem levar peças do lote, que não estão nos movimentos: o peso nunca fica negativo.
        val moved = maxOf(0L, part.sumOf { it.physical.toLong() })
        val average = PartCost.after(moved, part.lastOrNull()?.average, physical, move.unitCost, source)
        return PartEvent(
            move.id, move.partId, move.kind, move.quantity, physical, reserved, move.reason, move.origin,
            move.stage, move.unitCost, move.orderId, average,
        ) to true
    }

    /** O estorno ([source]) que tira [physical] da pronta não leva peças já dadas às OS ([takesGivenParts]). */
    private fun requireNotGiven(move: PartMove, source: PartEvent?, part: List<PartEvent>, physical: Int) {
        if (source == null) return
        val given = part.filter { it.kind == PartMoveKind.ALLOCATE }.sumOf { it.quantity.toLong() }
        // Sem reserva automática vale só o livre: perdas e montagens do lote podem deixar a soma dos movimentos negativa.
        ensureNoConflict(!takesGivenParts(move.stage, physical, given, part.sumOf { it.physical.toLong() })) {
            "As peças deste lançamento já foram reservadas para uma OS"
        }
    }

    private fun effect(move: PartMove, part: List<PartEvent>, source: PartEvent?): Pair<Int, Int> = when {
        source != null -> {
            ensureNoConflict(
                source.quantity == move.quantity && source.kind != PartMoveKind.REVERSAL &&
                    part.none { it.origin == source.id },
            ) { MOVE_CONFLICT }
            ensureNoConflict(source.kind.manual || move.orderId != null && move.orderId == source.orderId) {
                "Este movimento se desfaz pela OS"
            }
            -source.physical to -source.reserved
        }
        move.kind == PartMoveKind.OPENING -> {
            ensureNoConflict(part.none { it.kind == PartMoveKind.OPENING }) {
                "O inventário inicial desta peça já foi registrado"
            }
            move.quantity to 0
        }
        move.kind == PartMoveKind.ALLOCATE && move.stage == null -> 0 to 0
        else -> move.kind.physical * move.quantity to move.kind.reserved * move.quantity
    }
}
