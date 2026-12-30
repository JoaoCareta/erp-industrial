package erp.productivity.domain

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.requireUnchanged
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Máquina de um setor. O setor excluído continua gravado nela: a tela a mostra sem setor até alguém a mover. A [revision]
 * avança a cada alteração (ADR 0043).
 */
data class Machine(val id: UUID, val name: String, val sectorId: String, val revision: Int = 1) {
    /**
     * O que gravar sobre a máquina atual ([before], nula no cadastro novo), com a revisão seguinte; nulo se nada muda, com
     * qualquer revisão: é a repetição de uma edição já aceita. A edição feita sobre outra revisão que a [read] é conflito.
     */
    fun over(before: Machine?, read: Int?): Machine? {
        if (before == null) return this
        if (copy(revision = before.revision) == before) return null
        requireUnchanged(before.revision, read)
        return copy(revision = before.revision + 1)
    }

    /** O nome é único entre as máquinas do setor, sem caixa nem acento. */
    fun requireFreeName(machines: List<Machine>) = ensureNoConflict(
        machines.none { it.id != id && it.sectorId == sectorId && Text.key(it.name) == Text.key(name) },
    ) { "O setor já tem uma máquina com este nome" }

    companion object {
        /** A máquina digitada, num dos [sectors] da fábrica. */
        fun of(id: UUID, name: String, sectorId: String, sectors: Set<String>): Machine {
            val text = Text.of(name, Limits.NAME) { "Informe o nome da máquina, com até ${Limits.NAME} caracteres" }
            ensure(sectorId in sectors) { "Escolha o setor da máquina" }
            return Machine(id, text, sectorId)
        }
    }
}

/** Serviço que se repete numa máquina a cada tantos dias; [lastDone] é a última vez informada no cadastro. */
data class Preventive(
    val id: UUID,
    val machineId: UUID,
    val service: String,
    val everyDays: Int,
    val lastDone: LocalDate,
    val revision: Int = 1,
) {
    /** A [revision] é a que a tela mostrava, na edição; o cadastro novo vai sem ela (ADR 0043). */
    data class Request(val service: String, val everyDays: Int, val lastDone: LocalDate, val revision: Int? = null)

    /** O que gravar sobre a preventiva atual ([before], nula no cadastro novo): a mesma regra de [Machine.over]. */
    fun over(before: Preventive?, read: Int?): Preventive? {
        if (before == null) return this
        if (copy(revision = before.revision) == before) return null
        requireUnchanged(before.revision, read)
        return copy(revision = before.revision + 1)
    }

    /** O serviço é único na máquina: é por ele que a pessoa escolhe o que fez. */
    fun requireFreeService(preventives: List<Preventive>) = ensureNoConflict(
        preventives.none { it.id != id && it.machineId == machineId && Text.key(it.service) == Text.key(service) },
    ) { "A máquina já tem uma preventiva deste serviço" }

    companion object {
        private const val MAX_DAYS = 3650

        fun of(id: UUID, machineId: UUID, request: Request, today: LocalDate): Preventive {
            val service = Text.of(request.service, Limits.NAME) { "Informe o serviço da preventiva, com até ${Limits.NAME} caracteres" }
            ensure(request.everyDays in 1..MAX_DAYS) { "O intervalo vai de 1 a 3.650 dias" }
            return Preventive(id, machineId, service, request.everyDays, BusinessDate.of(request.lastDone, today))
        }
    }
}

/**
 * A situação de uma preventiva: [informed] é a data do cadastro; [lastDone], a última vez que foi feita; [next], quando vence; e
 * [dueIn], os dias que faltam, negativos na vencida. A [revision] é a do cadastro.
 */
data class Upkeep(
    val id: UUID,
    val service: String,
    val everyDays: Int,
    val informed: LocalDate,
    val lastDone: LocalDate,
    val next: LocalDate,
    val dueIn: Long,
    val revision: Int,
) {
    companion object {
        /** [done] é a manutenção não estornada mais recente dela: vale a mais nova entre ela e a data do cadastro. */
        fun of(preventive: Preventive, done: LocalDate?, today: LocalDate): Upkeep {
            val last = maxOf(preventive.lastDone, done ?: preventive.lastDone)
            val next = last.plusDays(preventive.everyDays.toLong())
            val dueIn = ChronoUnit.DAYS.between(today, next)
            return with(preventive) { Upkeep(id, service, everyDays, lastDone, last, next, dueIn, revision) }
        }
    }
}

/**
 * Uma máquina na tela, sem setor quando ele foi excluído. [canMaintain] e [canEdit] dizem se quem consulta registra manutenção
 * nela e altera o cadastro.
 */
data class MachineView(
    val id: UUID,
    val name: String,
    val sectorId: String?,
    val sector: String?,
    val preventives: List<Upkeep>,
    val canMaintain: Boolean = false,
    val canEdit: Boolean = false,
    val revision: Int = 1,
) {
    /** A máquina para quem registra manutenção onde [maintains] alcança e cadastra onde [edits] alcança. */
    fun allowing(maintains: (String?) -> Boolean, edits: (String?) -> Boolean) =
        copy(canMaintain = maintains(sectorId), canEdit = edits(sectorId))
}

/** As máquinas em uso com as preventivas; [done] tem a manutenção não estornada mais recente de cada preventiva. */
class Machinery(private val machines: List<Machine>, private val preventives: List<Preventive>, private val done: Map<UUID, LocalDate>) {
    /** Por nome, cada uma com as preventivas da que vence antes à que vence depois. */
    fun views(sectors: Map<String, String>, today: LocalDate): List<MachineView> {
        val upkeep = preventives.groupBy({ it.machineId }) { Upkeep.of(it, done[it.id], today) }
        return machines.sortedWith(compareBy(Text.ALPHABETICAL) { it.name }).map { machine ->
            val sector = sectors[machine.sectorId]
            val due = upkeep[machine.id].orEmpty().sortedBy { it.next }
            val sectorId = machine.sectorId.takeIf { sector != null }
            MachineView(machine.id, machine.name, sectorId, sector, due, revision = machine.revision)
        }
    }
}
