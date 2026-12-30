package erp

import erp.plant.api.PlantSector
import erp.plant.api.Sector
import erp.plant.api.SectorChange
import erp.plant.api.SectorInput
import erp.plant.domain.changed
import erp.plant.domain.code
import erp.plant.domain.isNewAmong
import erp.plant.domain.validate
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.SectorParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** O cadastro dos setores, sem banco: o código tirado do nome, a repetição do envio e a troca com revisão. */
@Tag("unit")
class SectorRulesTest {
    @Test fun sectorCodeComesFromTheNameWithoutAccentsOrSpaces() {
        assertEquals("corte-laser", SectorInput("  Corte Laser ").code)
        assertEquals("producao-pintura", SectorInput("Produção / Pintura").code)
        SectorInput("Pintura").validate()
        SectorInput("P").validate()
        SectorInput("p".repeat(128)).validate()
        assertThrows<DomainError> { SectorInput("p".repeat(129)).validate() }
        assertThrows<DomainError> { SectorInput(" ").validate() }
        assertThrows<DomainError> { SectorInput("***").validate() }
        assertThrows<DomainError> { SectorInput("a".repeat(129)).validate() }
        // Varredura V05: o nome sem letra nem número não vira código; a recusa diz o que falta.
        assertEquals("Informe o nome do setor", assertThrows<DomainError.Invalid> { SectorInput(" ").validate() }.message)
        assertEquals("Informe o nome do setor", assertThrows<DomainError.Invalid> { SectorInput("p".repeat(129)).validate() }.message)
        val noLetters = "Use letras ou números no nome do setor"
        assertEquals(noLetters, assertThrows<DomainError.Invalid> { SectorInput("😀😀").validate() }.message)
        assertEquals(noLetters, assertThrows<DomainError.Invalid> { SectorInput("***").validate() }.message)
    }

    /** O setor guarda a marca e os parâmetros que o cartão da etapa mostra; o que a troca não nomeia fica, e sem mudança nada grava. */
    @Test fun aSectorChangeKeepsWhatItDoesNotNameAndCleansTheParameters() {
        val painting = PlantSector("pintura", "Pintura")
        val color = SectorParameter(ParameterKind.INFO, "Cor")
        val coats = SectorParameter(ParameterKind.NUMBER, "Demãos")
        assertEquals(null, painting.changed(SectorChange()))
        assertEquals(null, painting.changed(SectorChange(productionStep = true, parameters = emptyList())))
        assertEquals(painting.copy(productionStep = false, revision = 2), painting.changed(SectorChange(false, revision = 1)))
        val typed = listOf(color.copy(name = " Cor​ "), coats)
        val changed = checkNotNull(painting.changed(SectorChange(parameters = typed, revision = 1)))
        assertEquals(painting.copy(parameters = listOf(color, coats), revision = 2), changed)
        assertEquals(null, changed.changed(SectorChange(parameters = listOf(color, coats))))
        assertEquals(changed.copy(productionStep = false, revision = 3), changed.changed(SectorChange(false, revision = 2)))
        val full = List(20) { color.copy(name = "p$it") }
        assertEquals(20, painting.changed(SectorChange(parameters = full, revision = 1))?.parameters?.size)
        val refusal = "Use até 20 parâmetros no setor, com nomes diferentes de até 80 caracteres"
        for (bad in listOf(
            List(21) { color.copy(name = "p$it") },
            listOf(color.copy(name = " ​")),
            listOf(color.copy(name = "x".repeat(81))),
            listOf(color, SectorParameter(ParameterKind.TIME, "CÓR")),
        )) {
            assertEquals(refusal, assertThrows<DomainError.Invalid> { painting.changed(SectorChange(parameters = bad)) }.message)
        }
    }

    /** ADR 0043: a troca feita sobre outra revisão é conflito; a que nada muda, vinda de qualquer uma, é a repetição de uma aceita. */
    @Test fun aSectorChangeOverAnotherRevisionIsAConflict() {
        val painting = PlantSector("pintura", "Pintura", revision = 2)
        for (stale in listOf(1, 3, null)) {
            assertThrows<DomainError.Conflict> { painting.changed(SectorChange(productionStep = false, revision = stale)) }
            assertEquals(null, painting.changed(SectorChange(productionStep = true, revision = stale)))
        }
    }

    @Test fun aSectorIsCreatedOnceAndItsMarkChangesOnlyWhenDifferent() {
        val sectors = listOf(Sector("corte", "Corte"), Sector("vendas", "Vendas", false), Sector("p1", "Pintura"))
        val key = UUID.randomUUID()
        // Varredura V18: só o reenvio do pedido que gravou o setor, com a mesma chave, devolve o já criado (ADR 0010).
        assertFalse(SectorInput("Corte", id = key).isNewAmong(sectors, savedBy = key))
        assertTrue(SectorInput("Costura").isNewAmong(sectors, savedBy = null))
        assertTrue(SectorInput("Costura", id = key).isNewAmong(emptyList(), savedBy = null))
        for ((input, savedBy) in listOf(
            SectorInput("Corte") to null,
            SectorInput("Corte") to key,
            SectorInput("Corte", false, UUID.randomUUID()) to key,
            SectorInput("Corte", id = key) to null,
            SectorInput(" CORTE ", id = key) to UUID.randomUUID(),
            SectorInput("Pintúra", id = key) to null,
        )) {
            val taken = assertThrows<DomainError.Conflict> { input.isNewAmong(sectors, savedBy) }
            assertEquals("Já existe um setor com esse nome", taken.message)
        }
        assertEquals(null, PlantSector("corte", "Corte").changed(SectorChange(true)))
        val office = PlantSector("corte", "Corte").changed(SectorChange(false, revision = 1))
        assertEquals(PlantSector("corte", "Corte", false, revision = 2), office)
    }
}
