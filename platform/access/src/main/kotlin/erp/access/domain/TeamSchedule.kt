package erp.access.domain

import erp.access.api.WorkWindow
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

private val WEEKDAYS = 1..7
private const val STATIONS_MAX = 999

/**
 * Um horário da equipe nos [days] da semana (1 é segunda, 7 é domingo): entrada, saída e intervalo, dentro do mesmo dia. O intervalo
 * começa em [breakStart]; o horário gravado antes dele existir (nulo) tem o intervalo no meio do turno.
 */
data class Shift(val days: Set<Int>, val start: LocalTime, val end: LocalTime, val breakMinutes: Int, val breakStart: LocalTime? = null) {
    fun minutes(): Long = Duration.between(start, end).toMinutes() - breakMinutes

    /** Os trechos de trabalho do dia: antes e depois do intervalo; sem intervalo, o turno inteiro. */
    fun windows(): List<WorkWindow> {
        if (breakMinutes == 0) return listOf(WorkWindow(start, end))
        val from = breakStart ?: start.plusMinutes(minutes() / 2)
        return listOf(WorkWindow(start, from), WorkWindow(from.plusMinutes(breakMinutes.toLong()), end)).filter { it.start < it.end }
    }

    fun validate() {
        ensure(days.isNotEmpty() && days.all { it in WEEKDAYS }) { "Marque ao menos um dia do horário" }
        ensure(end > start) { "A saída vem depois da entrada" }
        ensure(breakMinutes >= 0 && minutes() > 0) { "O intervalo tem de ser menor que o turno" }
        if (breakMinutes > 0) {
            val at = ensureNotNull(breakStart) { "Informe o início do intervalo" }
            ensure(at >= start && Duration.between(at, end).toMinutes() >= breakMinutes) { "O intervalo fica dentro do turno" }
        }
    }

    fun text() = "${days.sorted().joinToString("")} $start $end $breakMinutes" + breakStart?.let { " $it" }.orEmpty()
}

/**
 * O horário de trabalho da equipe de [since] em diante, até o próximo dela. [stations] são os postos ao mesmo tempo: três pessoas
 * numa máquina são um posto, e contar integrantes contaria horas que não existem. Sem [shifts], a equipe não conta horas.
 */
data class TeamSchedule(val since: LocalDate, val stations: Int, val shifts: List<Shift>) {
    fun validate(today: LocalDate) {
        BusinessDate.of(since, today)
        ensure(stations in 1..STATIONS_MAX) { "Informe de 1 a $STATIONS_MAX postos" }
        shifts.forEach(Shift::validate)
        val days = shifts.flatMap { it.days }
        ensure(days.size == days.toSet().size) { "Um dia só pode estar em um horário" }
    }

    fun minutesOn(day: LocalDate): Long = stations * shifts.filter { day.dayOfWeek.value in it.days }.sumOf(Shift::minutes)

    /** As horas param em [today]; as dos dias anteriores ficam. */
    fun endedOn(today: LocalDate) = TeamSchedule(today, stations, emptyList())

    /** O horário na trilha de auditoria; o Histórico de acessos o escreve por extenso. */
    fun text() = "$since|$stations|${shifts.joinToString(",", transform = Shift::text)}"
}

/** O horário de uma equipe no setor que ela tinha ([sectorId]); a equipe pode já não existir. */
data class SectorSchedule(val team: UUID, val sectorId: String, val schedule: TeamSchedule) {
    /**
     * O horário que corrige uma data passada da equipe que continua no setor: cada dia fica no setor que ela tinha nele
     * ([history]), e as horas de antes de uma troca não vão para o setor de agora.
     */
    fun keepingSectorsOf(history: List<SectorSchedule>): List<SectorSchedule> {
        val own = history.filter { it.team == team }.sortedBy { it.schedule.since }
        val (before, after) = own.partition { it.schedule.since <= schedule.since }
        val first = copy(sectorId = (before.lastOrNull() ?: own.firstOrNull() ?: this).sectorId)
        return after.fold(listOf(first)) { kept, next ->
            if (next.sectorId == kept.last().sectorId) kept else kept + next.copy(schedule = schedule.copy(since = next.schedule.since))
        }
    }
}

fun TeamInput.validateSchedule(today: LocalDate) {
    schedule?.validate(today)
}

/** O horário a gravar ao salvar a equipe: o informado ou, na troca de setor sem mexer nele, o atual, no setor novo desde hoje. */
fun TeamInput.scheduleToSave(existing: AdminTeam?, today: LocalDate): TeamSchedule? =
    schedule ?: existing?.takeIf { it.sectorId != sectorId }?.schedule?.copy(since = today)

/**
 * Minutos de trabalho de cada setor em cada dia do período: a soma, entre as equipes, do horário que valia no dia, no setor que a
 * equipe tinha. O dia de folga vai com zero; o setor sem horário em dia nenhum fica fora do mapa.
 */
fun sectorMinutes(schedules: List<SectorSchedule>, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>> {
    val teams = schedules.groupBy { it.team }.values
    val minutes = sortedMapOf<String, MutableMap<LocalDate, Long>>()
    for (day in from.datesUntil(until.plusDays(1))) {
        teams.mapNotNull { it.inForceOn(day) }.forEach { team ->
            minutes.getOrPut(team.sectorId, ::mutableMapOf).merge(day, team.schedule.minutesOn(day), Long::plus)
        }
    }
    return minutes
}

/**
 * Os trechos de trabalho do setor em cada dia do período, pelo horário que valia no dia nas equipes que eram dele. O dia em que
 * alguma equipe do setor tinha horário em vigor está no mapa; a folga vai com lista vazia. Os dias sem horário em vigor (antes do
 * primeiro) ficam fora, e o setor sem horário em dia nenhum do período dá mapa vazio. Equipes com trechos que se cruzam vão como
 * estão, em ordem de entrada.
 */
fun sectorWindows(schedules: List<SectorSchedule>, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>> {
    val teams = schedules.groupBy { it.team }.values
    return from.datesUntil(until.plusDays(1)).toList().mapNotNull { day ->
        val inForce = teams.mapNotNull { it.inForceOn(day) }.filter { it.sectorId == sectorId }
        if (inForce.isEmpty()) return@mapNotNull null
        day to inForce.flatMap { team -> team.schedule.shifts.filter { day.dayOfWeek.value in it.days }.flatMap(Shift::windows) }
            .sortedWith(compareBy({ it.start }, { it.end }))
    }.toMap()
}

private fun List<SectorSchedule>.inForceOn(day: LocalDate): SectorSchedule? =
    filter { it.schedule.since <= day }.maxByOrNull { it.schedule.since }?.takeIf { it.schedule.shifts.isNotEmpty() }
