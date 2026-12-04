package erp.access.adapters.web

import erp.access.application.TenantLoginQuery
import erp.access.domain.TenantLogin
import erp.shared.web.PublicRoute
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Login por cliente, fase 3: a tela pergunta, sem login, qual empresa atende o endereço aberto e em qual realm entrar. */
@RestController
class TenantController(private val tenants: TenantLoginQuery) {
    @PublicRoute
    @GetMapping("/api/tenant")
    fun tenant(request: HttpServletRequest): TenantLogin = tenants.login(host(request))

    /** Endereço pedido pelo navegador: o proxy local repassa o original em X-Forwarded-Host. */
    private fun host(request: HttpServletRequest): String {
        val forwarded = request.getHeader("X-Forwarded-Host")?.substringBefore(',')?.trim()
        val value = forwarded?.ifEmpty { null } ?: request.serverName
        return value.substringBefore(':').lowercase()
    }
}
