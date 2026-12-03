package erp.access.domain

import erp.shared.kernel.Reason
import erp.shared.kernel.ensure
import erp.shared.kernel.forbidden
import java.util.UUID

/** Fuso usado quando a fábrica ainda não tem calendário próprio. */
const val DEFAULT_TIME_ZONE = "America/Sao_Paulo"

data class Sector(val id: String, val name: String)

data class WorkUnit(
    val id: String,
    val name: String,
    val groupName: String,
    val actions: List<String?>,
    val sectors: List<Sector>,
    val timeZone: String,
    val managed: Boolean,
    val accessRevision: String,
)

/** Fábrica em que a conta participa, antes de aplicar a autoridade. */
data class PlantUnit(val id: String, val name: String, val groupName: String, val timeZone: String)

data class WorkContext(val accountId: UUID, val units: List<WorkUnit>)

data class TeamMember(val id: UUID, val name: String, val role: String?)

data class AccountGrant(val id: UUID, val name: String, val actions: List<String>)

data class GrantPage(val actions: List<String>, val accounts: List<AccountGrant>)

/**
 * Decisão de conceder ou revogar uma ação operacional a uma pessoa da fábrica.
 * A própria conta e os administradores não podem ser alvo; a ação precisa constar do catálogo operacional.
 */
data class OperationalGrantDecision(val requestId: UUID, val account: UUID, val action: String, val enabled: Boolean, val reason: Reason) {
    fun auditAction() = if (enabled) AuditAction.ACCESS_GRANT else AuditAction.ACCESS_REVOKE

    companion object {
        fun decide(
            requestId: UUID,
            account: UUID,
            action: String,
            enabled: Boolean,
            reason: String,
            catalog: List<String>,
            eligibleTarget: Boolean,
        ): OperationalGrantDecision {
            ensure(action in catalog && action != OPERATIONS_ADMINISTRATION) { "Ação operacional desconhecida" }
            val justification = Reason.of(reason)
            if (!eligibleTarget) forbidden()
            return OperationalGrantDecision(requestId, account, action, enabled, justification)
        }
    }

    /** Uma chave de requisição já usada só confirma a mesma decisão. */
    fun sameAs(other: OperationalGrantDecision) =
        account == other.account && action == other.action && enabled == other.enabled && reason == other.reason
}

/** O que a tela precisa para levar ao login do cliente: nome exibido, realm e cliente público do login. */
data class TenantLogin(val name: String, val realm: String, val clientId: String = "erp-web")
