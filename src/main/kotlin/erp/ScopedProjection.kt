package erp

import erp.access.Access
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.method.HandlerMethod
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/** The handler checks each requested action and projects every returned record and field before serialization. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ScopedProjection

/** Unprojected reads and writes require the complete unit and all fields of their originating module. */
@Configuration
class UnitProjectionGuard(private val access:Access): WebMvcConfigurer, HandlerInterceptor {
    override fun addInterceptors(registry:InterceptorRegistry) {
        registry.addInterceptor(this).addPathPatterns("/api/units/**")
    }

    override fun preHandle(request:HttpServletRequest,response:HttpServletResponse,handler:Any):Boolean {
        if (handler !is HandlerMethod) return true
        val jwt = (request.userPrincipal as? Authentication)?.principal as? Jwt
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val path = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.toString().orEmpty()
        val vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<*,*>
        val plant = vars?.get("plant") as? String ?: throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (handler.hasMethodAnnotation(ScopedProjection::class.java)) return true
        val segment = path.substringAfter("/api/units/{plant}/","").substringBefore('/')
        if (segment == "user-administration" || segment == "operational-access") {
            access.requireAdmin(jwt,plant)
            return true
        }
        val module = when(segment) {
            "production-orders" -> "orders"
            "catalog","products" -> "engineering"
            "sectors" -> "team"
            "costs","dashboard","planning","outsourcing","purchases","sales","stock" -> segment
            else -> {
                if (access.managed(jwt,plant)) throw ResponseStatusException(HttpStatus.FORBIDDEN)
                return true
            }
        }
        access.requireUnprojected(jwt,plant,module)
        return true
    }
}
