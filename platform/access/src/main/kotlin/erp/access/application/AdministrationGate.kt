package erp.access.application

import erp.access.api.AdministrationChanged
import erp.access.domain.AUDIT_ALLOWED
import erp.access.domain.AdminPerson
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.JoiningMember
import erp.access.domain.PersonRule
import erp.access.domain.Sector
import erp.access.domain.ruleChanges
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.util.UUID

private const val PERSON_MISSING = "Pessoa não encontrada"

/**
 * O que toda escrita da administração de usuários faz: bloquear o grupo, exigir administrador, auditar e publicar o fato.
 * Também monta a ficha da pessoa, lida por pessoas e equipes.
 */
@Component
class AdministrationGate(
    private val accounts: AccountRepository,
    private val personPolicies: PersonPolicyRepository,
    private val policies: PolicyRepository,
    private val authorization: AuthorizationService,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    fun lockedGroup(actor: Actor, plant: PlantId): GroupId {
        val group = accounts.lockGroup(plant) ?: notFound("Unidade não encontrada")
        authorization.requireAdmin(actor, plant)
        return group
    }

    /** Uma fábrica ainda legada compartilha a maior revisão conhecida da conta até a primeira política local ser gravada. */
    fun person(plant: PlantId, id: UUID, sectors: List<Sector>? = null): AdminPerson {
        val policy = policy(plant, id, sectors)
        val record = accounts.person(plant, id) ?: notFound(PERSON_MISSING)
        return AdminPerson(
            id,
            record.name,
            record.login,
            policy.administrator,
            record.revision,
            personPolicies.personTeams(plant, id),
            policy.editableRules(),
            policy.summary(),
            personPolicies.personProfile(plant, id),
            record.email,
        )
    }

    /** A política da pessoa na fábrica; ausente quando ela não está nesta fábrica. */
    private fun policy(plant: PlantId, id: UUID, sectors: List<Sector>?): Authority {
        if (!policies.present(id, plant)) notFound(PERSON_MISSING)
        return policies.load(id, plant, sectors) ?: notFound(PERSON_MISSING)
    }

    /** Os integrantes de uma equipe, lidos em lote; um que não esteja na fábrica recusa a ficha inteira. */
    fun members(plant: PlantId, ids: Set<UUID>): Map<UUID, JoiningMember> = personPolicies.joining(plant, ids).also { found ->
        if (found.keys != ids) notFound(PERSON_MISSING)
    }

    fun sectorIds(plant: PlantId) = policies.sectors(plant).map { it.id }.toSet()

    fun log(actor: Actor, action: AuditAction, plant: PlantId, id: UUID) =
        audit.record(actor, action.key, "$plant/$id", AUDIT_ALLOWED, ADMINISTRATION)

    /**
     * Fecha o comando: audita a ação principal e publica o fato. Fica por último, depois de toda gravação; uma repetição
     * idempotente devolve antes e não chega aqui, por isso a auditoria e o fato não se separam. O fato padrão é
     * [AdministrationChanged]; a decisão operacional de conta legada publica o seu.
     */
    fun done(
        actor: Actor,
        action: AuditAction,
        plant: PlantId,
        target: Any,
        detail: String = ADMINISTRATION,
        fact: Any = AdministrationChanged(plant),
    ) {
        audit.record(actor, action.key, "$plant/$target", AUDIT_ALLOWED, detail.ifEmpty { ADMINISTRATION })
        events.publishEvent(fact)
    }

    fun logRules(actor: Actor, plant: PlantId, id: UUID, before: List<PersonRule>, after: List<PersonRule>) {
        for ((scope, change) in ruleChanges(before, after)) {
            audit.record(actor, AuditAction.ACCESS_RULE.key, "$plant/$id/$scope", AUDIT_ALLOWED, change)
        }
    }

    fun logProfile(actor: Actor, plant: PlantId, id: UUID, before: UUID?, after: UUID?) {
        if (before != after) {
            audit.record(actor, AuditAction.ACCESS_PROFILE.key, "$plant/$id", AUDIT_ALLOWED, "${shown(before)} → ${shown(after)}")
        }
    }

    private fun shown(profile: UUID?): String = profile?.toString() ?: "-"

    /** Audita a concessão ou a retirada de administrador, quando ela muda. */
    fun logAdministrator(actor: Actor, plant: PlantId, id: UUID, before: Boolean, after: Boolean) {
        if (before != after) log(actor, if (after) AuditAction.ADMIN_GRANT else AuditAction.ADMIN_REVOKE, plant, id)
    }
}

/** O motivo da operação da administração que não diz o que mudou. */
private const val ADMINISTRATION = "Administração do ERP"
