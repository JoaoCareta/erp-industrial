package erp.plant.domain

import erp.plant.api.PlantSector
import erp.plant.api.Sector
import erp.plant.api.SectorChange
import erp.plant.api.SectorInput
import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.requireUnchanged
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/**
 * O setor com a [change] e a revisão seguinte, ou nulo se nada muda; a [change] feita sobre outra revisão é conflito
 * (ADR 0043). Os nomes dos parâmetros chegam limpos ([Text.clean]) e não se repetem sem contar caixa e acento: são o rótulo
 * do campo no cartão da etapa e o nome do parâmetro gravado na ficha.
 */
fun PlantSector.changed(change: SectorChange): PlantSector? {
    val named = change.parameters?.map { it.copy(name = Text.clean(it.name)) } ?: parameters
    ensure(
        named.size <= Limits.STEP_PARAMETERS && named.all { it.name.length in 1..Limits.STEP_NAME } &&
            named.distinctBy { Text.key(it.name) }.size == named.size,
    ) { "Use até ${Limits.STEP_PARAMETERS} parâmetros no setor, com nomes diferentes de até ${Limits.STEP_NAME} caracteres" }
    val next = copy(productionStep = change.productionStep ?: productionStep, parameters = named)
    if (next == this) return null
    requireUnchanged(revision, change.revision)
    return next.copy(revision = revision + 1)
}

val SectorInput.trimmedName get() = name.trim()

/** Código estável: o nome sem acentos, em minúsculas e com hífens. */
val SectorInput.code get() = Normalizer.normalize(trimmedName, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')

fun SectorInput.validate() {
    ensure(trimmedName.length in 1..Limits.RECORD_NAME) { "Informe o nome do setor" }
    ensure(code.isNotEmpty()) { "Use letras ou números no nome do setor" }
}

/**
 * Varredura V18: outro setor com o mesmo código ou o mesmo nome, sem contar caixa nem acento, é conflito; só o reenvio
 * do pedido que gravou o setor ([savedBy] é a chave guardada no setor de mesmo código) devolve o já criado (ADR 0010).
 */
fun SectorInput.isNewAmong(sectors: List<Sector>, savedBy: UUID?): Boolean {
    if (id != null && id == savedBy) return false
    val key = Text.key(trimmedName)
    ensureNoConflict(sectors.none { it.id == code || Text.key(it.name) == key }) { "Já existe um setor com esse nome" }
    return true
}
