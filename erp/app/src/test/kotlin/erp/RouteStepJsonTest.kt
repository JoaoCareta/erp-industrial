package erp

import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.materials
import erp.shared.kernel.minutes
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal
import java.util.UUID

@Tag("unit")
class RouteStepJsonTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    @Test
    fun readsLegacyStringStepsAndNewRecords() {
        val text = """["Corte",{"name":"Pintura","sectorId":"pintura","parameters":[{"kind":"time","name":"Cura","minutes":4}]}]"""

        val steps = json.readValue(text, object : TypeReference<List<RouteStep>>() {})

        assertEquals(
            listOf(
                RouteStep("Corte"),
                RouteStep("Pintura", "pintura", listOf(StepParameter(ParameterKind.TIME, "Cura", minutes = BigDecimal("4")))),
            ),
            steps,
        )
    }

    @Test
    fun aStepWithoutNameReadsAsEmptyForTheRuleToRefuse() {
        val steps = json.readValue("""[{"sectorId":"corte"},7]""", object : TypeReference<List<RouteStep>>() {})

        assertEquals(listOf(RouteStep("", "corte"), RouteStep("")), steps)
    }

    /** A etapa marcada como corte (setor de corte a laser) e o parâmetro Número chegam da ficha; a antiga não é marcada. */
    @Test
    fun readsTheCuttingMarkAndTheNumberParameter() {
        val text = """[{"name":"Chapa","cutting":true,"parameters":[{"kind":"number","name":"Demãos","value":2}]},"Corte"]"""

        val steps = json.readValue(text, object : TypeReference<List<RouteStep>>() {})

        assertEquals(
            listOf(
                RouteStep(
                    "Chapa",
                    parameters = listOf(StepParameter(ParameterKind.NUMBER, "Demãos", value = BigDecimal("2"))),
                    cutting = true,
                ),
                RouteStep("Corte"),
            ),
            steps,
        )
    }

    @Test
    fun writesStepsAsRecords() {
        assertEquals("Corte", json.readTree(json.writeValueAsString(RouteStep("Corte"))).get("name").asString())
    }

    @Test
    fun sumsTimesAndPicksMaterials() {
        val material = StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = UUID.randomUUID(), quantity = BigDecimal("2"))
        val step = RouteStep(
            "Pintura",
            parameters = listOf(
                StepParameter(ParameterKind.TIME, "Cura", minutes = BigDecimal("4")),
                StepParameter(ParameterKind.TIME, "Secagem", minutes = BigDecimal("1.5")),
                material,
                StepParameter(ParameterKind.INFO, "Cor", text = "azul"),
            ),
        )

        assertEquals(BigDecimal("5.5"), step.minutes())
        assertEquals(listOf(material), step.materials())
        assertEquals(BigDecimal.ZERO, RouteStep("Corte").minutes())
    }
}
