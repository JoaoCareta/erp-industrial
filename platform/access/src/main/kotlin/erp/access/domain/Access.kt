package erp.access.domain

import java.util.UUID

/** Fuso usado quando a fábrica ainda não tem calendário próprio. */
const val DEFAULT_TIME_ZONE = "America/Sao_Paulo"

data class Sector(val id: String, val name: String)

data class WorkUnit(
    val id: String,
    val name: String,
    val groupName: String,
    val actions: List<String?>,
    val sectors: List<Sector>,
    val timeZone: String,
    val managed: Boolean,
    val accessRevision: String,
)

/** Fábrica em que a conta participa, antes de aplicar a autoridade. */
data class PlantUnit(val id: String, val name: String, val groupName: String, val timeZone: String)

data class WorkContext(val accountId: UUID, val units: List<WorkUnit>)

data class TeamMember(val id: UUID, val name: String, val role: String?)
