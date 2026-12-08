package erp.stock.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.shared.kernel.Caps
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.forbidden
import erp.shared.kernel.moneyText
import erp.shared.kernel.notFound
import erp.stock.api.MovementKind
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

/** A chave da requisição tem escopo de fábrica: a mesma chave não lança em outro material. */
fun requireFreeKey(usedByOtherMaterial: Boolean) = ensureNoConflict(!usedByOtherMaterial) { "Chave já utilizada para outro material" }

data class LedgerEntry(val requestId: UUID, val kind: MovementKind, val quantity: Quantity, val sourceId: UUID?)

/** Lançamento pedido por uma pessoa. A chave da requisição torna a repetição idempotente. */
sealed interface Posting {
    val request: UUID

    /** As chaves cujos lançamentos o livro-razão consulta: a do pedido e, no estorno, a do movimento de origem. */
    fun keys(): Set<UUID>

    data class Incoming(override val request: UUID, val kind: MovementKind, val quantity: Quantity, val unit: UUID) : Posting {
        init {
            require(kind == MovementKind.OPENING || kind == MovementKind.RECEIPT)
        }

        override fun keys() = setOf(request)
    }

    data class Reversal(override val request: UUID, val source: UUID) : Posting {
        override fun keys() = setOf(request, source)
    }
}

/**
 * Livro-razão de um material na fábrica. Garante: disponível nunca negativo, estorno único e somente de abertura ou entrada,
 * unidade igual à da conta, abertura só em extrato vazio e estorno sem atingir unidades internas já vinculadas.
 *
 * O extrato não vem inteiro, porque cresce com o tempo: [keyed] traz só os lançamentos das [Posting.keys] (a repetição, a
 * origem do estorno e o estorno já feito), e o saldo [physical] e o tamanho do extrato ([movements]) vêm somados do banco.
 */
class MaterialLedger(
    private val account: StockAccount,
    private val keyed: List<LedgerEntry>,
    val physical: Quantity,
    private val movements: Long,
    private val reserved: Quantity,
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
        ensureNoConflict(available + delta >= Quantity.ZERO) { "Saldo disponível insuficiente" }
        if (posting is Posting.Reversal) {
            ensureNoConflict(physical + delta >= unspentInternal()) {
                "O estorno atingiria unidades de produção interna vinculadas a outras entradas"
            }
        }
        return delta
    }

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

/** Só entradas são estornáveis; consumo, reserva e o próprio estorno não. */
private val REVERSIBLE = setOf(MovementKind.OPENING, MovementKind.RECEIPT)

/**
 * Custo unitário do inventário inicial, em reais com duas casas (ADR 0008). A simulação de custos usa este valor enquanto o
 * material não tiver compra: o inventário registra só a quantidade, e sem ele o material ficaria sem preço.
 */
object OpeningCost {
    const val INVALID = "Informe o custo unitário em reais, com até duas casas decimais"

    /** O custo a gravar, ou `null` quando [text] repete o custo [current]: a repetição não grava nem audita. */
    fun change(current: BigDecimal?, text: String): Money? {
        val cost = moneyText(text, Caps.UNIT_PRICE) { INVALID }
        return cost.takeUnless { current != null && Money.of(current) == cost }
    }

    /** Só quem vê o custo do estoque na fábrica inteira informa o custo de abertura; o [scope] segue para o extrato. */
    fun requireVisible(scope: RecordScope): RecordScope {
        if (!scope.shows(Permission.STOCK_COSTS)) forbidden()
        return scope
    }

    /** O que a auditoria registra: o custo anterior e o novo. */
    fun audited(current: BigDecimal?, cost: Money) = "${current?.let { Money.of(it) } ?: "sem custo"} -> $cost"

    /**
     * O custo é gravado sob o bloqueio da conta, que nasce no primeiro lançamento: sem ela não há estoque a valorizar.
     * Sem conta, o material fora do cadastro do grupo ([known]) é ausente, não um inventário por registrar.
     */
    fun requireOpened(account: StockAccount?, known: () -> Boolean) {
        if (account != null) return
        if (!known()) notFound("Material ausente")
        conflict("Registre o inventário inicial antes de informar o custo")
    }
}

/** Quantidade de material reservada, consumida ou liberada por uma OS. */
fun requireLedgerQuantity(quantity: BigDecimal) = ensureNoConflict(quantity.fitsMaterialLedger()) {
    "Informe uma quantidade positiva com até 12 dígitos inteiros e seis casas decimais"
}
