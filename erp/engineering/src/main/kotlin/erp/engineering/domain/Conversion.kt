package erp.engineering.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.materials
import erp.shared.kernel.roundedTyped
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** O roteiro da mesma peça na última versão de outro produto do formato antigo, para a escolha lado a lado. */
data class RouteChoice(val productId: UUID, val productName: String, val version: Int, val sheet: PartSheet)

/** A última ficha publicada da peça: a opção padrão da conversão, que a linha usa sem rascunho novo (correção 1). */
data class PublishedPartSheet(val version: Int, val sheet: PartSheet)

/**
 * Peça com roteiro na linha: a ficha que a linha vira, os roteiros diferentes dela noutros produtos ([alternatives]) e a
 * ficha publicada dela ([published]), se houver.
 */
data class PartProposal(
    val partId: UUID,
    val name: String,
    val quantity: Int,
    val sheet: PartSheet,
    val alternatives: List<RouteChoice>,
    val published: PublishedPartSheet? = null,
)

/** Item direto do produto, por kit, a distribuir nas peças ou manter como item direto. */
data class DirectMaterial(val materialId: UUID, val code: String, val name: String, val unitCode: String, val quantity: BigDecimal)

/** A proposta da conversão da versão [version] do produto; ler a proposta não grava nada. */
data class ConversionProposal(val version: Int, val parts: List<PartProposal>, val materials: List<DirectMaterial>)

/**
 * Conversão assistida do produto no formato antigo para as fichas das peças (composição, 4.7). A conversão só propõe e, com
 * o clique, cria rascunhos: nunca publica nem reescreve uma versão publicada.
 */
object Conversion {
    /**
     * A ficha da peça que a linha com roteiro vira: o roteiro e o corte da linha, sem insumos, e os minutos por kit ÷ a
     * quantidade, com a precisão cheia arredondada só no fim, nas duas casas do campo digitado (ADR 0016). A ficha antiga que
     * só guarda as peças por corte leva o corte por peça para os minutos da etapa de corte, porque a ficha da peça conta o corte
     * pelas peças por placa. Cada etapa mantém o setor e os parâmetros, com o tempo por peça; o material da etapa (por kit) vira
     * insumo da peça "Consumido em" a etapa, por peça, nas quatro casas da quantidade de material (ADR 0018: 0,25 ÷ 3 dá
     * 0,0833), porque a ficha da peça não tem material na etapa (D1). O mesmo material em duas etapas fica num insumo só, na
     * primeira.
     */
    fun partSheet(line: PieceLine): PartSheet {
        val quantity = line.quantity.toBigDecimal()
        val minutes = line.stageMinutes.mapValues { perPiece(it.value, quantity) }
        val steps = line.steps.map { step ->
            step.copy(
                parameters = step.parameters.filter { it.kind != ParameterKind.MATERIAL }
                    .map { if (it.kind == ParameterKind.TIME) it.timePerPiece(line.quantity) else it },
            )
        }
        val inputs = stepInputs(line.steps, quantity)
        val legacy = line.minutesPerCut?.takeIf { line.piecesPerPlate == null }
        val capacity = line.cutCapacity()
        if (legacy == null || capacity == null) {
            return PartSheet(inputs, steps, minutes, line.thicknessMm, line.piecesPerPlate, line.minutesPerCut)
        }
        val cut = line.cuttingStep() to perPiece(legacy, capacity.toBigDecimal())
        return PartSheet(inputs, steps, minutes + cut, line.thicknessMm)
    }

    /**
     * O tempo da linha, por kit de [quantity] peças, como tempo da peça. O tempo por ciclo passa a contar peças no lugar de kits
     * (9 min a cada 5 kits de 2 são 9 min a cada 10 peças), sem arredondar; sem ciclo, ou se as peças dele passam do teto do
     * campo, os minutos é que são divididos.
     */
    private fun StepParameter.timePerPiece(quantity: Int): StepParameter =
        every?.toLong()?.times(quantity)?.takeIf { it <= SheetLimits.PIECES_PER_PLATE }?.let { copy(every = it.toInt()) }
            ?: copy(minutes = minutes?.let { perPiece(it, quantity.toBigDecimal()) })

    /** O material das etapas da linha, por kit, como insumo por peça "Consumido em" a etapa; o repetido soma na primeira. */
    private fun stepInputs(steps: List<RouteStep>, quantity: BigDecimal): List<PartInput> =
        steps.flatMap { step -> step.materials().map { step.name to it } }.groupBy { (_, use) -> use.materialId }
            .mapNotNull { (material, uses) ->
                val (step, first) = uses.first()
                val perKit = uses.fold(BigDecimal.ZERO) { sum, (_, use) -> sum + (use.quantity ?: BigDecimal.ZERO) }
                material?.let { id ->
                    first.unitId?.let { unit -> PartInput(id, unit, perPiece(perKit, quantity, Limits.SHEET_QUANTITY_SCALE), step) }
                }
            }

    /** Os materiais das etapas das linhas com roteiro, que saem do produto com a conversão. */
    private fun Sheet.routedStepMaterials(): Set<UUID> =
        pieces.filter(PieceLine::routed).flatMap { line -> line.steps.flatMap { it.materials() } }.mapNotNull { it.materialId }.toSet()

    private fun perPiece(perKit: BigDecimal, quantity: BigDecimal, scale: Int = Limits.TYPED_SCALE): BigDecimal =
        perKit.divide(quantity, MathContext.DECIMAL128).roundedTyped(scale)

    /**
     * A proposta: cada peça com roteiro na linha de [published], com os roteiros diferentes dela na última versão de outros
     * produtos ([others], a versão e a cópia), um de cada, a última ficha publicada de cada peça ([latest]) e os itens diretos
     * com os nomes da publicação.
     */
    fun propose(
        published: PublicationSnapshot,
        version: Int,
        others: List<Pair<Int, PublicationSnapshot>>,
        latest: Map<UUID, PartVersion>,
    ): ConversionProposal {
        val elsewhere = others.filter { (_, other) -> other.product.id != published.product.id }
        val parts = published.sheet.pieces.zip(published.parts).filter { (line, _) -> line.routed() }.map { (line, part) ->
            val sheet = partSheet(line)
            val alternatives = elsewhere.flatMap { (otherVersion, other) ->
                other.sheet.pieces.filter { it.partId == line.partId && it.routed() }
                    .map { RouteChoice(other.product.id, other.product.value.name, otherVersion, partSheet(it)) }
            }
            val choices = alternatives.filter { it.sheet != sheet }.distinctBy { it.sheet }
            val current = latest[part.id]?.let { PublishedPartSheet(it.version, it.snapshot.sheet) }
            PartProposal(part.id, part.value.name, line.quantity, sheet, choices, current)
        }
        val materials = published.sheet.materials.zip(published.materials) { line, (material, unit) ->
            DirectMaterial(material.id, material.value.code, material.value.name, unit.value.code, line.quantity)
        }
        return ConversionProposal(version, parts, materials)
    }

    /**
     * A nova ficha do produto: cada linha com roteiro aponta para a ficha da peça, que ganha rascunho ([drafted]) ou, sem
     * rascunho, usa a ficha publicada dela ([latest]); a linha que já era pela ficha fica como estava e, dos itens diretos,
     * ficam só os [direct]. O item que sai do produto tem de entrar nos insumos de alguma peça (do rascunho ou, sem ele, da
     * ficha publicada), senão o kit perderia o material; o mesmo vale para o material das etapas da linha com roteiro. O
     * roteiro do produto fica como estava.
     */
    fun converted(
        published: PublicationSnapshot,
        drafted: Map<UUID, PartSheet>,
        direct: Set<UUID>,
        latest: Map<UUID, PartSheet> = emptyMap(),
    ): Sheet {
        val sheet = published.sheet
        val routed = sheet.pieces.filter(PieceLine::routed).map { it.partId }.toSet()
        ensureNoConflict(routed.isNotEmpty()) { "O produto já é feito pelas fichas das peças" }
        ensure(routed.containsAll(drafted.keys) && latest.keys.containsAll(routed - drafted.keys)) {
            "Mande a ficha de cada peça com roteiro na linha que não tem ficha publicada, e só de peças com roteiro"
        }
        val inParts = (latest.filterKeys(routed::contains) + drafted).values.flatMap { part -> part.inputs.map { it.materialId } }.toSet()
        val leaving = sheet.materials.map { it.materialId }.filterNot(direct::contains) + sheet.routedStepMaterials()
        val lost = sheet.materialTotals().zip(published.materials).filter { (line, _) ->
            line.materialId in leaving && line.materialId !in inParts
        }
        ensure(lost.isEmpty()) {
            "Distribua ${lost.first().second.material.value.name} nos insumos de alguma peça ou mantenha como item direto"
        }
        val pieces = sheet.pieces.map { if (it.routed()) PieceLine(it.partId, it.quantity) else it }
        return Sheet(pieces, sheet.materials.filter { it.materialId in direct }, sheet.output, sheet.productSteps)
    }

    /** A ficha de [part] conferida como na tela da peça; a recusa de formato diz de qual peça é, entre as várias da conversão. */
    fun partSnapshot(part: Item, sheet: PartSheet, found: Map<UUID, Item>): PartSnapshot = try {
        PartSnapshot.of(part, sheet, found)
    } catch (refused: DomainError.Invalid) {
        throw DomainError.Invalid("${part.value.name}: ${refused.message}").apply { initCause(refused) }
    }
}
