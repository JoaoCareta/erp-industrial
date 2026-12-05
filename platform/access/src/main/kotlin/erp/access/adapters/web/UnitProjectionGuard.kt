package erp.access.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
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
 * todos os campos do módulo que o controller declara em [UnitRoutes]. A administração exige o perfil Administrador; um
 * controller sem a marca falha fechado para contas gerenciadas. Rotas com [ScopedProjection] fazem as próprias verificações.
 */
class UnitProjectionGuard(private val authorization: AuthorizationService) : HandlerInterceptor {
    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (handler !is HandlerMethod) return true
        val jwt = (request.userPrincipal as? Authentication)?.principal as? Jwt
        if (jwt == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
            return false
        }
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<*, *>
        val plant = PlantId(variables?.get("plant") as? String ?: forbidden())
        if (handler.hasMethodAnnotation(ScopedProjection::class.java)) return true
        val actor = Actor(jwt.issuer?.toString().orEmpty(), jwt.subject)
        val module = handler.beanType.getAnnotation(UnitRoutes::class.java)?.module
        if (module == null) {
            if (authorization.managed(actor, plant)) forbidden()
            return true
        }
        if (module == UnitModule.ADMINISTRATION) {
            authorization.requireAdmin(actor, plant)
            return true
        }
        authorization.requireUnprojected(actor, plant, module.key)
        return true
    }
}
