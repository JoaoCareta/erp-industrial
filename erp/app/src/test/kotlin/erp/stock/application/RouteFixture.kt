package erp.stock.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.domain.UnkeyedFixture
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Exemplo ruim do `HarnessSelfTest`: controller fora do adaptador web, rota de unidade sem `@UnitRoutes`, sem autorização
 * e recebendo o enum direto. O perfil, que nunca é ligado, tira o controller do contexto Spring dos testes de integração.
 * A rota `informed` só pergunta o alcance da pessoa, sem negar nada, e também reprova.
 * A rota `gated` é o exemplo bom: autoriza dentro de uma lambda, como as leituras do Painel dentro do `ReportGate`.
 */
@Profile("harness-fixture")
@RestController
@RequestMapping("/api/units/{plant}/route-fixture")
class RouteFixture(private val authorizer: Authorizer) {
    @GetMapping
    fun list(@RequestParam kind: UnkeyedFixture): String = kind.toString()

    @GetMapping("/gated")
    fun gated(actor: Actor, @PathVariable plant: String): String =
        later { authorizer.scope(actor, Permission.DASHBOARD_OPEN, PlantId(plant)).toString() }

    @GetMapping("/informed")
    fun informed(actor: Actor, @PathVariable plant: String): String {
        val scope = authorizer.availableScope(actor, Permission.DASHBOARD_OPEN, PlantId(plant))
        return "$scope ${authorizer.managed(actor, PlantId(plant))}"
    }

    private fun later(read: () -> String) = read()
}
