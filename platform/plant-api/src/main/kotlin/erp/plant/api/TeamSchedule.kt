package erp.plant.api

import erp.shared.kernel.PlantId
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/**
 * Um horário da equipe nos [days] da semana (1 é segunda, 7 é domingo): entrada, saída e intervalo, dentro do mesmo dia. O intervalo
 * começa em [breakStart]; o horário gravado antes dele existir (nulo) tem o intervalo no meio do turno.
 */
data class Shift(val days: Set<Int>, val start: LocalTime, val end: LocalTime, val breakMinutes: Int, val breakStart: LocalTime? = null)

/**
 * O horário de trabalho da equipe de [since] em diante, até o próximo dela. [stations] são os postos ao mesmo tempo: três pessoas
 * numa máquina são um posto, e contar integrantes contaria horas que não existem. Sem [shifts], a equipe não conta horas.
 */
data class TeamSchedule(val since: LocalDate, val stations: Int, val shifts: List<Shift>)

/** O horário de uma equipe no setor que ela tinha ([sectorId]); a equipe pode já não existir. */
data class SectorSchedule(val team: UUID, val sectorId: String, val schedule: TeamSchedule)

/**
 * O horário das equipes, gravado com a ficha da equipe, na transação e na revisão dela. A equipe é do Acesso; daqui só se conhece
 * o id. O dia de hoje vem de quem chama.
 */
interface ScheduleRegistry {
    /** Recusa o horário que não vale; sem horário não há o que conferir. */
    fun validate(schedule: TeamSchedule?, today: LocalDate)

    /** O último horário gravado de cada equipe da fábrica, ou só da [team]; a equipe que nunca teve um fica fora. */
    fun current(plant: PlantId, team: UUID?): Map<UUID, TeamSchedule>

    /** Grava o horário; com [sameSector], a equipe continua no setor, e cada dia passado fica no setor que ela tinha nele. */
    fun save(plant: PlantId, next: SectorSchedule, sameSector: Boolean, today: LocalDate)

    /** A equipe excluída para de contar horas em [today]; as dos dias anteriores ficam. */
    fun end(plant: PlantId, last: SectorSchedule, today: LocalDate)
}

/**
 * Minutos de trabalho de cada setor em cada dia do período, pelo horário das equipes que valia no dia (Permissões › Equipes). O
 * dia de folga vai com zero; o setor sem horário no período, ou que a fábrica já não tem, fica fora do mapa.
 */
fun interface SectorHours {
    fun minutes(plant: PlantId, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>>
}

/** Um trecho de trabalho num dia, na hora da fábrica. */
data class WorkWindow(val start: LocalTime, val end: LocalTime)

/**
 * Os trechos das equipes do setor em cada dia, pelo horário que valia no dia. O dia de folga (ou com horário em vigor mas sem
 * trecho) vai com lista vazia; o dia sem horário em vigor, ou ausente, também é folga. Setor sem horário em dia nenhum do
 * período: mapa vazio.
 */
fun interface SectorShifts {
    fun windows(plant: PlantId, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>>
}
