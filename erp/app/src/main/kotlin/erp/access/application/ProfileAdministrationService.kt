package erp.access.application

import erp.access.domain.AdminProfile
import erp.access.domain.AuditAction
import erp.access.domain.Decision
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.access.domain.requireRevision
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

private const val PROFILE_MISSING = "Perfil não encontrado"

/** Administração dos perfis de acesso: conjuntos nomeados de permissões, com nome único na fábrica. */
@Service
class ProfileAdministrationService(private val gate: AdministrationGate, private val profiles: ProfileRepository) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createProfile(actor: Actor, plant: PlantId, input: ProfileInput): AdminProfile {
        val id = input.id ?: UUID.randomUUID()
        gate.lockedGroup(actor, plant)
        input.validate()
        val existing = profiles.profile(plant, id)
        if (existing != null) {
            if (existing.replays(input)) return existing
            staleRecord()
        }
        requireUniqueName(plant, id, input)
        profiles.createProfile(plant, input, id)
        return saved(actor, plant, id, input, null)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateProfile(actor: Actor, plant: PlantId, id: UUID, input: ProfileInput): AdminProfile {
        gate.lockedGroup(actor, plant)
        input.validate()
        val existing = profiles.profile(plant, id)
        requireRevision(existing?.revision ?: notFound(PROFILE_MISSING), input.revision)
        requireUniqueName(plant, id, input)
        profiles.updateProfile(plant, input, id)
        return saved(actor, plant, id, input, existing)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteProfile(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        requireRevision((profiles.profile(plant, id) ?: notFound(PROFILE_MISSING)).revision, revision)
        profiles.removeProfile(plant, id)
        gate.done(actor, AuditAction.PROFILE_REMOVE, plant, id)
    }

    private fun requireUniqueName(plant: PlantId, id: UUID, input: ProfileInput) {
        if (profiles.profiles(plant).any { it.id != id && it.name.equals(input.trimmedName, ignoreCase = true) }) {
            conflict("Já existe um perfil com esse nome")
        }
    }

    private fun saved(actor: Actor, plant: PlantId, id: UUID, input: ProfileInput, existing: AdminProfile?): AdminProfile {
        val rights = { keys: Set<String> -> keys.map { PersonRule(it, null, Decision.ALLOW) } }
        gate.logRules(actor, plant, id, rights(existing?.rights.orEmpty()), rights(input.rights))
        gate.done(actor, if (existing == null) AuditAction.PROFILE_CREATE else AuditAction.PROFILE_UPDATE, plant, id)
        return profiles.profile(plant, id) ?: notFound(PROFILE_MISSING)
    }
}
