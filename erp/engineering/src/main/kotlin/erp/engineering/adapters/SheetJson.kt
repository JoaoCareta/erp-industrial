package erp.engineering.adapters

import com.fasterxml.jackson.annotation.JsonInclude
import erp.engineering.domain.BundleLine
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.RouteStep
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.util.UUID

/**
 * Lê a ficha da peça e a linha do produto, do banco ou do pedido: o corte a laser das fichas antigas, ou de uma aba aberta desde
 * antes, vira os campos do cliente ([LegacyCut], ADR 0023); a versão publicada do produto intermediário com o nome anterior dele
 * é lida igual ([withCurrentNames]). A escrita é a do tipo, já sem os campos antigos; o que não vai escrito quando não há valor
 * está nas formas do fim do arquivo ([ItemInputShape] e as seguintes), que valem só para o tipo de cada uma (ADR 0048).
 */
@Configuration
class SheetJson {
    @Bean
    fun sheets(): SimpleModule = SimpleModule("sheets")
        .addDeserializer(PartSheet::class.java, PartSheetText)
        .addDeserializer(PieceLine::class.java, PieceLineText)
        .addDeserializer(IntermediateProductSnapshot::class.java, IntermediateProductText)
        .setMixInAnnotation(ItemInput::class.java, ItemInputShape::class.java)
        .setMixInAnnotation(Item::class.java, ItemShape::class.java)
        .setMixInAnnotation(Sheet::class.java, SheetShape::class.java)
        .setMixInAnnotation(PublicationSnapshot::class.java, PublicationShape::class.java)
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

/** O nome do produto intermediário no corpo gravado, no dono da ficha e em `kind`, e o que ele tinha até 28/12/2026. */
internal const val INTERMEDIATE_PRODUCT = "intermediateProduct"
internal const val FORMER_INTERMEDIATE_PRODUCT = "subproduct"
private const val KIND = "kind"

/** O corpo publicado com o nome anterior, lido com o de hoje: as mesmas chaves, na mesma ordem. O gravado não muda (ADR 0004). */
internal fun ObjectNode.withCurrentNames(): ObjectNode = if (has(FORMER_INTERMEDIATE_PRODUCT)) renamed() else this

private fun currentName(name: String) = if (name == FORMER_INTERMEDIATE_PRODUCT) INTERMEDIATE_PRODUCT else name

private fun ObjectNode.renamed(): ObjectNode {
    val current = objectNode()
    properties().forEach { (name, value) -> current.set(currentName(name), value) }
    // Só o valor muda: `put` numa chave que já existe mantém o lugar dela.
    if (has(KIND)) current.put(KIND, INTERMEDIATE_PRODUCT)
    return current
}

internal data class IntermediateProductFields(
    val intermediateProduct: Item,
    val sheet: IntermediateProductSheet,
    val materials: List<MaterialNames>,
)

private object IntermediateProductText : ValueDeserializer<IntermediateProductSnapshot>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): IntermediateProductSnapshot {
        val body = (ctxt.readTree(p) as ObjectNode).withCurrentNames()
        val (item, sheet, materials) = ctxt.readTreeAsValue(body, IntermediateProductFields::class.java)
        return IntermediateProductSnapshot(item, sheet, materials)
    }
}

/** A marca de kit nula não vai escrita: as versões publicadas antes do kit continuam iguais. */
private interface ItemInputShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val isBundle: Boolean?
}

/** A cópia do cadastro numa ficha não tem revisão, e o corpo das versões não a leva (ADR 0043). */
private interface ItemShape {
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val revision: Int?
}

/** Só a ficha do kit escreve os produtos dela (ADR 0028). */
private interface SheetShape {
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val bundleLines: List<BundleLine>
}

/** Só a versão do kit escreve os cadastros dos produtos dela (ADR 0028). */
private interface PublicationShape {
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val bundled: List<Item>
}
