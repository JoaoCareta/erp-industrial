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

        fun of(text: String): Reason {
            val trimmed = text.trim()
            ensure(trimmed.length in 1..MAX_LENGTH) { "Informe um motivo de até $MAX_LENGTH caracteres" }
            return Reason(trimmed)
        }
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

    /** Nome de terceiro ou de fornecedor. */
    const val PARTY_NAME = 160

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

/** Valor monetário em reais com centavos, arredondado meio para cima. */
fun BigDecimal.money(): String = setScale(2, RoundingMode.HALF_UP).toPlainString()
