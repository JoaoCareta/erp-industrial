package erp.planning.domain

import erp.planning.api.DaySale
import erp.planning.api.Direction
import erp.shared.kernel.Limits
import erp.shared.kernel.Quantity
import erp.stock.api.planning.ItemUse
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A quinzena da análise: os 15 dias corridos até hoje, no fuso da fábrica. */
internal const val FORTNIGHT_DAYS = 15

/** Abaixo desta variação (em fração), a saída é "estável". */
private val STEADY_BAND = BigDecimal("0.05")

/** O dia do meio da reta (x̄ de 1..15) e Σ(x − x̄)². */
private const val MID_DAY = 8
private val SPREAD = BigDecimal(280)
private val OFFSETS = (1..FORTNIGHT_DAYS).map { BigDecimal(it - MID_DAY) }

/** O previsto é 15 × o ritmo de hoje: Σy + 15·(15 − x̄)/Σ(x − x̄)² · Σ(x − x̄)·y; o peso 105/280 é exato em decimal. */
private val PACE_WEIGHT = BigDecimal("0.375")

/**
 * A saída de um item nos 15 dias ([total]) e a tendência: o previsto para os próximos 15 dias se o ritmo de hoje (a reta dos
 * mínimos quadrados no 15º dia) se mantiver, a inclinação por dia e a variação do previsto sobre o total.
 */
internal data class Trend(val total: Quantity, val forecast: Quantity, val slope: Quantity, val change: Quantity, val direction: Direction)

/** A janela de hoje − 14 até hoje; a sugestão vale de amanhã até [next]. */
internal data class Window(val today: LocalDate) {
    val first: LocalDate = today.minusDays(FORTNIGHT_DAYS - 1L)
    val next: LocalDate = today.plusDays(FORTNIGHT_DAYS.toLong())

    /** O índice do dia na janela (0 é o primeiro), ou nulo fora dela. */
    fun day(date: LocalDate): Int? = ChronoUnit.DAYS.between(first, date).toInt().takeIf { it in 0 until FORTNIGHT_DAYS }

    fun start(zone: ZoneId): Instant = first.atStartOfDay(zone).toInstant()

    /** A próxima meia-noite da fábrica, quando a janela anda um dia. */
    fun expiresAt(zone: ZoneId): Instant = today.plusDays(1).atStartOfDay(zone).toInstant()
}

/** A tendência da série diária de 15 dias. */
internal fun trend(series: List<Quantity>): Trend {
    require(series.size == FORTNIGHT_DAYS) { "A série tem $FORTNIGHT_DAYS dias" }
    val ys = series.map { it.value }
    val total = ys.fold(BigDecimal.ZERO, BigDecimal::add)
    val sxy = ys.zip(OFFSETS, BigDecimal::multiply).fold(BigDecimal.ZERO, BigDecimal::add)
    val forecast = (total + PACE_WEIGHT * sxy).max(BigDecimal.ZERO)
    val change =
        if (total.signum() == 0) BigDecimal.ZERO else forecast.divide(total, Limits.LEDGER_SCALE, RoundingMode.HALF_UP) - BigDecimal.ONE
    return Trend(
        Quantity.of(total),
        Quantity.of(forecast),
        Quantity.of(sxy.divide(SPREAD, Limits.LEDGER_SCALE, RoundingMode.HALF_UP)),
        Quantity.of(change),
        direction(change),
    )
}

internal fun direction(change: BigDecimal): Direction = when {
    change >= STEADY_BAND -> Direction.UP
    change <= STEADY_BAND.negate() -> Direction.DOWN
    else -> Direction.STEADY
}

/** A saída de cada item por dia da fábrica; o que cai fora da janela fica de fora. */
internal fun dailyByInstant(uses: List<ItemUse>, zone: ZoneId, window: Window): Map<UUID, List<Quantity>> =
    window.series(uses.map { Dated(it.itemId, it.at.atZone(zone).toLocalDate(), it.quantity) })

/** As unidades vendidas de cada produto por data comercial. */
internal fun dailyByDate(sales: List<DaySale>, window: Window): Map<UUID, List<Quantity>> =
    window.series(sales.map { Dated(it.productId, it.date, Quantity.of(BigDecimal.valueOf(it.units))) })

private data class Dated(val item: UUID, val date: LocalDate, val quantity: Quantity)

private fun Window.series(entries: List<Dated>): Map<UUID, List<Quantity>> {
    val days = HashMap<UUID, Array<Quantity>>()
    entries.forEach { entry ->
        val index = day(entry.date) ?: return@forEach
        val row = days.getOrPut(entry.item) { Array(FORTNIGHT_DAYS) { Quantity.ZERO } }
        row[index] += entry.quantity
    }
    return days.mapValues { it.value.toList() }
}
