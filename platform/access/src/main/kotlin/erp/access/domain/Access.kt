package erp.access.domain

import erp.access.api.PlantSector
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import erp.shared.kernel.ensureNoConflict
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
    val usage: SectorUsage,
) {
    companion object {
        /** Os [sectors] com o uso de cada um em [usage]; o que falta nela não está em uso. */
        fun of(sectors: List<PlantSector>, usage: Map<String, SectorUsage>) = sectors.map {
            AdminSector(it.id, it.name, it.productionStep, it.parameters, usage[it.id] ?: SectorUsage.UNUSED)
        }
    }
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
