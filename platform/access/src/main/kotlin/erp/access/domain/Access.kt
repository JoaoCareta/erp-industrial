package erp.access.domain

import erp.access.api.PlantSector
import erp.shared.kernel.Limits
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.requireUnchanged
import java.util.UUID

/** Fuso usado quando a fábrica ainda não tem calendário próprio. */
const val DEFAULT_TIME_ZONE = "America/Sao_Paulo"

/** Setor da unidade; o que não é etapa da produção (administrativo, comercial) fica fora do roteiro da Engenharia. */
data class Sector(val id: String, val name: String, val productionStep: Boolean = true)

/**
 * Onde um setor está em uso, que é o que impede a exclusão dele: [teams] equipes, [people] pessoas com regra própria nele e
 * [links] pessoas com vínculo antigo, de antes das equipes.
 */
data class SectorUsage(val teams: Int, val people: Int, val links: Int) {
    val inUse get() = teams + people + links > 0

    companion object {
        val UNUSED = SectorUsage(0, 0, 0)
    }
}

/** O setor do diretório da administração: o cadastro ([PlantSector]) com o uso dele. */
data class AdminSector(
    val id: String,
    val name: String,
    val productionStep: Boolean,
    val parameters: List<SectorParameter>,
    val revision: Int,
    val usage: SectorUsage,
) {
    companion object {
        /** Os [sectors] com o uso de cada um em [usage]; o que falta nela não está em uso. */
        fun of(sectors: List<PlantSector>, usage: Map<String, SectorUsage>) = sectors.map {
            AdminSector(it.id, it.name, it.productionStep, it.parameters, it.revision, usage[it.id] ?: SectorUsage.UNUSED)
        }
    }
}

/** Troca num setor já cadastrado: a marca de etapa da produção e os parâmetros; nulo mantém o que está. */
data class SectorChange(
    val productionStep: Boolean? = null,
    val parameters: List<SectorParameter>? = null,
    /** A revisão que a tela mostrava; só a troca que nada muda passa sem ela (ADR 0043). */
    val revision: Int? = null,
)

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

fun requireSectorUnused(usage: SectorUsage?) = ensureNoConflict(usage?.inUse != true) { "Setor em uso por equipes ou regras pessoais" }

data class WorkUnit(
    val id: PlantId,
    val name: String,
    val groupName: String,
    val actions: List<String?>,
    val sectors: List<Sector>,
    val timeZone: String,
    val managed: Boolean,
    val accessRevision: String,
    val financeUrl: String?,
)

/** Fábrica em que a conta participa, antes de aplicar a autoridade. [financeUrl] é o endereço do Financeiro do cliente dela. */
data class PlantUnit(val id: PlantId, val name: String, val groupName: String, val timeZone: String, val financeUrl: String?)

data class WorkContext(val accountId: UUID, val units: List<WorkUnit>)

data class TeamMember(val id: UUID, val name: String, val role: String?)
