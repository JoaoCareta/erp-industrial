package erp.access.application

import erp.access.domain.TenantLogin
import erp.access.domain.TenantLogins
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Login por cliente: qual cliente atende o endereço aberto, perguntado pela tela antes do login. */
@Service
class TenantLoginQuery(private val tenants: TenantRepository) {
    /** Um endereço desconhecido recebe só "Empresa não encontrada", sem revelar quais clientes existem. */
    @Transactional(readOnly = true)
    fun login(host: String): TenantLogin =
        TenantLogins.resolve(host, tenants.addresses(), tenants.count()) ?: notFound("Empresa não encontrada")
}
