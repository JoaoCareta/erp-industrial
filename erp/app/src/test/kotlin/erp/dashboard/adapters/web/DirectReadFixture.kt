package erp.dashboard.adapters.web

import erp.planning.api.PlanningFortnight
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.RestController

/**
 * Exemplo ruim do `HarnessSelfTest`: controller do Painel que lê o Planejamento direto. O perfil, que nunca é ligado, tira o
 * controller do contexto Spring dos testes de integração.
 */
@Profile("harness-fixture")
@RestController
class DirectReadFixture(private val fortnights: PlanningFortnight) {
    fun read(group: GroupId, plant: PlantId) = fortnights.fortnight(group, plant)
}
