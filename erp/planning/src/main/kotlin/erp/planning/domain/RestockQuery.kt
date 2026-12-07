package erp.planning.domain

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Keyed
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Quantos minutos o fuso informado pode se afastar de UTC. */
private const val MAX_OFFSET_MINUTES = 1080
private const val SECONDS_PER_MINUTE = 60
private const val MICROSECOND_NANOS = 1_000L
private const val REFUSAL = "Confira o período, a base e o limite da reposição"

/** O saldo que a reposição compara: o físico ou o disponível. */
enum class RestockBasis(override val key: String) : Keyed {
    PHYSICAL("physical"),
    AVAILABLE("available"),
    ;

    override fun toString() = key
}

/** O pedido de reposição conferido: período em ordem, base conhecida, limite não negativo e fuso a até 18 horas de UTC. */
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

    /** Precisa repor quando o saldo da base não passa do limite informado ou, sem ele, do consumo do período. */
    fun needsRestock(physical: BigDecimal, available: BigDecimal, consumed: BigDecimal): Boolean =
        (if (basis == RestockBasis.AVAILABLE) available else physical) <= (threshold ?: consumed)

    companion object {
        /** [offset] em minutos, como o navegador informa. */
        fun of(from: LocalDate, until: LocalDate, basis: String, threshold: BigDecimal?, offset: Int?): RestockQuery {
            ensure(from <= until) { REFUSAL }
            val chosen = ensureNotNull(keyed<RestockBasis>(basis)) { REFUSAL }
            ensure(threshold == null || threshold.signum() >= 0) { REFUSAL }
            ensure(offset == null || offset in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES) { REFUSAL }
            BusinessDate.period(from, until)
            return RestockQuery(from, until, chosen, threshold, offset?.let { ZoneOffset.ofTotalSeconds(it * SECONDS_PER_MINUTE) })
        }
    }
}
