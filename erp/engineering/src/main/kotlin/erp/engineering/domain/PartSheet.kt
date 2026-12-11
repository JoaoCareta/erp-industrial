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
 * Insumo da peça, na unidade do cadastro: uma matéria-prima ou um subproduto, com a quantidade por peça. A placa do corte
 * ([plate]) não tem quantidade por peça: ela é contada pelas peças por placa da ficha, na hora da conta. [step] é a etapa em
 * que o insumo é consumido ("Consumido em"); sem ela, vale a regra de [PartSheet.consumedAt].
 */
data class PartInput(
    val materialId: UUID,
    val unitId: UUID,
    val perPiece: BigDecimal? = null,
    val step: String? = null,
    val plate: Boolean = false,
)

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

    /**
     * Quanto de [input] [pieces] peças consomem. A placa divide as peças pelas peças por placa só aqui, na conta: 33 Chalés de
     * 33 por placa dão exatamente 1 placa, e não 33 × 0,030303.
     */
    fun consumed(input: PartInput, pieces: BigDecimal): BigDecimal = if (input.plate) {
        pieces.divide(checkNotNull(piecesPerPlate) { "Placa do corte sem peças por placa" }.toBigDecimal(), MathContext.DECIMAL128)
    } else {
        pieces.multiply(checkNotNull(input.perPiece) { "Insumo sem quantidade por peça" })
    }

    /** "Consumido em": a etapa marcada no insumo; sem ela, a etapa de corte para a placa e a primeira etapa para os demais. */
    fun consumedAt(input: PartInput): String = input.step ?: if (input.plate) cuttingStep(steps) else steps.first().name

    /**
     * Os insumos como a OS os baixa (composição, 7.1): cada um na etapa "Consumido em"; a placa do corte pelas peças por placa e
     * as placas de cada corte ([PLATES_PER_CUT]), os demais pela quantidade por peça.
     */
    fun published(): List<PublishedInput> = inputs.map { input ->
        if (input.plate) {
            PublishedInput(input.materialId, consumedAt(input), piecesPerPlate = piecesPerPlate, platesPerCut = PLATES_PER_CUT.toInt())
        } else {
            PublishedInput(input.materialId, consumedAt(input), input.perPiece?.let(Quantity::of))
        }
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
            ensure(input.perPiece == null && piecesPerPlate != null) {
                "Insumo $position: a placa do corte é contada pelas peças por placa; informe-as e deixe a quantidade por peça vazia"
            }
        } else {
            ensure(input.perPiece?.fitsMaterialLedger() == true) {
                "Insumo $position: informe uma quantidade por peça positiva com até 12 inteiros e quatro casas decimais"
            }
        }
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
