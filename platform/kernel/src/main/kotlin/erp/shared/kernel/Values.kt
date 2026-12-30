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
        const val MAX_LENGTH = Limits.NOTE

        /** Limpa como qualquer texto digitado ([Text.clean]): motivo feito só de caracteres invisíveis é recusado. */
        fun of(text: String): Reason = Reason(Text.of(text, MAX_LENGTH) { "Informe um motivo de até $MAX_LENGTH caracteres" })
    }
}

/**
 * Quantidades e valores decimais digitados trafegam como texto com até 12 inteiros, sem arredondamento. Fora do formato, a
 * recusa é a do chamador; com mais de [Limits.TYPED_SCALE] casas, a mensagem única [TYPED_DECIMALS_REFUSAL] (ADR 0016).
 */
object DecimalText {
    private val pattern = Regex("""\d{1,12}(\.\d+)?""")

    fun matches(text: String) = pattern.matches(text)

    /** Converte um decimal não negativo com até duas casas, ou falha com a mensagem informada. */
    fun parse(text: String, message: () -> String): BigDecimal {
        ensure(matches(text), message)
        return text.toBigDecimal().requireTyped()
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

    /** Nome de um cadastro da administração (pessoa, perfil, equipe ou setor), VARCHAR(128). */
    const val RECORD_NAME = 128

    /** Nome de uma etapa do roteiro, na ficha e na taxa por etapa dos custos, VARCHAR(80). */
    const val STEP_NAME = 80

    /** Parâmetros de uma etapa do roteiro e do setor que os cadastra. */
    const val STEP_PARAMETERS = 20

    /** Canal de venda digitado numa venda ou numa simulação, VARCHAR(120). */
    const val SALE_CHANNEL = 120

    /** Casas decimais do razão de estoque, DECIMAL(18,6). */
    const val LEDGER_SCALE = 6

    /** Casas do custo unitário antes do arredondamento final. */
    const val UNIT_COST_SCALE = 12

    /** Casas de qualquer decimal que uma pessoa digita: dinheiro, tempo, peso, quantidade (ADR 0016). */
    const val TYPED_SCALE = 2

    /**
     * Casas da quantidade de matéria-prima digitada numa ficha (ADR 0018), a exceção ao [TYPED_SCALE]: 1 GL de tinta rende
     * 270 placas, 0,0037 GL por placa.
     */
    const val SHEET_QUANTITY_SCALE = 4
}

/** A recusa única do decimal digitado com mais de [Limits.TYPED_SCALE] casas; a tela mostra o mesmo texto. */
const val TYPED_DECIMALS_REFUSAL = "Informe no máximo ${Limits.TYPED_SCALE} casas decimais"

/** A recusa da quantidade de matéria-prima da ficha com mais de [Limits.SHEET_QUANTITY_SCALE] casas (ADR 0018); a tela mostra a mesma. */
const val SHEET_QUANTITY_REFUSAL = "Informe no máximo ${Limits.SHEET_QUANTITY_SCALE} casas decimais"

private val ledgerLimit = BigDecimal("1000000000000")

/** Quantidade positiva representável no razão de estoque, DECIMAL(18,6), sem arredondamento. */
fun BigDecimal.fitsMaterialLedger(): Boolean = signum() > 0 && this < ledgerLimit && stripTrailingZeros().scale() <= Limits.LEDGER_SCALE

/** Tem no máximo [scale] casas, pelo valor: `1.100` é `1.1`. */
private fun BigDecimal.hasScale(scale: Int) = stripTrailingZeros().scale() <= scale

/**
 * Decimal que uma pessoa digita (ADR 0016): positivo (ou zero, com [zero], onde o campo aceita zero), abaixo de 10¹² e com até
 * [Limits.TYPED_SCALE] casas.
 */
fun BigDecimal.fitsTyped(zero: Boolean = false): Boolean =
    signum() >= (if (zero) 0 else 1) && this < ledgerLimit && hasScale(Limits.TYPED_SCALE)

/** O decimal digitado, ou a recusa [TYPED_DECIMALS_REFUSAL] quando ele tem mais de [Limits.TYPED_SCALE] casas. */
fun BigDecimal.requireTyped(): BigDecimal = also { ensure(hasScale(Limits.TYPED_SCALE)) { TYPED_DECIMALS_REFUSAL } }

/** A quantidade de matéria-prima digitada numa ficha, ou a recusa [SHEET_QUANTITY_REFUSAL] com mais de quatro casas (ADR 0018). */
fun BigDecimal.requireSheetQuantity(): BigDecimal = also { ensure(hasScale(Limits.SHEET_QUANTITY_SCALE)) { SHEET_QUANTITY_REFUSAL } }

/**
 * O valor salvo ou calculado arredondado meio para cima a [scale] casas ([Limits.TYPED_SCALE], ou as quatro da quantidade de
 * matéria-prima da ficha), para virar um campo digitado.
 */
fun BigDecimal.roundedTyped(scale: Int = Limits.TYPED_SCALE): BigDecimal = setScale(scale, RoundingMode.HALF_UP)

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

    /** O valor de [quantity] unidades a este preço por unidade, arredondado meio para cima aos centavos. */
    operator fun times(quantity: Quantity) = of(amount * quantity.value)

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
