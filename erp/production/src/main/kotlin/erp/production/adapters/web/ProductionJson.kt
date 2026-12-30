package erp.production.adapters.web

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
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
import erp.shared.kernel.StepParameter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.module.SimpleModule
import java.time.Instant
import java.util.UUID

/** A execução da OS sai sem os campos que não se aplicam a ela; cada regra vale só para o tipo indicado (ADR 0048). */
@Configuration
class ProductionJson {
    @Bean
    fun executions(): SimpleModule = SimpleModule("executions")
        .setMixInAnnotation(StageReport::class.java, StageReportShape::class.java)
        .setMixInAnnotation(StageProgress::class.java, StageProgressShape::class.java)
        .setMixInAnnotation(StageStartView::class.java, StageStartShape::class.java)
        .setMixInAnnotation(PieceProgress::class.java, PieceProgressShape::class.java)
        .setMixInAnnotation(MaterialProgress::class.java, MaterialProgressShape::class.java)
        .setMixInAnnotation(Execution::class.java, ExecutionShape::class.java)
}

private interface StageReportShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val actor: String?

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val reversed: Boolean

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val excess: Int

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val excessLost: Int

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val excessTo: ExcessDestination?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val startedAt: Instant?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val workedMinutes: Long?

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val workedTyped: Boolean

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val workedFixed: Boolean

    @get:JsonIgnore
    val planned: List<Consumption>
}

private interface StageProgressShape {
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val fields: List<PreviewField>

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val canReport: Boolean?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val canReverse: Boolean?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val sectorId: String?

    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val parameters: List<StepParameter>

    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val planned: List<PlannedMaterial>

    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val starts: List<StageStartView>
}

private interface StageStartShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val id: UUID?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val person: String?
}

private interface PieceProgressShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val includesLastStep: Boolean?

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val product: Boolean
}

private interface MaterialProgressShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val automatic: Quantity?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val shortage: Quantity?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val arrival: Quantity?
}

private interface ExecutionShape {
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val partial: Boolean

    @get:JsonIgnore
    val productId: UUID

    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val intermediateProduct: Boolean
}
