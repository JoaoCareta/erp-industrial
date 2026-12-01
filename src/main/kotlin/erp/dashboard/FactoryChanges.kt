package erp.dashboard

import erp.access.Access
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.bind.annotation.*
import org.springframework.web.context.request.async.DeferredResult
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.ModelAndView
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class FactoryRevision(val revision:UUID = UUID.randomUUID())

/** Mantém uma revisão opaca por fábrica consultada nesta instância do piloto. Uma espera deixa livres a conexão JDBC e a thread do servidor. */
@Service
class FactoryChanges {
    private class Channel {
        var current=FactoryRevision()
        val waiting=mutableSetOf<DeferredResult<FactoryRevision>>()
    }
    private val channels=ConcurrentHashMap<String,Channel>()

    fun listen(plant:String,after:UUID?):DeferredResult<FactoryRevision> {
        val channel=channels.computeIfAbsent(plant) { Channel() }
        synchronized(channel) {
            val result=DeferredResult<FactoryRevision>(25_000L,channel.current)
            if(after==channel.current.revision) {
                channel.waiting.add(result)
                result.onCompletion { synchronized(channel) { channel.waiting.remove(result) } }
            } else result.setResult(channel.current)
            return result
        }
    }

    fun changed(plant:String) {
        val channel=channels[plant] ?: return
        val next=FactoryRevision()
        val listeners=synchronized(channel) {
            channel.current=next
            channel.waiting.toList().also { channel.waiting.clear() }
        }
        listeners.forEach { it.setResult(next) }
    }
}

@RestController
@RequestMapping("/api/units/{plant}/dashboard")
class FactoryChangesApi(private val access:Access,private val changes:FactoryChanges) {
    @erp.ScopedProjection
    @GetMapping("/changes")
    fun changes(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@RequestParam(required=false) after:UUID?):DeferredResult<FactoryRevision> {
        access.check(jwt,"dashboard.read",plant)
        return changes.listen(plant,after)
    }
}

/** Os serviços transacionais encerram o comando antes de postHandle. Uma transação externa adia o sinal até o seu próprio commit. */
@Configuration
class DashboardWriteNotifications(private val changes:FactoryChanges):WebMvcConfigurer, HandlerInterceptor {
    override fun addInterceptors(registry:InterceptorRegistry) {
        registry.addInterceptor(this).addPathPatterns(
            "/api/units/{plant}/stock/**", "/api/units/{plant}/production-orders/**",
            "/api/units/{plant}/planning/**", "/api/units/{plant}/sales/**",
            "/api/units/{plant}/purchases/**", "/api/units/{plant}/outsourcing/**",
            "/api/units/{plant}/products/{product}/drafts/{draft}/publication",
            "/api/units/{plant}/catalog/**", "/api/units/{plant}/operational-access/**"
        )
    }

    override fun postHandle(request:HttpServletRequest,response:HttpServletResponse,handler:Any,modelAndView:ModelAndView?) {
        if (request.method !in setOf("PUT","POST","PATCH","DELETE") || response.status !in 200..299) return
        val variables=request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as Map<*,*>
        val plant=variables["plant"] as String
        if(TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object:TransactionSynchronization {
                override fun afterCommit() = changes.changed(plant)
            })
        } else changes.changed(plant)
    }
}
