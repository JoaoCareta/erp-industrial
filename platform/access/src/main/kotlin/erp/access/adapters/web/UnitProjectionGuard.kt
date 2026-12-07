package erp.access.adapters.web

import erp.access.api.ScopedProjection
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
        val method = handler as? HandlerMethod ?: return true
        val jwt = (request.userPrincipal as? Authentication)?.principal as? Jwt ?: return unauthorized(response)
        guard(method, Actor(jwt.issuer?.toString().orEmpty(), jwt.subject), request.plant())
        return true
    }

    private fun guard(method: HandlerMethod, actor: Actor, plant: PlantId) {
        val scoped = method.getMethodAnnotation(ScopedProjection::class.java)
        if (scoped == null) authorization.requireWholeRecords(actor, plant, method.beanType.getAnnotation(UnitRoutes::class.java)?.module)
    }

    private fun HttpServletRequest.plant(): PlantId {
        val variables = getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<*, *>
        return PlantId(variables?.get("plant") as? String ?: forbidden())
    }

    private fun unauthorized(response: HttpServletResponse): Boolean {
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
        return false
    }
}
