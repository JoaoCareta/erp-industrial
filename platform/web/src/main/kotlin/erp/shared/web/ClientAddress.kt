package erp.shared.web

import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * Endereço de quem fez o pedido HTTP em curso, para a auditoria. Atrás do proxy local vale o `X-Forwarded-For` que ele
 * acrescenta (`server.forward-headers-strategy=native`). Fora de um pedido, nulo.
 */
object ClientAddress {
    private const val ADDRESS_MAX = 45

    fun current(): String? =
        (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request?.remoteAddr?.take(ADDRESS_MAX)
}
