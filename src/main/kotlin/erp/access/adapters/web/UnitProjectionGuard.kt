package erp.access.adapters.web

import erp.access.api.ScopedProjection
import erp.access.application.AuthorizationService
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.forbidden
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping

/**
 * Rotas de unidade sem [ScopedProjection] devolvem registros completos: a conta gerenciada precisa da fábrica inteira e de
 * todos os campos do módulo de origem. A administração exige o perfil Administrador; uma rota de módulo desconhecido
 * falha fechada para contas gerenciadas. Rotas com [ScopedProjection] fazem as próprias verificações.
 */
class UnitProjectionGuard(private val authorization: AuthorizationService) : HandlerInterceptor {
    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (handler !is HandlerMethod) return true
        val jwt = (request.userPrincipal as? Authentication)?.principal as? Jwt
        if (jwt == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
            return false
        }
        val path = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.toString().orEmpty()
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<*, *>
        val plant = PlantId(variables?.get("plant") as? String ?: forbidden())
        if (handler.hasMethodAnnotation(ScopedProjection::class.java)) return true
        val actor = Actor(jwt.issuer?.toString().orEmpty(), jwt.subject)
        val segment = path.substringAfter("/api/units/{plant}/", "").substringBefore('/')
        if (segment == "user-administration" || segment == "operational-access") {
            authorization.requireAdmin(actor, plant)
            return true
        }
        val module = when (segment) {
            "production-orders" -> "orders"
            "catalog", "products" -> "engineering"
            "sectors" -> "team"
            "costs", "dashboard", "planning", "outsourcing", "purchases", "sales", "stock" -> segment
            else -> {
                if (authorization.managed(actor, plant)) forbidden()
                return true
            }
        }
        authorization.requireUnprojected(actor, plant, module)
        return true
    }
}
