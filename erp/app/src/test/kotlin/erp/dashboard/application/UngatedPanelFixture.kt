package erp.dashboard.application

import erp.production.api.StageTotals
import erp.shared.kernel.PlantId
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Service

/**
 * Exemplo ruim do `HarnessSelfTest`: serviço do Painel que lê a Produção fora do `ReportGate`. O perfil, que nunca é
 * ligado, tira o serviço do contexto Spring dos testes de integração.
 */
@Profile("harness-fixture")
@Service
class UngatedPanelFixture(private val stages: StageTotals) {
    fun rows(plant: PlantId) = stages.rows(plant)
}
