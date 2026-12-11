package erp.access.domain

import erp.shared.kernel.PlantId
import erp.shared.kernel.ensureNoConflict
import java.util.UUID

/** Fuso usado quando a fábrica ainda não tem calendário próprio. */
const val DEFAULT_TIME_ZONE = "America/Sao_Paulo"

/** Setor da unidade; o que não é etapa da produção (administrativo, comercial) fica fora do roteiro da Engenharia. */
data class Sector(val id: String, val name: String, val productionStep: Boolean = true)

fun requireSectorUnused(inUse: Boolean) = ensureNoConflict(!inUse) { "Setor em uso por equipes ou regras pessoais" }

data class WorkUnit(
    val id: PlantId,
    val name: String,
    val groupName: String,
    val actions: List<String?>,
    val sectors: List<Sector>,
    val timeZone: String,
    val managed: Boolean,
    val accessRevision: String,
)

/** Fábrica em que a conta participa, antes de aplicar a autoridade. */
data class PlantUnit(val id: PlantId, val name: String, val groupName: String, val timeZone: String)

data class WorkContext(val accountId: UUID, val units: List<WorkUnit>)

data class TeamMember(val id: UUID, val name: String, val role: String?)
