package erp.access.adapters.web

import erp.access.application.TenantRepository
import erp.access.domain.TenantLogin
import erp.shared.kernel.notFound
import erp.shared.web.PublicRoute
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Login por cliente, fase 3: a tela pergunta, sem login, qual empresa atende o endereço aberto e em qual realm entrar.
 * Um endereço desconhecido recebe só "Empresa não encontrada", sem revelar quais clientes existem.
 */
@RestController
class TenantController(private val tenants: TenantRepository) {
    @PublicRoute
    @GetMapping("/api/tenant")
    fun tenant(request: HttpServletRequest): TenantLogin = tenants.login(host(request)) ?: notFound("Empresa não encontrada")

    /** Endereço pedido pelo navegador: o proxy local repassa o original em X-Forwarded-Host. */
    private fun host(request: HttpServletRequest): String {
        val forwarded = request.getHeader("X-Forwarded-Host")?.substringBefore(',')?.trim()
        val value = forwarded?.ifEmpty { null } ?: request.serverName
        return value.substringBefore(':').lowercase()
    }
}
