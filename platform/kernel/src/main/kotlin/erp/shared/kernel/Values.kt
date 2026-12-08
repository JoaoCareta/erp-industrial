package erp.shared.kernel

import java.math.BigDecimal
import java.math.RoundingMode

/** Fábrica onde a operação acontece. Saldos, ordens e históricos pertencem a uma fábrica. */
@JvmInline
value class PlantId(val value: String) {
    override fun toString() = value
}

/** Grupo empresarial dono dos cadastros e das fichas publicadas, compartilhados pelas suas fábricas. */
@JvmInline
value class GroupId(val value: String) {
    override fun toString() = value
}

/** Conta autenticada pelo provedor de identidade, identificada pelo emissor e pelo assunto do token. */
data class Actor(val issuer: String, val subject: String)

/** Motivo informado por uma pessoa para uma decisão registrada no histórico. */
@JvmInline
value class Reason private constructor(val text: String) {
    companion object {
        const val MAX_LENGTH = 500

        /** Limpa como qualquer texto digitado ([Text.clean]): motivo feito só de caracteres invisíveis é recusado. */
        fun of(text: String): Reason = Reason(Text.of(text, MAX_LENGTH) { "Informe um motivo de até $MAX_LENGTH caracteres" })
    }
}

/** Quantidades e valores decimais trafegam como texto com até 12 inteiros e seis casas, sem arredondamento. */
object DecimalText {
    private val pattern = Regex("""\d{1,12}(\.\d{1,6})?""")

    fun matches(text: String) = pattern.matches(text)

    /** Converte um decimal não negativo, ou falha com a mensagem informada. */
    fun parse(text: String, message: () -> String): BigDecimal {
        ensure(matches(text), message)
        return text.toBigDecimal()
    }

    /** Converte um decimal estritamente positivo, ou falha com a mensagem informada. */
    fun parsePositive(text: String, message: () -> String): BigDecimal = parse(text, message).also { ensure(it.signum() > 0, message) }
}

/** Limites de texto e de escala decimal comuns aos contratos e às colunas do banco. */
object Limits {
    /** Observação, motivo ou origem digitados por uma pessoa. */
    const val NOTE = 500

    /**
     * Nome de um cadastro, de um fornecedor, de um terceiro ou da pessoa na auditoria, VARCHAR(160); a OS e o extrato
     * copiam o nome do item.
     */
    const val NAME = 160

    /** Nome de uma etapa do roteiro, na ficha e na taxa por etapa dos custos, VARCHAR(80). */
    const val STEP_NAME = 80

    /** Canal de venda digitado numa venda ou numa simulação, VARCHAR(120). */
    const val SALE_CHANNEL = 120

    /** Casas decimais do razão de estoque, DECIMAL(18,6). */
    const val LEDGER_SCALE = 6

    /** Casas do custo unitário antes do arredondamento final. */
    const val UNIT_COST_SCALE = 12
}

private val ledgerLimit = BigDecimal("1000000000000")

/** Quantidade positiva representável no razão de estoque, DECIMAL(18,6), sem arredondamento. */
fun BigDecimal.fitsMaterialLedger(): Boolean = signum() > 0 && this < ledgerLimit && stripTrailingZeros().scale() <= Limits.LEDGER_SCALE

/** Representação decimal canônica usada nos contratos: sem zeros à direita e sem notação científica. */
fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

/** Valor em reais arredondado a centavos, meio para cima. */
fun BigDecimal.roundedToCents(): BigDecimal = setScale(2, RoundingMode.HALF_UP)

/** Valor em reais dividido por [divisor], arredondado a centavos meio para cima. */
fun BigDecimal.dividedToCents(divisor: BigDecimal): BigDecimal = divide(divisor, 2, RoundingMode.HALF_UP)

/**
 * Inteiro dividido por [divisor], ao inteiro mais próximo, meio para longe do zero: os centavos de uma parte em pontos-base
 * (`centavos × pontos ÷ 10.000`) ou os pontos-base de uma razão entre centavos, como a margem, que pode ser negativa.
 */
fun Long.dividedToNearest(divisor: Long): Long =
    BigDecimal.valueOf(this).divide(BigDecimal.valueOf(divisor), 0, RoundingMode.HALF_UP).longValueExact()

/** Quantidade decimal exata, sem arredondamento. Iguais pelo valor, não pela escala; no contrato, texto sem zeros à direita. */
class Quantity private constructor(val value: BigDecimal) : Comparable<Quantity> {
    operator fun plus(other: Quantity) = Quantity(value + other.value)

    operator fun minus(other: Quantity) = Quantity(value - other.value)

    operator fun unaryMinus() = Quantity(value.negate())

    val isZero get() = value.signum() == 0

    override fun compareTo(other: Quantity) = value.compareTo(other.value)

    override fun equals(other: Any?) = other is Quantity && value.compareTo(other.value) == 0

    override fun hashCode() = value.stripTrailingZeros().hashCode()

    override fun toString() = value.plain()

    companion object {
        val ZERO = Quantity(BigDecimal.ZERO)

        fun of(value: BigDecimal) = Quantity(value)
    }
}

/**
 * Custo unitário em reais com a precisão intermediária ([Limits.UNIT_COST_SCALE] casas, meio para cima), antes do
 * arredondamento final a centavos (`Money.of`, ADR 0008). É o que Compras e o Estoque publicam para a simulação de custos.
 * Iguais pelo valor, não pela escala.
 */
class UnitCost private constructor(val amount: BigDecimal) {
    override fun equals(other: Any?) = other is UnitCost && amount.compareTo(other.amount) == 0

    override fun hashCode() = amount.stripTrailingZeros().hashCode()

    override fun toString() = amount.plain()

    companion object {
        fun of(amount: BigDecimal) = UnitCost(amount.setScale(Limits.UNIT_COST_SCALE, RoundingMode.HALF_UP))
    }
}

/** Percentual em pontos-base: 10.000 pontos são 100%. No contrato, o número inteiro de pontos. */
@JvmInline
value class BasisPoints(val value: Long) {
    companion object {
        /** Os 100%: comissão, pagamento e imposto de um canal somam no máximo isto. */
        const val WHOLE = 10_000L

        /** Os 100% como as mensagens o escrevem. */
        const val WHOLE_TEXT = "100%"
    }
}

/** Valor em reais com centavos. Iguais pelo valor; no contrato, texto com duas casas. */
class Money private constructor(val amount: BigDecimal) : Comparable<Money> {
    operator fun plus(other: Money) = Money(amount + other.amount)

    operator fun times(units: Int) = Money(amount * units.toBigDecimal())

    /** Valor por unidade de [quantity], com [scale] casas, arredondado meio para cima. */
    fun per(quantity: Quantity, scale: Int = 2): BigDecimal = amount.divide(quantity.value, scale, RoundingMode.HALF_UP)

    override fun compareTo(other: Money) = amount.compareTo(other.amount)

    override fun equals(other: Any?) = other is Money && amount.compareTo(other.amount) == 0

    override fun hashCode() = amount.stripTrailingZeros().hashCode()

    override fun toString(): String = amount.toPlainString()

    /** O valor em centavos, exato porque o dinheiro tem sempre duas casas. */
    val cents: Long get() = amount.movePointRight(2).longValueExact()

    companion object {
        val ZERO = of(BigDecimal.ZERO)

        fun of(value: BigDecimal) = Money(value.setScale(2, RoundingMode.HALF_UP))

        fun ofCents(cents: Long) = Money(BigDecimal.valueOf(cents, 2))
    }
}
