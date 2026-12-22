package erp.stock.domain

import erp.shared.kernel.OrderLabel
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.notFound
import erp.shared.kernel.plain
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.PurchaseOrigin
import java.math.BigDecimal
import java.util.UUID

/** Conta de um material na fábrica, com o código e a unidade gravados no primeiro lançamento. */
data class StockAccount(val materialId: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String) {
    /** O intermediário entra na unidade da conta, gravada no primeiro lançamento. */
    fun requireUnit(unit: UUID) = ensureNoConflict(unitId == unit) { "A unidade de estoque difere da unidade da ficha publicada" }
}

/**
 * Contas listadas no estoque. A conta histórica guarda a unidade em que o saldo existe, mas código e nome seguem o
 * cadastro atual: renomear um material na Engenharia não pode deixar o nome antigo no estoque.
 */
fun listedAccounts(active: Map<UUID, StockAccount>, historical: Map<UUID, StockAccount>): Collection<StockAccount> =
    (active + historical.mapValues { (id, account) -> active[id]?.let { account.copy(code = it.code, name = it.name) } ?: account }).values

/**
 * A entrada que veio de uma compra se estorna em Compras, que desfaz a compra junto; no Estoque, só a entrada manual e o
 * inventário inicial (Dia na fábrica, A1-23).
 */
fun requireManualEntry(purchased: Boolean) = ensureNoConflict(!purchased) { "Esta entrada veio de uma compra: estorne a compra em Compras" }

/** A chave da requisição tem escopo de fábrica: a mesma chave não lança em outro material. */
fun requireFreeKey(usedByOtherMaterial: Boolean) = ensureNoConflict(!usedByOtherMaterial) { "Chave já utilizada para outro material" }

data class LedgerEntry(val requestId: UUID, val kind: MovementKind, val quantity: Quantity, val sourceId: UUID?)

/** O que a OS de número [number] (nulo quando a Produção não o achou) prende do material. */
data class Holding(val number: Long?, val quantity: Quantity)

/** Lançamento pedido por uma pessoa. A chave da requisição torna a repetição idempotente. */
sealed interface Posting {
    val request: UUID

    /** As chaves cujos lançamentos o livro-razão consulta: a do pedido e, no estorno, a do movimento de origem. */
    fun keys(): Set<UUID>

    /** O movimento estornado que o Estoque registra no histórico de acessos; nulo fora do estorno auditado (Terceiro dia, T1-15). */
    fun auditedSource(): UUID? = null

    data class Incoming(override val request: UUID, val kind: MovementKind, val quantity: Quantity, val unit: UUID) : Posting {
        init {
            require(kind == MovementKind.OPENING || kind == MovementKind.RECEIPT)
        }

        override fun keys() = setOf(request)
    }

    /**
     * Estorno do movimento [source]. Sem [audited], quem o pede registra o próprio estorno no histórico de acessos (a compra
     * estornada sai numa linha só, Terceiro dia, T1-15), e o Estoque não registra o do movimento.
     */
    data class Reversal(override val request: UUID, val source: UUID, val audited: Boolean = true) : Posting {
        override fun keys() = setOf(request, source)

        override fun auditedSource() = source.takeIf { audited }
    }
}

/**
 * Livro-razão de um material na fábrica. Garante: estorno único, somente de abertura ou entrada, sem deixar o disponível
 * negativo e sem atingir unidades internas já vinculadas; unidade igual à da conta e abertura só em extrato vazio. A entrada
 * é aceita mesmo com o físico negativo pela baixa do apontamento (Economia).
 *
 * O extrato não vem inteiro, porque cresce com o tempo: [keyed] traz só os lançamentos das [Posting.keys] (a repetição, a
 * origem do estorno e o estorno já feito), e o saldo [physical] e o tamanho do extrato ([movements]) vêm somados do banco.
 * [holders], lido só na recusa, diz para qual OS está o [reserved] (Dia na fábrica, A1-25).
 */
class MaterialLedger(
    private val account: StockAccount,
    private val keyed: List<LedgerEntry>,
    val physical: Quantity,
    private val movements: Long,
    private val reserved: Quantity,
    private val holders: () -> List<Holding> = { emptyList() },
    private val unspentInternal: () -> Quantity,
) {
    val available: Quantity get() = available(physical, reserved)

    /** Quantidade a lançar, ou `null` quando a mesma requisição já foi registrada com os mesmos dados. */
    fun post(posting: Posting, activeUnit: UUID?): Quantity? {
        keyed.find { it.requestId == posting.request }?.let { replay ->
            ensureNoConflict(matches(replay, posting)) { "Chave reutilizada com dados diferentes" }
            return null
        }
        val delta = when (posting) {
            is Posting.Reversal -> reversal(posting.source)
            is Posting.Incoming -> incoming(posting, activeUnit)
        }
        if (posting is Posting.Reversal) {
            ensureNoConflict(available + delta >= Quantity.ZERO) { reversalRefusal(-delta) }
            ensureNoConflict(physical + delta >= unspentInternal()) {
                "O estorno atingiria unidades de produção interna vinculadas a outras entradas"
            }
        }
        return delta
    }

    /**
     * "Não dá para estornar 200 UN: 20 UN estão reservadas para a OS-0001 (disponível: 180 UN)", com as OS em ordem
     * ("para as OS-0001, OS-0003 e OS-0005", R1-06); sem reserva, o estorno passa do disponível que a baixa da produção
     * deixou: "Não dá para estornar 200 UN: o disponível é 150 UN".
     */
    private fun reversalRefusal(asked: Quantity): String {
        val refused = "Não dá para estornar ${shown(asked)}"
        if (reserved <= Quantity.ZERO) return "$refused: o disponível é ${shown(available)}"
        val held = if (reserved == Quantity.of(BigDecimal.ONE)) "está reservada" else "estão reservadas"
        val orders = holders().filter { it.quantity > Quantity.ZERO }.mapNotNull { it.number }.sorted().map(OrderLabel::of)
        val target = when (orders.size) {
            0 -> ""
            1 -> " para a ${orders.single()}"
            else -> " para as ${Text.series(orders)}"
        }
        return "$refused: ${shown(reserved)} $held$target (disponível: ${shown(available)})"
    }

    private fun shown(quantity: Quantity) = "${quantity.value.plain().replace('.', ',')} ${account.unitCode}"

    private fun matches(replay: LedgerEntry, posting: Posting) = when (posting) {
        is Posting.Reversal -> replay.kind == MovementKind.REVERSAL && replay.sourceId == posting.source
        is Posting.Incoming ->
            replay.kind == posting.kind && replay.sourceId == null && account.unitId == posting.unit &&
                replay.quantity == posting.quantity
    }

    private fun reversal(source: UUID): Quantity {
        val origin = keyed.find { it.requestId == source } ?: notFound("Material ou movimento ausente")
        ensureNoConflict(origin.kind in REVERSIBLE && keyed.none { it.sourceId == source }) {
            "Movimento já estornado ou inválido para estorno"
        }
        return -origin.quantity
    }

    private fun incoming(posting: Posting.Incoming, activeUnit: UUID?): Quantity {
        ensureNoConflict(activeUnit == account.unitId) { "Cadastro indisponível para novas entradas nesta unidade de medida" }
        ensure(posting.unit == account.unitId) { "Unidade de medida incompatível" }
        ensureNoConflict(posting.kind != MovementKind.OPENING || movements == 0L) { "O extrato já possui movimentação" }
        return posting.quantity
    }

    companion object {
        /** Disponível de um material: o físico menos o reservado. */
        fun available(physical: Quantity, reserved: Quantity) = physical - reserved
    }
}

/**
 * O [physical] e o [reserved] de um material na fábrica, para a lista do estoque. Sem [opened], nada foi lançado dele nela (nem
 * inventário inicial, nem entrada): o zero não é saldo contado.
 */
data class MaterialTotals(val physical: Quantity, val reserved: Quantity, val opened: Boolean) {
    val available: Quantity get() = MaterialLedger.available(physical, reserved)

    companion object {
        /** O material do cadastro que a fábrica nunca movimentou. */
        val UNMOVED = MaterialTotals(Quantity.ZERO, Quantity.ZERO, opened = false)
    }
}

/** Só entradas são estornáveis; consumo, reserva e o próprio estorno não. */
private val REVERSIBLE = setOf(MovementKind.OPENING, MovementKind.RECEIPT)

/** Quantidade de material reservada, consumida ou liberada por uma OS. */
fun requireLedgerQuantity(quantity: BigDecimal) = ensureNoConflict(quantity.fitsMaterialLedger()) {
    "Informe uma quantidade positiva com até 12 dígitos inteiros e seis casas decimais"
}

/**
 * As entradas cuja compra o extrato mostra (Dia na fábrica, A1-23 e R1-04): as entradas da página e as que os estornos da
 * página desfazem, mesmo quando a entrada está em outra página.
 */
fun purchasedEntries(movements: List<Movement>): Set<UUID> = movements.filter { it.kind == MovementKind.RECEIPT }.map { it.requestId }
    .toSet() + movements.filter { it.sourceKind == MovementKind.RECEIPT }.mapNotNull { it.sourceId }

/** O extrato com a compra de cada entrada ([bought]) e, no estorno, a compra da entrada que ele desfaz. */
fun List<Movement>.withPurchases(bought: Map<UUID, PurchaseOrigin>) =
    map { movement -> movement.copy(purchase = bought[movement.requestId], sourcePurchase = movement.sourceId?.let(bought::get)) }
