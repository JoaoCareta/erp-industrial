package erp

import erp.production.adapters.web.ProductionJson
import erp.production.domain.Consumption
import erp.production.domain.ExcessDestination
import erp.production.domain.Execution
import erp.production.domain.MaterialProgress
import erp.production.domain.PieceProgress
import erp.production.domain.PlannedMaterial
import erp.production.domain.PreviewField
import erp.production.domain.StageProgress
import erp.production.domain.StageReport
import erp.production.domain.StageStartView
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant
import java.util.UUID

/** O JSON da execução da OS (ADR 0047): o campo que não se aplica não vai escrito, e o que é só do servidor nunca vai. */
@Tag("unit")
class ExecutionJsonTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .addModule(ProductionJson().executions()).keyedEnums().build()
    private val id = UUID(0, 1)
    private val now = Instant.parse("2026-12-30T11:00:00Z")
    private val used = listOf(Consumption(id, Quantity.ZERO))

    private fun fields(value: Any): Set<String> = json.valueToTree<JsonNode>(value).propertyNames().toSet()

    /** Os campos que só aparecem com valor: os do objeto [full] que o [bare] não escreve. */
    private fun optional(bare: Any, full: Any) = fields(full) - fields(bare)

    @Test fun theReportHidesWhatDoesNotApplyAndNeverShowsThePlan() {
        val bare = StageReport(id, 0, 0, 5, used, null, now, planned = used)
        val full = StageReport(
            id, 0, 0, 5, used, "Ana", now, 1, true, 2, 3, ExcessDestination.STOCK, now, 40, workedTyped = true, workedFixed = true, used,
        )
        assertEquals(setOf("requestId", "pieceIndex", "stepIndex", "quantity", "consumption", "occurredAt", "lost"), fields(bare))
        assertEquals(
            setOf(
                "actor", "reversed", "excess", "excessLost", "excessTo", "startedAt", "workedMinutes", "workedTyped", "workedFixed",
            ),
            optional(bare, full),
        )
        assertEquals("stock", json.valueToTree<JsonNode>(full)["excessTo"].stringValue())
    }

    @Test fun theStageHidesWhatDoesNotApply() {
        val start = StageStartView(now, true, id, "Ana")
        val bare = StageProgress(0, "Corte", Quantity.ZERO, Quantity.ZERO)
        val full = bare.copy(
            fields = listOf(PreviewField(Shown.Label.Product, Shown.Plain("Carrinho"))),
            canReport = false,
            canReverse = false,
            sectorId = "cut",
            planned = listOf(PlannedMaterial(id, "Chapa", "PL", Quantity.ZERO)),
            starts = listOf(start),
        )
        assertEquals(
            setOf("stepIndex", "name", "available", "completed", "lost", "excess", "fromStock", "coveredByStock", "withPartner"),
            fields(bare),
        )
        assertEquals(setOf("fields", "canReport", "canReverse", "sectorId", "planned", "starts"), optional(bare, full))
        assertEquals(setOf("id", "person"), optional(start.copy(id = null, person = null), start))
    }

    @Test fun theOrderHidesWhatDoesNotApplyAndNeverShowsTheProductId() {
        val piece = PieceProgress(0, "Roda", Quantity.ZERO, emptyList())
        val material = MaterialProgress(id, "Chapa", "PL", Quantity.ZERO, Quantity.ZERO, Quantity.ZERO)
        val order = Execution(id, 7, "Carrinho", 10, 1, listOf(piece), listOf(material), emptyList(), productId = id)
        assertEquals(setOf("pieceIndex", "name", "total", "steps"), fields(piece))
        assertEquals(setOf("includesLastStep", "product"), optional(piece, piece.copy(includesLastStep = false, product = true)))
        assertEquals(setOf("materialId", "name", "unitCode", "initial", "consumed", "remaining", "adjusted"), fields(material))
        assertEquals(
            setOf("automatic", "shortage", "arrival"),
            optional(material, material.copy(automatic = Quantity.ZERO, shortage = Quantity.ZERO, arrival = Quantity.ZERO)),
        )
        assertEquals(
            setOf("orderId", "number", "productName", "quantity", "version", "pieces", "materials", "reports"),
            fields(order),
        )
        assertEquals(setOf("partial", "intermediateProduct"), optional(order, order.copy(partial = true, intermediateProduct = true)))
    }
}
