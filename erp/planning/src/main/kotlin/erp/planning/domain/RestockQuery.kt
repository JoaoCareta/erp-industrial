package erp.planning.domain

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Keyed
import erp.shared.kernel.browserOffset
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.requireTyped
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private const val MICROSECOND_NANOS = 1_000L
private const val REFUSAL = "Confira o período, a base e o limite da reposição"

/** O saldo que a reposição compara: o físico ou o disponível. */
enum class RestockBasis(override val key: String) : Keyed {
    PHYSICAL("physical"),
    AVAILABLE("available"),
    ;

    override fun toString() = key
}

/**
 * O pedido de reposição conferido: período em ordem, base conhecida, limite não negativo com até duas casas (ADR 0016) e fuso a
 * até 18 horas de UTC.
 */
class RestockQuery private constructor(
    val from: LocalDate,
    val until: LocalDate,
    val basis: RestockBasis,
    val threshold: BigDecimal?,
    val offset: ZoneOffset?,
) {
    /** O consumo é somado na janela (início, fim], que recua 1 µs para incluir os dois dias inteiros no fuso [zone]. */
    fun window(zone: ZoneId): Pair<Instant, Instant> = from.atStartOfDay(zone).toInstant().minusNanos(MICROSECOND_NANOS) to
        until.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(MICROSECOND_NANOS)

    /**
     * Precisa repor quando o saldo da base não passa do limite informado ou, sem ele, fica abaixo do consumo do período, a regra
     * do Resumo semanal e do Painel: 0 contra 0 é saldo suficiente (terceiro dia, T2-02, decisão do usuário). O consumo
     * digitado como limite reproduz a planilha (aba 9, F:G), em que a igualdade repõe.
     */
    fun needsRestock(physical: BigDecimal, available: BigDecimal, consumed: BigDecimal): Boolean {
        val balance = if (basis == RestockBasis.AVAILABLE) available else physical
        return threshold?.let { balance <= it } ?: (balance < consumed)
    }

    companion object {
        /** [offset] em minutos, como o navegador informa. */
        fun of(from: LocalDate, until: LocalDate, basis: String, threshold: BigDecimal?, offset: Int?): RestockQuery {
            ensure(from <= until) { "A data final vem antes da inicial" }
            val chosen = ensureNotNull(keyed<RestockBasis>(basis)) { REFUSAL }
            ensure(threshold == null || threshold.signum() >= 0) { REFUSAL }
            threshold?.requireTyped()
            val zone = browserOffset(offset) { REFUSAL }
            BusinessDate.period(from, until)
            return RestockQuery(from, until, chosen, threshold, zone)
        }
    }
}
