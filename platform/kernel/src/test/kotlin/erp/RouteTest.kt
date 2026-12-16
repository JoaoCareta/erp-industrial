package erp

import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.materials
import erp.shared.kernel.minutes
import erp.shared.kernel.minutesEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Etapas 1: a etapa soma só os parâmetros de tempo e separa os de material; o tipo trafega pela chave. */
@Tag("unit")
class RouteTest {
    private val material = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val unit = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val glue = StepParameter(ParameterKind.MATERIAL, "Cola", materialId = material, unitId = unit, quantity = BigDecimal("0.5"))
    private val step = RouteStep(
        "Montagem",
        "montagem",
        listOf(
            StepParameter(ParameterKind.TIME, "Colar", minutes = BigDecimal("1.5")),
            StepParameter(ParameterKind.TIME, "Sem tempo"),
            StepParameter(ParameterKind.INFO, "Temperatura", text = "200 °C"),
            glue,
            StepParameter(ParameterKind.TIME, "Secar", minutes = BigDecimal("2")),
        ),
    )

    @Test fun minutesSumOnlyTheTimeParameters() {
        assertEquals(BigDecimal("3.5"), step.minutes())
        assertEquals(BigDecimal.ZERO, RouteStep("Pintura").minutes())
        assertEquals(BigDecimal.ZERO, RouteStep("Pintura", parameters = listOf(glue)).minutes())
    }

    /** Tempo por ciclo: 120 min a cada 474 peças contam 120 ÷ 474 por peça; sem "a cada", nada muda, nem a escala. */
    @Test fun minutesAreDividedByTheUnitsOfEachCycle() {
        val cut = StepParameter(ParameterKind.TIME, "Tempo de corte", minutes = BigDecimal(120), every = 474)
        val each = BigDecimal(120).divide(BigDecimal(474), MathContext.DECIMAL128)
        assertEquals(each, cut.minutesEach())
        assertEquals(each, RouteStep("Corte", parameters = listOf(cut)).minutes())
        assertEquals(BigDecimal("3.5") + each, step.copy(parameters = step.parameters + cut).minutes())
        assertEquals(BigDecimal("1.5"), step.parameters[0].minutesEach())
        assertEquals(0, StepParameter(ParameterKind.TIME, "Sem tempo", every = 474).minutesEach().signum())
    }

    @Test fun materialsAreOnlyTheMaterialParameters() {
        assertEquals(listOf(glue), step.materials())
        assertEquals(emptyList<StepParameter>(), RouteStep("Pintura").materials())
        val only = step.materials().single()
        assertEquals("Cola", only.name)
        assertEquals(material, only.materialId)
        assertEquals(unit, only.unitId)
        assertEquals(BigDecimal("0.5"), only.quantity)
    }

    @Test fun fieldsAndKindKeys() {
        assertEquals("Montagem", step.name)
        assertEquals("montagem", step.sectorId)
        assertEquals(5, step.parameters.size)
        assertEquals(BigDecimal("1.5"), step.parameters[0].minutes)
        assertEquals("200 °C", step.parameters[2].text)
        assertEquals(listOf("time", "material", "info", "number"), ParameterKind.entries.map { it.key })
        assertEquals(listOf("time", "material", "info", "number"), ParameterKind.entries.map { it.toString() })
    }
}
