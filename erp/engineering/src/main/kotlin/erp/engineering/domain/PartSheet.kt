package erp.engineering.domain

import erp.engineering.api.PublishedInput
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.notFound
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/**
 * Insumo da peça, na unidade do cadastro: uma matéria-prima ou um subproduto, com a quantidade por peça ou com o rendimento
 * (1 unidade rende [piecesPerUnit] peças e sai de [unitsPerCycle] em [unitsPerCycle] unidades; vazio, de 1 em 1). A placa do
 * corte ([plate]) não leva nenhum dos dois: ela é contada pelas peças por placa da ficha. [step] é a etapa em que o insumo é
 * consumido ("Consumido em"); sem ela, vale a regra de [PartSheet.consumedAt].
 */
data class PartInput(
    val materialId: UUID,
    val unitId: UUID,
    val perPiece: BigDecimal? = null,
    val step: String? = null,
    val plate: Boolean = false,
    val piecesPerUnit: Int? = null,
    val unitsPerCycle: Int? = null,
)

/** Rendimento do insumo: 1 unidade dele rende [pieces] peças, e ele sai de [units] em [units] unidades inteiras. */
internal data class Yield(val pieces: Int, val units: Int)

/**
 * Ficha da peça (composição, decisão 1): os insumos por peça, as etapas com os minutos por peça e os parâmetros de corte.
 * Uma peça é a mesma em qualquer produto.
 */
data class PartSheet(
    val inputs: List<PartInput>,
    val steps: List<RouteStep>,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val minutesPerCut: BigDecimal? = null,
) {
    fun references(): Set<UUID> = inputs.flatMap { listOf(it.materialId, it.unitId) }.toSet()

    /** Minutos por peça em cada etapa; o corte sai dos minutos por corte ÷ (2 × peças por placa), como na ficha do produto. */
    fun minutesPerPiece(): Map<String, BigDecimal> =
        routeMinutes(steps, stageMinutes, BigDecimal.ONE, piecesPerPlate?.toLong()?.times(PLATES_PER_CUT), minutesPerCut)

    /** O rendimento de [input]: o da placa do corte (peças por placa, de 2 em 2) ou o digitado; com quantidade por peça, nenhum. */
    internal fun yieldOf(input: PartInput): Yield? = if (input.plate) {
        Yield(checkNotNull(piecesPerPlate) { "Placa do corte sem peças por placa" }, PLATES_PER_CUT.toInt())
    } else {
        input.piecesPerUnit?.let { Yield(it, input.unitsPerCycle ?: 1) }
    }

    /**
     * Quanto de [input] [pieces] peças consomem. O rendimento divide as peças só aqui, na conta: 33 Chalés de 33 por placa dão
     * exatamente 1 placa, e não 33 × 0,030303.
     */
    fun consumed(input: PartInput, pieces: BigDecimal): BigDecimal =
        yieldOf(input)?.let { pieces.divide(it.pieces.toBigDecimal(), MathContext.DECIMAL128) }
            ?: pieces.multiply(checkNotNull(input.perPiece) { "Insumo sem quantidade por peça" })

    /** "Consumido em": a etapa marcada no insumo; sem ela, a etapa de corte para a placa e a primeira etapa para os demais. */
    fun consumedAt(input: PartInput): String = input.step ?: if (input.plate) cuttingStep(steps) else steps.first().name

    /**
     * Os insumos como a OS os baixa (composição, 7.1): cada um na etapa "Consumido em"; o que tem rendimento ([yieldOf]) pelo
     * ciclo inteiro, os demais pela quantidade por peça.
     */
    fun published(): List<PublishedInput> = inputs.map { input ->
        val cycle = yieldOf(input)
        PublishedInput(input.materialId, consumedAt(input), input.perPiece?.let(Quantity::of), cycle?.pieces, cycle?.units)
    }

    fun validate() {
        ensure(steps.size in 1..SheetLimits.STEPS) { "Inclua de 1 a ${SheetLimits.STEPS} etapas" }
        requireRoute(OWNER, steps, stageMinutes)
        requireNoStepMaterial(OWNER, steps, "use o insumo com Consumido em")
        requireCut(OWNER, thicknessMm, minutesPerCut, piecesPerPlate)
        ensure(inputs.isNotEmpty()) { "Inclua um insumo" }
        ensure(inputs.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} insumos na ficha" }
        ensure(inputs.distinctBy { it.materialId }.size == inputs.size) { "Insumo repetido" }
        ensure(inputs.count { it.plate } <= 1) { "Marque uma placa só para o corte" }
        inputs.forEachIndexed { index, input -> validate(index + 1, input) }
    }

    private fun validate(position: Int, input: PartInput) {
        ensure(
            input.step == null || steps.any {
                it.name == input.step
            },
        ) { "Insumo $position: em Consumido em, escolha uma etapa do roteiro" }
        if (input.plate) {
            ensure(listOfNotNull(input.perPiece, input.piecesPerUnit, input.unitsPerCycle).isEmpty() && piecesPerPlate != null) {
                "Insumo $position: a placa do corte é contada pelas peças por placa; informe-as e deixe a quantidade por peça vazia"
            }
        } else {
            requireAmount("Insumo $position", input)
        }
    }

    /** Quantidade por peça ou rendimento, um dos dois; "sai de" só existe com o rendimento. */
    private fun requireAmount(line: String, input: PartInput) {
        val yields = input.piecesPerUnit != null
        ensure(yields != (input.perPiece != null) && (yields || input.unitsPerCycle == null)) {
            "$line: informe a quantidade por peça ou o rendimento"
        }
        ensure(input.perPiece?.fitsMaterialLedger() != false) {
            "$line: informe uma quantidade por peça positiva com até 12 inteiros e quatro casas decimais"
        }
        ensure(input.piecesPerUnit.fitsCycle()) { "$line: o rendimento vai de 1 a ${SheetLimits.PIECES_PER_PLATE} peças" }
        ensure(input.unitsPerCycle.fitsCycle()) { "$line: em sai de, use de 1 a ${SheetLimits.PIECES_PER_PLATE}" }
    }

    private companion object {
        const val OWNER = "Peça"
    }
}

typealias PartDraft = ItemDraft<PartSheet>

/** Só o cadastro de peça tem ficha de peça; para os demais cadastros, e sem cadastro, ela não existe. */
fun Item?.asPart(): Item = this?.takeIf { it.kind == Kind.PART } ?: notFound("Cadastro ausente: peça")

/** Cópia imutável da ficha publicada da peça, com os cadastros vigentes na publicação (ADR 0004). */
data class PartSnapshot(val part: Item, val sheet: PartSheet, val materials: List<MaterialNames>) {
    companion object {
        /** Valida a ficha contra os cadastros já lidos ([found]) e monta a cópia; peça e produto não são insumo. */
        fun of(part: Item, sheet: PartSheet, found: Map<UUID, Item>): PartSnapshot {
            sheet.validate()
            val materials = sheet.inputs.mapIndexed { index, input ->
                MaterialNames.of("Insumo ${index + 1}", input.materialId, input.unitId) { id, kind -> CatalogRules.pick(found, id, kind) }
            }
            return PartSnapshot(part.usable(), sheet, materials)
        }
    }
}
