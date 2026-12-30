package erp.stock.domain

import erp.shared.kernel.Quantity
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import java.time.Instant
import java.util.UUID

/**
 * O ajuste do estoque (ADR 0055): o físico vai do [current] que a tela mostrava ao [target] que há de verdade. A diferença é o que se
 * lança, para mais ou para menos, mesmo que o disponível fique negativo.
 */
data class StockTarget<T : Any>(val current: T, val target: T) {
    init {
        ensure(target != current) { "Informe um valor diferente do estoque atual" }
    }

    /** Sob a trava da conta: o [physical] de agora ainda é o que a pessoa viu. A repetição da mesma chave não confere. */
    fun requireSeen(physical: T) = ensureNoConflict(physical == current) { "O estoque atual mudou: confira o valor e ajuste de novo" }
}

/** O físico do razão, com sinal e até seis casas. */
private val SHOWN_BALANCE = Regex("""-?\d{1,12}(\.\d{1,6})?""")

/** O estoque atual do material como o servidor o mostrou, que pode ser negativo e ter mais casas que um lançamento. */
fun shownBalance(text: String): Quantity {
    ensure(SHOWN_BALANCE.matches(text)) { "Informe o estoque atual como a tela o mostra" }
    return Quantity.of(text.toBigDecimal())
}

/** Quanto o ajuste do material lança: positivo entra, negativo sai. */
fun StockTarget<Quantity>.change(): Quantity = target - current

/** O ajuste pedido de uma peça, na pronta ([stage] nula) ou numa etapa, em peças inteiras. */
data class PartAdjustment(val id: UUID, val partId: UUID, val stage: String?, val to: StockTarget<Long>) {
    /** Quantas peças entram (positivo) ou saem. */
    val change: Int get() = Math.toIntExact(to.target - to.current)

    /** O motivo gravado no histórico da peça, que diz de quanto para quanto; a repetição idêntica se reconhece por ele. */
    val reason: String get() = "De ${to.current} para ${to.target}"

    /** O que vai ao histórico de acessos: `Lateral · Pronta: de 40 para 25 peças`. */
    fun detail(name: String) = "$name · ${stage ?: "Pronta"}: de ${to.current} para ${counted(to.target, "peça", "peças")}"
}

/** O ajuste de um produto acabado, em unidades. */
data class FinishedAdjustment(val id: UUID, val productId: UUID, val to: StockTarget<Long>) {
    /** Verdadeiro quando a mesma chave já gravou este ajuste ([stored]); com outros dados, recusa. */
    fun repeats(stored: FinishedAdjustment?): Boolean {
        if (stored == null) return false
        ensureNoConflict(stored == this) { "Chave reutilizada com dados diferentes" }
        return true
    }

    /** O que vai ao histórico de acessos: `Kit Festa: de 10 para 8 unidades`. */
    fun detail(name: String) = "$name: de ${to.current} para ${counted(to.target, "unidade", "unidades")}"
}

/** Um ajuste no extrato do produto, com quem ajustou só para quem vê `stock.data.people`. */
data class FinishedAdjustmentEntry(
    val requestId: UUID,
    val previous: Long,
    val target: Long,
    val occurredAt: Instant,
    val actorName: String?,
)
