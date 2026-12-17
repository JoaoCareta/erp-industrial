package erp.productivity.domain

import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.roundedTyped
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/** Máquina parada para manutenção: os minutos saem, no dia, do setor que ela tinha. */
data class Stop(val sectorId: String, val day: LocalDate, val minutes: Int)

/**
 * Um setor no período. Sem horário nas equipes dele, [teamMinutes] e [availableMinutes] são nulos; [percent], também quando não
 * sobra hora disponível. [untimed] são as peças boas de etapas sem tempo na ficha: a produtividade real é maior.
 * [unscheduledDays] são os dias com apontamento na fábrica em que nenhuma equipe do setor tinha horário: o que ele fez neles entra
 * sem horas. Sem [sectorId], a linha soma as etapas que já não têm setor.
 */
data class SectorProductivity(
    val sectorId: String?,
    val sector: String?,
    val good: Long,
    val lost: Long,
    val teamMinutes: Long?,
    val stoppedMinutes: Long,
    val availableMinutes: Long?,
    val producedMinutes: Long,
    val percent: Long?,
    val untimed: Long,
    val unscheduledDays: Int,
)

/** Os minutos da ficha ([times]) nas peças boas, sem arredondar, e as boas de etapas sem tempo nela. */
internal fun List<StageDone>.timed(times: Map<StageKey, Quantity>): Pair<BigDecimal, Long> {
    fun timeOf(work: StageDone) = times[work.stage]?.value ?: BigDecimal.ZERO
    return sumOf { it.good.toBigDecimal() * timeOf(it) } to filter { timeOf(it).signum() == 0 }.sumOf { it.good }
}

/**
 * O trabalho de um período: o que foi apontado ([done]), os minutos de cada etapa na ficha ([times]), as horas das equipes por
 * setor e dia ([hours]), as paradas e os dias com apontamento na fábrica. O dia sem nenhum (feriado, recesso) não conta horas.
 */
class WorkedPeriod(
    private val done: List<StageDone>,
    private val times: Map<StageKey, Quantity>,
    private val hours: Map<String, Map<LocalDate, Long>>,
    private val stops: List<Stop>,
    private val activeDays: Set<LocalDate>,
) {
    /** Uma linha por setor de [names] com horário, produção ou parada, por nome; a sem setor, só com produção, no fim. */
    fun sectors(names: Map<String, String>): List<SectorProductivity> {
        val stopped = stops.map { it.sectorId }.filter(names::containsKey)
        val rows = (done.map { it.sectorId } + hours.keys + stopped).distinct().map { row(it, names[it]) }
        return rows.sortedWith(compareBy<SectorProductivity> { it.sectorId == null }.thenBy(Text.ALPHABETICAL) { it.sector.orEmpty() })
    }

    /** Os dias de trabalho antes de [today] que ficaram fora da conta porque ninguém apontou na fábrica. */
    fun discountedDays(today: LocalDate): List<LocalDate> = hours.values.flatMap { days -> days.filterValues { it > 0 }.keys }
        .filter { it < today && it !in activeDays }.distinct().sorted()

    private fun row(id: String?, name: String?): SectorProductivity {
        val work = done.filter { it.sectorId == id }
        val team = hours[id]?.filterKeys { it in activeDays }
        val stopped = team.orEmpty().entries.sumOf { (day, minutes) -> minOf(minutes, stoppedOn(id, day)) }
        val available = team?.let { it.values.sum() - stopped }
        val (produced, untimed) = work.timed(times)
        return SectorProductivity(
            id,
            name,
            work.sumOf { it.good },
            work.sumOf { it.lost },
            team?.values?.sum(),
            stopped,
            available,
            produced.roundedTyped(0).longValueExact(),
            available?.let { percentOf(produced, it) },
            untimed,
            (activeDays - hours[id].orEmpty().keys).size,
        )
    }

    private fun stoppedOn(id: String?, day: LocalDate): Long =
        stops.filter { it.sectorId == id && it.day == day }.sumOf { it.minutes.toLong() }
}

private val HUNDRED = BigDecimal("100")

/** [produced] em % de [available], ao inteiro mais próximo; nulo sem minutos disponíveis. */
internal fun percentOf(produced: BigDecimal, available: Long): Long? = if (available <= 0) {
    null
} else {
    (produced * HUNDRED).divide(available.toBigDecimal(), MathContext.DECIMAL128).roundedTyped(0).longValueExact()
}
