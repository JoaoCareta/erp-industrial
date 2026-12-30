package erp.access.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId

/** Um administrador alterou pessoas, equipes ou perfis da fábrica. */
data class AdministrationChanged(override val plant: PlantId) : PlantEvent
