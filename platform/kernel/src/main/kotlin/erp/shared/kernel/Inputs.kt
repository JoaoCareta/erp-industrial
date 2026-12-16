package erp.shared.kernel

import java.math.BigDecimal
import java.math.BigInteger
import java.text.Collator
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.Normalizer
import java.text.RuleBasedCollator
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** O símbolo do real nas mensagens, como em "R$/hora"; o valor formatado sai pelo [Caps.text] ou pelo `Shown`. */
const val REAL_SYMBOL = "R$"

/** Tetos de negócio para o que uma pessoa digita. Acima deles o valor é quase certamente um erro de digitação. */
object Caps {
    /** Kits num lançamento: OS, venda, inventário inicial, expedição, envio a terceiros. */
    const val KITS = 1_000_000

    /** Peças ou unidades num lançamento de chão de fábrica. */
    const val UNITS = 100_000_000

    /** Preço ou custo unitário em reais. */
    val UNIT_PRICE = BigDecimal("1000000000")

    /** [UNIT_PRICE] em centavos, para os valores que trafegam como inteiro (canais de venda). */
    val UNIT_PRICE_CENTS: Long = UNIT_PRICE.movePointRight(2).longValueExact()

    /** Valor total de um documento (compra, encerramento de OS) em reais. */
    val DOCUMENT = BigDecimal("100000000000")

    private val BILLION = BigDecimal("1000000000")

    /** O teto [cap], múltiplo de um bilhão de reais, como as mensagens o escrevem: "R$ 1 bilhão", "R$ 100 bilhões". */
    fun text(cap: BigDecimal): String {
        val billions = cap.divide(BILLION).toBigIntegerExact()
        return "$REAL_SYMBOL $billions " + if (billions == BigInteger.ONE) "bilhão" else "bilhões"
    }

    /** O teto [cap] como a tela escreve um valor em reais ("R$ 1.000.000.000,00"): a recusa diz o mesmo teto que a tela. */
    fun amount(cap: BigDecimal): String =
        "$REAL_SYMBOL " + DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.forLanguageTag("pt-BR"))).format(cap)
}

/** Data de um fato de negócio: entre [FIRST] e o dia corrente no fuso da fábrica. */
object BusinessDate {
    val FIRST: LocalDate = LocalDate.of(2000, 1, 1)

    /** Fim de período aceito em consultas; evita estouro em `plusDays` e períodos sem sentido. */
    val LAST_QUERY: LocalDate = LocalDate.of(2100, 12, 31)

    fun of(date: LocalDate, today: LocalDate): LocalDate {
        ensure(date in FIRST..today) { "Informe uma data entre 01/01/2000 e hoje" }
        return date
    }

    /** Período de consulta dentro da faixa suportada e de no máximo 1 ano, para que um relatório não varra o histórico inteiro. */
    fun period(from: LocalDate, until: LocalDate) {
        ensure(from in FIRST..LAST_QUERY && until in FIRST..LAST_QUERY) { "Informe um período entre 2000 e 2100" }
        ensure(!until.isAfter(from.plusYears(1))) { "O período máximo é de 1 ano" }
    }

    /** O início não passa do fim; sem uma das datas, não há o que conferir. */
    fun ordered(from: LocalDate?, until: LocalDate?) =
        ensure(from == null || until == null || from <= until) { "A data inicial não pode ser posterior à data final" }
}

/** Quantos minutos o fuso que o navegador informa pode se afastar de UTC: 18 horas. */
const val MAX_OFFSET_MINUTES = 1080

/**
 * O fuso que o navegador informa em [minutes], como no Planejamento e no Painel; nulo sem deslocamento. Além de
 * [MAX_OFFSET_MINUTES], recusa com [refusal].
 */
fun browserOffset(minutes: Int?, refusal: () -> String): ZoneOffset? {
    ensure(minutes == null || minutes in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES, refusal)
    return minutes?.let { ZoneOffset.ofTotalSeconds(Duration.ofMinutes(it.toLong()).toSeconds().toInt()) }
}

/**
 * Texto digitado por uma pessoa: NFKC, sem caracteres de controle ou invisíveis e sem espaços nas pontas. O "ª" e o "º" ficam
 * como digitados ("2ª conferência", A2-27): o NFKC os trocaria por "a" e "o".
 */
object Text {
    private val invisible = Regex("""[\p{Cc}\p{Cf}]""")
    private val outsideOrdinals = Regex("[^ªº]+")

    fun clean(raw: String): String =
        raw.replace(outsideOrdinals) { Normalizer.normalize(it.value, Normalizer.Form.NFKC) }.replace(invisible, "").trim()

    /** Texto obrigatório de até [max] caracteres. */
    fun of(raw: String, max: Int, message: () -> String): String {
        val text = clean(raw)
        ensure(text.length in 1..max, message)
        return text
    }

    /** A recusa como frase da tela, com ponto final (Dia na fábrica, R1-11); a que já termina com pontuação fica como está. */
    fun sentence(text: String): String = if (text.endsWith('.') || text.endsWith('!') || text.endsWith('?')) text else "$text."

    /** A lista de uma mensagem como a frase a escreve: "a", "a e b", "a, b e c". */
    fun series(items: List<String>): String =
        if (items.size > 1) items.dropLast(1).joinToString(", ") + " e " + items.last() else items.joinToString()

    /** Chave de comparação sem caixa e sem acento, para unicidade de códigos e nomes; "2ª" e "2a" dão a mesma chave. */
    fun key(text: String): String =
        Normalizer.normalize(clean(text), Normalizer.Form.NFKD).replace(Regex("""\p{M}+"""), "").lowercase(Locale.ROOT)

    /**
     * A ordem alfabética do português para as listas por nome: "Árvore" antes de "Telhado" e "corte" entre "Brasagem" e
     * "Zincagem". O JDK ignora o espaço e o hífen; a regra do fim os põe antes das letras, como no banco e na tela: "Maria
     * Teste" antes de "Mariana". Uma instância só, compartilhada: o `compare` do `Collator` do JDK é sincronizado.
     */
    val ALPHABETICAL: Comparator<Any?> =
        RuleBasedCollator((Collator.getInstance(Locale.forLanguageTag("pt-BR")) as RuleBasedCollator).rules + "&'_'<' '<'-'")
}

/** Login do diretório: só minúsculas sem acento, dígitos, ponto, sublinhado e hífen. */
object Login {
    const val MIN = 3
    const val MAX = 64
    private val pattern = Regex("""[a-z0-9._-]{$MIN,$MAX}""")

    fun valid(login: String) = pattern.matches(login)
}

/** O texto é um valor em reais com até duas casas, de zero até [max]: a única forma de dinheiro digitado no sistema. */
fun isMoneyText(text: String, max: BigDecimal) = MONEY.matches(text) && text.toBigDecimal() <= max

/** Valor em reais com até duas casas, de zero até [max]. */
fun moneyText(text: String, max: BigDecimal, message: () -> String): Money {
    ensure(isMoneyText(text, max), message)
    return Money.of(text.toBigDecimal())
}

private val MONEY = Regex("""\d{1,13}(\.\d{1,2})?""")

/** O texto é um valor em reais com até duas casas, mas acima de [max]: a recusa fala do teto, e não do formato. */
fun isAboveCap(text: String, max: BigDecimal) = WHOLE_MONEY.matches(text) && text.toBigDecimal() > max

private val WHOLE_MONEY = Regex("""\d+(\.\d{1,2})?""")
