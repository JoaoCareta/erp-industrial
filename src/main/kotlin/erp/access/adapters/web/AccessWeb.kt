package erp.access.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.access.application.AuthorizationService
import erp.access.application.OperationalGrants
import erp.access.application.TeamQuery
import erp.access.application.WorkContextQuery
import erp.access.domain.GrantPage
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.shared.kernel.PlantId
import erp.shared.web.SignedInRoute
import erp.shared.web.currentActor
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.core.MethodParameter
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.HandlerMethod
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.util.UUID

private const val ACCESS_ATTRIBUTE = "erp.access.grant"

/**
 * Antes do handler, primeiro o [UnitProjectionGuard] (rotas de unidade) e depois [RequiresAction], na ordem declarada;
 * a última concessão chega ao parâmetro [PlantAccess]. A negativa é auditada e interrompe a requisição antes da leitura do corpo.
 */
@Configuration
class AccessWebConfiguration(private val authorization: AuthorizationService) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(UnitProjectionGuard(authorization)).addPathPatterns("/api/units/**")
        registry.addInterceptor(object : HandlerInterceptor {
            override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
                val required = (handler as? HandlerMethod)?.getMethodAnnotation(RequiresAction::class.java) ?: return true
                val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as Map<*, *>
                val plant = PlantId(variables["plant"] as String)
                val sector = if (required.sector) variables["sector"] as String else null
                val actor = currentActor()
                val grants = required.actions.map {
                    if (required.group) authorization.requireGroup(actor, it, plant) else authorization.require(actor, it, plant, sector)
                }
                request.setAttribute(ACCESS_ATTRIBUTE, grants.last())
                return true
            }
        })
    }

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(object : HandlerMethodArgumentResolver {
            override fun supportsParameter(parameter: MethodParameter) = parameter.parameterType == PlantAccess::class.java

            override fun resolveArgument(
                parameter: MethodParameter,
                mavContainer: ModelAndViewContainer?,
                webRequest: NativeWebRequest,
                binderFactory: WebDataBinderFactory?,
            ): PlantAccess = checkNotNull(webRequest.getAttribute(ACCESS_ATTRIBUTE, NativeWebRequest.SCOPE_REQUEST) as PlantAccess?) {
                "Handler sem @RequiresAction recebeu PlantAccess"
            }
        })
    }
}

@RestController
@RequestMapping("/api")
class AccountsController(private val contexts: WorkContextQuery, private val teams: TeamQuery) {
    @SignedInRoute
    @GetMapping("/me/context")
    fun context(): WorkContext = contexts.context(currentActor())

    @ScopedProjection
    @GetMapping("/units/{plant}/sectors/{sector}/team")
    @RequiresAction(Permission.TEAM_OPEN, sector = true)
    fun team(access: PlantAccess, @PathVariable sector: String): List<TeamMember> = teams.team(access.actor, access.plant, sector)
}

data class GrantDecisionRequest(val enabled: Boolean, val reason: String, val requestId: UUID)

/** Ações operacionais das contas legadas; só o administrador da fábrica consulta e decide. */
@RestController
@RequestMapping("/api/units/{plant}/operational-access")
@UnitRoutes(UnitModule.ADMINISTRATION)
class OperationalAccessController(private val grants: OperationalGrants) {
    @GetMapping
    fun list(@PathVariable plant: String): GrantPage = grants.page(currentActor(), PlantId(plant))

    @PutMapping("/{id}/{action}")
    fun set(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @PathVariable action: String,
        @RequestBody input: GrantDecisionRequest,
    ): GrantPage = grants.decide(currentActor(), PlantId(plant), id, action, input.requestId, input.enabled, input.reason)
}
