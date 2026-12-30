package erp

import erp.productivity.domain.Machine
import erp.productivity.domain.Machinery
import erp.productivity.domain.Maintenance
import erp.productivity.domain.MaintenanceEntry
import erp.productivity.domain.Preventive
import erp.productivity.domain.RecordedMaintenance
import erp.productivity.domain.Upkeep
import erp.shared.kernel.DomainError
import erp.shared.kernel.over
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.UUID

/** Máquinas, preventivas e manutenções: o que cada uma aceita e quando a próxima preventiva vence. */
@Tag("unit")
class MachineryTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val laser = Machine(UUID(0, 1), "Laser 1", "corte")
    private val lenses = Preventive(UUID(0, 2), laser.id, "Limpeza das lentes", 7, today.minusDays(14))

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block).message

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block).message

    private fun maintenance(minutes: Int = 90, note: String = "Lentes limpas", day: LocalDate = today, preventive: UUID? = lenses.id) =
        Maintenance.of(UUID(0, 3), Maintenance.Request(laser.id, preventive, day, minutes, note), today)

    @Test fun theMachineHasANameAndASector() {
        val sectors = setOf("corte", "pintura")
        assertEquals(Machine(laser.id, "Laser 1", "corte"), Machine.of(laser.id, "  Laser 1 ", "corte", sectors))
        assertEquals("Informe o nome da máquina, com até 160 caracteres", invalid { Machine.of(laser.id, " ", "corte", sectors) })
        assertEquals(
            "Informe o nome da máquina, com até 160 caracteres",
            invalid {
                Machine.of(laser.id, "x".repeat(161), "corte", sectors)
            },
        )
        assertEquals("Escolha o setor da máquina", invalid { Machine.of(laser.id, "Laser 1", "extinto", sectors) })
    }

    /** O nome é único no setor, sem caixa nem acento; em outro setor ou na própria máquina, ele vale. */
    @Test fun theNameIsUniqueInItsSector() {
        val others = listOf(laser, Machine(UUID(0, 9), "Cabine", "pintura"))
        assertEquals(
            "O setor já tem uma máquina com este nome",
            conflict {
                Machine(UUID(0, 4), "LÁSER 1", "corte").requireFreeName(others)
            },
        )
        Machine(UUID(0, 4), "Laser 1", "pintura").requireFreeName(others)
        laser.requireFreeName(others)
    }

    /** ADR 0043: a edição sobre outra revisão é conflito; a que nada muda é repetição, e o cadastro novo não tem revisão a conferir. */
    @Test fun anEditStartsFromTheRevisionTheScreenShowed() {
        val message = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual"
        val machine = laser.copy(revision = 3)
        val renamed = laser.copy(name = "Laser grande")
        assertEquals(renamed, renamed.over(null, null))
        assertEquals(renamed.copy(revision = 4), renamed.over(machine, 3))
        val preventive = lenses.copy(revision = 3)
        val longer = lenses.copy(everyDays = 15)
        assertEquals(longer, longer.over(null, null))
        assertEquals(longer.copy(revision = 4), longer.over(preventive, 3))
        for (stale in listOf(2, null)) {
            assertEquals(message, conflict { renamed.over(machine, stale) })
            assertEquals(message, conflict { longer.over(preventive, stale) })
            assertEquals(null, laser.over(machine, stale))
            assertEquals(null, lenses.over(preventive, stale))
        }
    }

    /** A tela lê a revisão junto do cadastro, na máquina e em cada preventiva. */
    @Test fun theScreenReadsTheRevisions() {
        val view = Machinery(listOf(laser.copy(revision = 3)), listOf(lenses.copy(revision = 5)), emptyMap())
            .views(mapOf("corte" to "Corte"), today).single()
        assertEquals(3 to 5, view.revision to view.preventives.single().revision)
    }

    @Test fun thePreventiveHasAServiceAnIntervalAndALastDate() {
        fun of(service: String = "Troca do filtro", days: Int = 90, last: LocalDate = today) =
            Preventive.of(lenses.id, laser.id, Preventive.Request(service, days, last), today)
        assertEquals(Preventive(lenses.id, laser.id, "Troca do filtro", 90, today), of(" Troca do filtro"))
        assertEquals(listOf(1, 3650), listOf(of(days = 1), of(days = 3650)).map { it.everyDays })
        assertEquals("Informe o serviço da preventiva, com até 160 caracteres", invalid { of(service = "") })
        for (days in listOf(0, 3651)) assertEquals("O intervalo vai de 1 a 3.650 dias", invalid { of(days = days) })
        assertEquals("Informe uma data entre 01/01/2000 e hoje", invalid { of(last = today.plusDays(1)) })
    }

    @Test fun theServiceIsUniqueInItsMachine() {
        val again = lenses.copy(id = UUID(0, 5), service = "limpeza das LENTES")
        assertEquals("A máquina já tem uma preventiva deste serviço", conflict { again.requireFreeService(listOf(lenses)) })
        again.copy(machineId = UUID(0, 9)).requireFreeService(listOf(lenses))
        lenses.requireFreeService(listOf(lenses))
    }

    /** A próxima conta da última feita viva; o estorno dela volta à anterior ou à data do cadastro, sempre a mais recente. */
    @Test fun theNextDateFollowsTheLastOneDone() {
        fun upkeep(done: LocalDate?) = Upkeep.of(lenses, done, today)
        assertEquals(
            Upkeep(lenses.id, "Limpeza das lentes", 7, today.minusDays(14), today.minusDays(14), today.minusDays(7), -7, 1),
            upkeep(null),
        )
        val done = today.minusDays(7)
        assertEquals(listOf(today.minusDays(14), done, today), upkeep(done).let { listOf(it.informed, it.lastDone, it.next) })
        assertEquals(0L, upkeep(done).dueIn)
        assertEquals(7L, upkeep(today).dueIn)
        assertEquals(7, upkeep(today).everyDays)
        assertEquals(today.minusDays(14), upkeep(today.minusDays(30)).lastDone)
    }

    /** A lista traz as máquinas por nome, com as preventivas da que vence antes à que vence depois. */
    @Test fun theMachinesComeByNameWithTheMostLateFirst() {
        val filter = Preventive(UUID(0, 6), laser.id, "Troca do filtro", 30, today.minusDays(60))
        val booth = Machine(UUID(0, 7), "Cabine", "extinto")
        val machines = Machinery(
            listOf(laser, booth),
            listOf(filter, lenses),
            mapOf(filter.id to today),
        ).views(mapOf("corte" to "Corte"), today)
        assertEquals(listOf("Cabine" to null, "Laser 1" to "Corte"), machines.map { it.name to it.sector })
        assertEquals(listOf(null, "corte"), machines.map { it.sectorId })
        assertEquals(
            listOf(emptyList(), listOf("Limpeza das lentes", "Troca do filtro")),
            machines.map { row ->
                row.preventives.map { it.service }
            },
        )
    }

    /** A máquina de setor excluído, sem setor, só se altera por quem alcança a fábrica inteira. */
    @Test fun whoConsultsActsOnlyWhereThePermissionReaches() {
        val machines = Machinery(listOf(laser, laser.copy(sectorId = "extinto")), emptyList(), emptyMap())
            .views(mapOf("corte" to "Corte"), today)
        fun allowed(maintains: (String?) -> Boolean, edits: (String?) -> Boolean) =
            machines.map { it.allowing(maintains, edits) }.map { it.canMaintain to it.canEdit }
        assertEquals(listOf(true to false, false to true), allowed({ it == "corte" }, { it == null }))
        assertEquals(listOf(false to false, false to false), machines.map { it.canMaintain to it.canEdit })
    }

    /** Estorna quem registra no setor da manutenção, e uma vez só. */
    @Test fun aMaintenanceIsReversedOnceByWhoMaintainsItsSector() {
        val entry = MaintenanceEntry(UUID(0, 3), today, "Laser 1", "corte", null, 90, "Feito", reversed = false)
        fun reversible(row: MaintenanceEntry, sector: String) = row.maintainedIn { it == sector }.canReverse
        assertTrue(reversible(entry, "corte"))
        assertFalse(reversible(entry, "pintura"))
        assertFalse(reversible(entry.copy(reversed = true), "corte"))
        assertFalse(entry.canReverse)
    }

    /** Dizer quem pode estornar não muda o que a linha do histórico mostra. */
    @Test fun thePermissionToReverseKeepsTheRestOfTheEntry() {
        val entry = MaintenanceEntry(UUID(0, 3), today, "Laser 1", "corte", "Limpeza", 90, "Feito", reversed = false, actorName = "Ana")
        val shown = entry.maintainedIn { true }
        val texts = listOf(shown.machine, shown.sectorId, shown.service, shown.note, shown.actorName)
        assertEquals(listOf("Laser 1", "corte", "Limpeza", "Feito", "Ana"), texts)
        assertEquals(90, shown.stoppedMinutes)
        assertEquals(listOf(false, true), listOf(shown, entry.copy(reversed = true).maintainedIn { true }).map { it.reversed })
    }

    /** O estorno confere o setor gravado e se já foi estornada; a máquina vai para a auditoria. */
    @Test fun theRecordedMaintenanceKeepsItsSectorAndMachine() {
        val recorded = RecordedMaintenance(maintenance(), "corte", "Laser 1", reversed = false)
        assertEquals(listOf("corte", "Laser 1"), listOf(recorded.sectorId, recorded.machine))
        assertEquals(listOf(false, true), listOf(recorded, recorded.copy(reversed = true)).map { it.reversed })
    }

    @Test fun theAuditTellsWhichMaintenanceWasReversed() {
        val recorded = RecordedMaintenance(maintenance(day = today.minusDays(1)), "corte", "Laser 1", reversed = false)
        assertEquals("Manutenção de 2026-12-14, 90 min parada", recorded.reversalReason())
    }

    @Test fun theMaintenanceHasADateTheStoppedTimeAndWhatWasDone() {
        assertEquals(listOf(lenses.id, null), listOf(maintenance(), maintenance(preventive = null)).map { it.preventiveId })
        assertEquals("Lentes limpas", maintenance(note = " Lentes limpas ").note)
        assertEquals(listOf(0, 1440), listOf(maintenance(0), maintenance(1440)).map { it.stoppedMinutes })
        for (minutes in listOf(-1, 1441)) assertEquals("O tempo parada vai de 0 a 1.440 minutos", invalid { maintenance(minutes) })
        assertEquals("Conte o que foi feito, com até 500 caracteres", invalid { maintenance(note = " ") })
        assertEquals("Informe uma data entre 01/01/2000 e hoje", invalid { maintenance(day = today.plusDays(1)) })
    }

    /** A mesma chave com o mesmo registro é repetição; com outro, é recusada. */
    @Test fun theSameKeyOnlyRepeatsTheSameMaintenance() {
        maintenance().requireSameAs(maintenance())
        for (other in listOf(
            maintenance(91),
            maintenance(note = "Outra"),
            maintenance(day = today.minusDays(1)),
            maintenance(preventive = null),
        )) {
            assertEquals("Chave já utilizada para outra manutenção", conflict { maintenance().requireSameAs(other) })
        }
    }

    @Test fun thePreventiveDoneIsOneOfTheMachine() {
        maintenance().requirePreventive(lenses)
        maintenance(preventive = null).requirePreventive(null)
        val message = "Esta máquina não tem esta preventiva. Atualize a tela e escolha outra"
        assertEquals(message, conflict { maintenance().requirePreventive(null) })
        assertEquals(message, conflict { maintenance().requirePreventive(lenses.copy(machineId = UUID(0, 9))) })
    }
}
