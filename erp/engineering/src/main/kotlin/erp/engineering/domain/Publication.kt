package erp.engineering.domain

import erp.engineering.api.PublishedCut
import erp.engineering.api.PublishedInput
import erp.shared.kernel.Limits
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.minutes
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** Nomes vigentes de uma linha de material no momento da publicação. */
data class MaterialNames(val material: Item, val unit: Item, val category: Item) {
    companion object {
        /** O material de uma linha ([line], "Insumo 2"), ativo e na unidade do cadastro dele, com os nomes de agora. */
        fun of(line: String, materialId: UUID, unitId: UUID, lookup: (UUID, Kind) -> Item): MaterialNames {
            val material = lookup(materialId, Kind.MATERIAL).usable()
            ensure(material.value.unitId == unitId) { "$line: confira a unidade" }
            val unit = lookup(unitId, Kind.UNIT).usable()
            return MaterialNames(material, unit, lookup(checkNotNull(material.value.categoryId), Kind.CATEGORY))
        }
    }
}

/** Destino da produção copiado do cadastro, com código e unidade vigentes na publicação. */
data class OutputMaterial(val materialId: UUID, val materialCode: String, val materialName: String, val unitId: UUID, val unitCode: String)

/** A ficha publicada de uma peça, congelada na versão do produto que a usa (ADR 0004). */
data class PartVersion(val version: Int, val snapshot: PartSnapshot)

/**
 * Material do kit calculado da ficha: os nomes da publicação e a quantidade por kit, com a precisão cheia. No insumo com
 * rendimento (a placa, por exemplo), [cuts] traz o ciclo de cada peça, e [loose] é só o resto.
 */
data class KitMaterial(
    val names: MaterialNames,
    val perKit: BigDecimal,
    val loose: BigDecimal = perKit,
    val cuts: List<PublishedCut> = emptyList(),
) {
    /**
     * A quantidade por kit que a OS reserva, com as seis casas do estoque: a OS a multiplica pelos kits e o resultado cabe no
     * razão de materiais. O custo do kit usa a cheia ([perKit]), e só a saída arredonda (ADR 0008).
     */
    fun ledger(): BigDecimal = perKit.setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP)

    /** A parte que não sai por ciclo inteiro ([loose]), com as seis casas do estoque, como [ledger]. */
    fun looseLedger(): BigDecimal = loose.setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP)
}

/**
 * Cópia imutável de uma ficha publicada, com os cadastros vigentes naquele momento.
 * Uma OS fixa esta cópia; mudanças posteriores no cadastro não alteram versões já publicadas. A peça pela ficha dela leva a
 * ficha publicada congelada em [partSheets]; no formato antigo, a lista fica vazia. O kit (ADR 0028) leva os produtos das
 * linhas em [bundled], na ordem delas.
 */
data class PublicationSnapshot(
    val product: Item,
    val sheet: Sheet,
    val parts: List<Item>,
    val materials: List<MaterialNames>,
    val output: OutputMaterial? = null,
    val partSheets: List<PartVersion> = emptyList(),
    val bundled: List<Item> = emptyList(),
) {
    private fun frozen(piece: PieceLine): PartSnapshot? = partSheets.firstOrNull { it.snapshot.part.id == piece.partId }?.snapshot

    /** Os insumos da peça para a baixa na OS: os da ficha congelada; no formato antigo, nenhum. */
    fun inputs(piece: PieceLine): List<PublishedInput> = frozen(piece)?.sheet?.published().orEmpty()

    /**
     * O roteiro da peça com o tempo por kit, como a linha antiga o guarda e a OS o lê: o da ficha congelada, com o tempo dela
     * (por peça) vezes as peças por kit, ou, no formato antigo, o da linha.
     */
    fun steps(piece: PieceLine): List<RouteStep> =
        frozen(piece)?.sheet?.steps?.map { it.perKit(piece.quantity.toBigDecimal()) } ?: piece.steps

    private fun RouteStep.perKit(pieces: BigDecimal) = copy(
        parameters = parameters.map { if (it.kind == ParameterKind.TIME) it.copy(minutes = it.minutes?.multiply(pieces)) else it },
    )

    /**
     * Minutos por kit somados por etapa entre as [pieces] (todas as peças, sem elas) e o roteiro do produto: a quantidade por
     * kit × os minutos por peça da ficha congelada ou, no formato antigo, os minutos da linha; e os do roteiro do produto, por kit.
     */
    fun stageMinutes(pieces: List<PieceLine> = sheet.pieces): Map<String, BigDecimal> {
        val minutes = mutableMapOf<String, BigDecimal>()
        pieces.forEach { piece ->
            val perKit = frozen(piece)?.sheet?.minutesPerPiece()?.mapValues { it.value * piece.quantity.toBigDecimal() }
            (perKit ?: piece.minutesPerKit()).forEach { (step, time) -> minutes.merge(step, time, BigDecimal::add) }
        }
        sheet.productSteps.forEach { step -> minutes.merge(step.name, step.minutes(), BigDecimal::add) }
        return minutes
    }

    /**
     * Os minutos de cada etapa (ADR 0021): os de uma peça, por peça da ficha, e os de um kit no roteiro do produto. A linha do
     * formato antigo guarda o tempo por kit, que se divide pelas peças por kit.
     */
    fun stepMinutes(): Map<StepTarget, BigDecimal> {
        val pieces = sheet.pieces.flatMapIndexed { index, piece ->
            val times = frozen(piece)?.sheet?.let { it.steps.timed(it.minutesPerPiece()) } ?: piece.steps.timed(piece.minutesPerPiece())
            times.mapIndexed { step, time -> StepTarget.Piece(index, step) to time }
        }
        return (pieces + sheet.productSteps.mapIndexed { index, step -> StepTarget.Product(index) to step.minutes() }).toMap()
    }

    private fun List<RouteStep>.timed(minutes: Map<String, BigDecimal>) = map { minutes.getValue(it.name) }

    /**
     * Os materiais do kit: o consumo da ficha (itens diretos e materiais das etapas, na ordem de [materials])
     * mais a quantidade por kit × o insumo por peça de cada ficha congelada, somados por material, com a precisão cheia (o
     * insumo com rendimento entra como a fração das peças que ele rende).
     */
    fun kitMaterials(): List<KitMaterial> {
        val direct = sheet.materialTotals().zip(materials) { line, names -> KitMaterial(names, line.quantity) }
        val fromParts = sheet.pieces.flatMap { piece ->
            val part = frozen(piece) ?: return@flatMap emptyList()
            val pieces = piece.quantity.toBigDecimal()
            part.sheet.inputs.zip(part.materials) { input, names ->
                val consumed = part.sheet.consumed(input, pieces)
                val cut = input.yields()?.let { PublishedCut(piece.quantity, it.pieces, it.units) }
                cut?.let { KitMaterial(names, consumed, BigDecimal.ZERO, listOf(it)) } ?: KitMaterial(names, consumed)
            }
        }
        return (direct + fromParts).groupBy { it.names.material.id }.values.map { lines ->
            fun sum(amount: (KitMaterial) -> BigDecimal) = lines.fold(BigDecimal.ZERO) { total, line -> total + amount(line) }
            KitMaterial(lines.first().names, sum { it.perKit }, sum { it.loose }, lines.flatMap { it.cuts })
        }
    }

    /**
     * A cópia com a ficha publicada ([published]) de cada peça sem roteiro na linha, congelada na versão. A
     * peça sem ficha publicada recusa a publicação do produto.
     */
    fun freezing(published: Map<UUID, PartVersion>): PublicationSnapshot {
        val (frozen, pending) = previewing(published)
        pending.firstOrNull()?.let { conflict("Publique a ficha da peça $it antes de publicar o produto") }
        return frozen
    }

    /**
     * A prévia do kit no editor: a cópia com as peças que já têm ficha publicada ([published]) e o nome das
     * que ainda não têm, que ficam fora da conta.
     */
    fun previewing(published: Map<UUID, PartVersion>): Pair<PublicationSnapshot, List<String>> {
        val (frozen, pending) = sheet.pieces.zip(parts).filterNot { (line, _) -> line.routed() }
            .partition { (line, _) -> line.partId in published }
        return copy(partSheets = frozen.map { (line, _) -> published.getValue(line.partId) }) to pending.map { it.second.value.name }
    }

    /**
     * O kit leva produto acabado: nenhum produto dele vai a um intermediário ([intermediate], os que a última ficha publicada
     * manda para o estoque de um material).
     */
    fun requireFinished(intermediate: Set<UUID>) = bundled.firstOrNull { it.id in intermediate }?.let {
        conflict("${it.value.name} vai para um intermediário, não para o estoque de acabados")
    }

    /** O produto do kit sem ficha publicada ([published], os que têm) recusa a publicação do kit, como a peça no produto. */
    fun requireProductSheets(published: Set<UUID>) = bundled.firstOrNull { it.id !in published }?.let {
        conflict("Publique a ficha do produto ${it.value.name} antes de publicar o kit")
    }

    companion object {
        /** Valida a ficha contra os cadastros ativos e monta a cópia que será publicada. */
        fun of(product: Item, sheet: Sheet, lookup: (UUID, Kind) -> Item): PublicationSnapshot {
            sheet.validate(product.value.isBundle == true)
            val parts = sheet.pieces.map { lookup(it.partId, Kind.PART).usable() }
            val materials = sheet.materialTotals().mapIndexed { index, line ->
                MaterialNames.of("Material ${index + 1}", line.materialId, line.unitId, lookup)
            }
            val productItem = product.usable()
            val output = sheet.output?.let { target ->
                val material = lookup(target.materialId, Kind.MATERIAL).usable()
                ensure(material.value.unitId == target.unitId) { "Confira a unidade de estoque do intermediário" }
                val unit = lookup(target.unitId, Kind.UNIT).usable()
                OutputMaterial(material.id, material.value.code, material.value.name, unit.id, unit.value.code)
            }
            val bundled = sheet.bundleLines.mapIndexed { index, line ->
                lookup(line.productId, Kind.PRODUCT).usable().also {
                    ensure(it.value.isBundle != true) { "Produto ${index + 1}: um kit não entra em outro kit" }
                }
            }
            return PublicationSnapshot(productItem, sheet, parts, materials, output, bundled = bundled)
        }
    }
}
