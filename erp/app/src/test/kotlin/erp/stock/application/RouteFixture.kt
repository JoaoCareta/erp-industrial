package erp.stock.application

import erp.stock.domain.UnkeyedFixture
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Exemplo ruim do `HarnessSelfTest`: controller fora do adaptador web, rota de unidade sem `@UnitRoutes`, sem autorização
 * e recebendo o enum direto. O perfil, que nunca é ligado, tira o controller do contexto Spring dos testes de integração.
 */
@Profile("harness-fixture")
@RestController
@RequestMapping("/api/units/{plant}/route-fixture")
class RouteFixture {
    @GetMapping
    fun list(@RequestParam kind: UnkeyedFixture): String = kind.toString()
}
