package erp.productivity.domain

import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.dividedToNearest
import erp.shared.kernel.roundedTyped

/**
 * O que uma pessoa fez no período. [days] são os dias diferentes em que ela apontou, mesmo que só perdas, e [averagePerDay], as
 * boas por dia desses, ao inteiro mais próximo. [untimed] são as boas de etapas sem tempo na ficha, fora de [producedMinutes].
 * [measuredMinutes] soma o tempo dos apontamentos que o têm; [typed] conta os de tempo informado e [unmeasured], os antigos, sem
 * tempo. [efficiency] é o [producedMinutes] dos apontamentos com tempo acima de zero e com minutos na ficha, em % do tempo deles;
 * nula sem tempo. O de 0 min conta como medido, mas fica fora da eficiência, em cima e embaixo (R12b).
 */
data class PersonOutput(
    val good: Long,
    val lost: Long,
    val days: Int,
    val averagePerDay: Long,
    val producedMinutes: Long,
    val untimed: Long,
    val measuredMinutes: Long = 0,
    val efficiency: Long? = null,
    val typed: Int = 0,
    val unmeasured: Int = 0,
)

/** A parte de uma pessoa num setor; sem [sectorId], nas etapas que já não têm setor. */
data class SectorOutput(val sectorId: String?, val sector: String?, val output: PersonOutput)

/** A linha de uma pessoa: o total e a parte de cada setor das etapas que ela apontou, por nome, com a sem setor no fim. */
data class PersonProductivity(val id: String, val name: String, val output: PersonOutput, val sectors: List<SectorOutput>)

/** O trabalho de cada pessoa, dos mesmos apontamentos ([done]) e minutos ([times]) que somam os setores em [WorkedPeriod]. */
class WorkedPeople(private val done: List<StageDone>, private val times: Map<StageKey, Quantity>) {
    /** As etapas com tempo na ficha: só elas entram na Eficiência. */
    private val sheeted = times.filterValues { it.value.signum() == 1 }.keys

    /**
     * Uma linha por conta, pelo primeiro setor dela em [names] e depois pelo nome; quem só tem etapa sem setor, no fim. A conta
     * desempata os homônimos, para não trocarem de lugar de uma leitura para a outra.
     */
    fun rows(names: Map<String, String>): List<PersonProductivity> = done.groupBy { it.person }
        .map { (person, work) -> PersonProductivity(person.id, person.name, output(work), sectors(work, names)) }
        .sortedWith(
            compareBy(BY_SECTOR) { person: PersonProductivity ->
                person.sectors.first()
            }.thenBy(Text.ALPHABETICAL) { it.name }.thenBy { it.id },
        )

    private fun sectors(work: List<StageDone>, names: Map<String, String>): List<SectorOutput> = work.groupBy { it.sectorId }
        .map { (id, own) -> SectorOutput(id, names[id], output(own)) }
        .sortedWith(BY_SECTOR)

    private fun output(work: List<StageDone>): PersonOutput {
        val good = work.sumOf { it.good }
        val days = work.distinctBy { it.day }.size
        val (minutes, untimed) = work.timed(times)
        val measured = work.mapNotNull { done -> done.worked?.let { done to it } }
        val counted = measured.filter { (done, worked) -> worked != 0L && done.stage in sheeted }
        return PersonOutput(
            good,
            work.sumOf { it.lost },
            days,
            good.dividedToNearest(days.toLong()),
            minutes.roundedTyped(0).longValueExact(),
            untimed,
            measured.sumOf { (_, worked) -> worked },
            percentOf(counted.map { it.first }.timed(times).first, counted.sumOf { (_, worked) -> worked }),
            work.filter { it.typed }.size,
            work.size - measured.size,
        )
    }

    private companion object {
        val BY_SECTOR = compareBy<SectorOutput> { it.sectorId == null }.thenBy(Text.ALPHABETICAL) { it.sector.orEmpty() }
    }
}
