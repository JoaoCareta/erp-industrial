package erp.production.domain

import erp.access.api.WorkWindow
import erp.production.api.StageReport
import erp.production.api.StageSectors
import erp.shared.kernel.Actor
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.notFound
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** O maior tempo de um apontamento, em minutos: 99 h 59. */
const val WORKED_MINUTES_MAX = 5999

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24L * MINUTES_PER_HOUR

/** O tempo de um apontamento: [startedAt] (UTC) só pelo relógio; [typed] quando a pessoa informou. */
data class Worked(val startedAt: LocalDateTime?, val minutes: Long, val typed: Boolean)

/**
 * O horário da fábrica para medir o tempo: o fuso [zone], os setores [sectors] e os trechos [windows] de um setor entre dois
 * dias. Setores e trechos só são lidos quando o apontamento tem início.
 */
class PlantHours(
    val zone: ZoneId,
    val sectors: () -> StageSectors,
    val windows: (sectorId: String, from: LocalDate, until: LocalDate) -> Map<LocalDate, List<WorkWindow>>,
)

/** O tempo trabalhado de uma etapa: o relógio entre o início e o apontamento, só dentro do horário do setor, ou o tempo informado. */
object WorkedTime {
    /**
     * Minutos de [from] a [to] (hora da fábrica) dentro dos trechos de cada dia; trechos sobrepostos contam uma vez. [windows]
     * vazio é setor sem horário: vale o relógio inteiro. Com horário, o dia ausente do mapa ou com lista vazia é folga e conta 0.
     */
    fun clipped(from: LocalDateTime, to: LocalDateTime, windows: Map<LocalDate, List<WorkWindow>>): Long {
        if (windows.isEmpty()) return to.minuteOfEpoch() - from.minuteOfEpoch()
        return (from.toLocalDate().toEpochDay()..to.toLocalDate().toEpochDay()).sumOf { day -> inDay(day, from, to, windows) }
    }

    /**
     * Com início aberto, o relógio cortado ([typed] é ignorado); sem ele, o tempo informado, obrigatório, de 1 a
     * [WORKED_MINUTES_MAX]. [startedAt] e [at] chegam em UTC; o corte é na hora da [zone] da fábrica.
     */
    fun of(startedAt: LocalDateTime?, typed: Int?, at: LocalDateTime, zone: ZoneId, windows: Map<LocalDate, List<WorkWindow>>): Worked {
        if (startedAt != null) return Worked(startedAt, clipped(local(startedAt, zone), local(at, zone), windows), false)
        ensure(typed != null) { "Informe quanto tempo levou" }
        return Worked(null, corrected(checkNotNull(typed)), true)
    }

    /**
     * Fecha o tempo do apontamento [command] de [me] na [order], às [at] (UTC). O início que ele consome é o de [me] naquela peça
     * e etapa, entre os inícios [open] da OS; o de outra pessoa continua aberto. Com início, os trechos vêm do horário [hours]
     * do setor da etapa, do dia do início ao do apontamento na hora da fábrica. O setor da etapa é resolvido como no Kanban e na
     * produtividade ([StageSectors]): o `sectorId` quando é de um setor da fábrica, senão o nome (OS antiga); a etapa sem setor
     * conta o relógio inteiro. Sem início, vale o tempo informado ([of]). Devolve o início consumido, ou nulo, e o tempo.
     */
    fun close(
        order: ProductionOrder,
        open: List<StageStart>,
        me: Actor,
        command: StageCommand,
        at: LocalDateTime,
        hours: PlantHours,
    ): Pair<StageStart?, Worked> {
        val zone = hours.zone
        val start = open.find { it.actor == me && it.pieceIndex == command.pieceIndex && it.stepIndex == command.stepIndex }
            ?: return null to of(null, command.typedMinutes, at, zone, emptyMap())
        val step = order.route(command.pieceIndex)?.getOrNull(command.stepIndex)
        val sector = step?.let { hours.sectors().resolve(it.name, it.sectorId) }
        val windows = if (sector == null) emptyMap() else hours.windows(sector, day(start.since, zone), day(at, zone))
        return start to of(start.since, command.typedMinutes, at, zone, windows)
    }

    /** A correção do administrador: de 1 a [WORKED_MINUTES_MAX]. */
    fun corrected(minutes: Int): Long {
        ensure(minutes in 1..WORKED_MINUTES_MAX) { "Informe um tempo de 1 min a 99 h 59" }
        return minutes.toLong()
    }

    /**
     * A chave de correção já gravada ([used]: apontamento e minutos): repete com os mesmos dados, e o comando sai sem gravar;
     * com outros, é conflito. Sem chave gravada, devolve falso.
     */
    fun repeats(used: Pair<UUID, Long>?, report: UUID, minutes: Int): Boolean {
        ensureNoConflict(used == null || used == report to minutes.toLong()) { "Chave de correção reutilizada com outros dados" }
        return used != null
    }

    /** A correção de [minutes] do apontamento [target], da OS: ele existe nela e não foi estornado. */
    fun correction(target: StageReport?, minutes: Int): Long {
        val report = target ?: notFound("Apontamento ausente nesta OS")
        ensureNoConflict(!report.reversed) { "Apontamento estornado não tem tempo a corrigir" }
        return corrected(minutes)
    }

    /** O que o dia [day] (de época) tem de trabalho entre [from] e [to]: a união dos trechos do dia, cortada pelo intervalo. */
    private fun inDay(day: Long, from: LocalDateTime, to: LocalDateTime, windows: Map<LocalDate, List<WorkWindow>>): Long {
        val midnight = day * MINUTES_PER_DAY
        var total = 0L
        var covered = from.minuteOfEpoch()
        for (window in windows[LocalDate.ofEpochDay(day)].orEmpty().sortedBy { it.start }) {
            val start = maxOf(midnight + window.start.minuteOfDay(), covered)
            val end = minOf(midnight + window.end.minuteOfDay(), to.minuteOfEpoch())
            if (end > start) total += end - start
            covered = maxOf(covered, end)
        }
        return total
    }

    private fun LocalDateTime.minuteOfEpoch(): Long = toLocalDate().toEpochDay() * MINUTES_PER_DAY + hour * MINUTES_PER_HOUR + minute

    private fun LocalTime.minuteOfDay(): Int = hour * MINUTES_PER_HOUR + minute

    private fun local(utc: LocalDateTime, zone: ZoneId): LocalDateTime =
        utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()

    private fun day(utc: LocalDateTime, zone: ZoneId): LocalDate = local(utc, zone).toLocalDate()
}
