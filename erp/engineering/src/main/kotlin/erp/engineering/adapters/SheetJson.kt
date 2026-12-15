package erp.engineering.adapters

import erp.engineering.domain.LegacyCut
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.shared.kernel.RouteStep
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.module.SimpleModule
import java.math.BigDecimal
import java.util.UUID

/**
 * Lê a ficha da peça e a linha do produto, do banco ou do pedido: o corte a laser das fichas antigas, ou de uma aba aberta desde
 * antes, vira os campos do cliente ([LegacyCut], ADR 0023). A escrita é a do tipo, já sem os campos antigos.
 */
@Configuration
class SheetJson {
    @Bean
    fun sheets(): SimpleModule = SimpleModule("sheets")
        .addDeserializer(PartSheet::class.java, PartSheetText)
        .addDeserializer(PieceLine::class.java, PieceLineText)
}

/** Os parâmetros do bloco do laser, na ficha da peça ou na linha do produto. */
internal data class CutFields(
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val piecesPerCut: Int? = null,
    val minutesPerCut: BigDecimal? = null,
)

internal data class PartFields(
    val inputs: List<PartInput>,
    val steps: List<RouteStep>,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
)

internal data class LineFields(
    val partId: UUID,
    val quantity: Int,
    val steps: List<RouteStep> = emptyList(),
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
)

private fun DeserializationContext.legacyCut(body: JsonNode, plates: Set<UUID> = emptySet()): LegacyCut {
    val marked = body.path("steps").firstOrNull { it.path("cutting").asBoolean(false) }?.path("name")?.asString()
    val cut = readTreeAsValue(body, CutFields::class.java)
    return LegacyCut(marked, plates, cut.thicknessMm, cut.piecesPerPlate, cut.piecesPerCut, cut.minutesPerCut)
}

private object PartSheetText : ValueDeserializer<PartSheet>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): PartSheet {
        val body = ctxt.readTree(p)
        val (inputs, steps, minutes) = ctxt.readTreeAsValue(body, PartFields::class.java)
        val plates = inputs.zip(body.path("inputs")).filter { (_, input) -> input.path("plate").asBoolean(false) }
        return ctxt.legacyCut(body, plates.map { it.first.materialId }.toSet()).part(PartSheet(inputs, steps, minutes))
    }
}

private object PieceLineText : ValueDeserializer<PieceLine>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): PieceLine {
        val body = ctxt.readTree(p)
        val (partId, quantity, steps, minutes) = ctxt.readTreeAsValue(body, LineFields::class.java)
        return ctxt.legacyCut(body).line(PieceLine(partId, quantity, steps, minutes))
    }
}
