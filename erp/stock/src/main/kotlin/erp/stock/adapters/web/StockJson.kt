package erp.stock.adapters.web

import com.fasterxml.jackson.annotation.JsonInclude
import erp.shared.kernel.Money
import erp.stock.domain.PartEntry
import erp.stock.domain.PartMoveKind
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.module.SimpleModule
import java.time.Instant
import java.util.UUID

/** O histórico de peças sai sem os campos que o movimento não tem; a regra vale só para o [PartEntry] (ADR 0048). */
@Configuration
class StockJson {
    @Bean
    fun partEntries(): SimpleModule = SimpleModule("part-entries")
        .setMixInAnnotation(PartEntry::class.java, PartEntryShape::class.java)
}

private interface PartEntryShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val stage: String?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val unitCost: Money?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orderId: UUID?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orderNumber: Long?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val createdAt: Instant?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val actorName: String?

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val originKind: PartMoveKind?
}
