package erp.access.adapters.persistence

import erp.access.application.ProfileRepository
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcProfiles(private val db: JdbcTemplate) : ProfileRepository {
    override fun profiles(plant: PlantId): List<AdminProfile> = db.profiles(plant, null)

    override fun profile(plant: PlantId, id: UUID): AdminProfile? = db.profiles(plant, id).firstOrNull()

    override fun idTaken(id: UUID) = db.one("select count(*) from access_profile where id=?", Int::class.java, id) > 0

    private fun replaceProfileRights(id: UUID, rights: Set<String>) {
        db.update("delete from access_profile_right where profile_id=?", id)
        for (key in rights) db.update("insert into access_profile_right(profile_id,permission_key) values(?,?)", id, key)
    }

    override fun createProfile(plant: PlantId, input: ProfileInput, id: UUID) {
        db.update(
            "insert into access_profile(id,plant_id,name,description,scope) values(?,?,?,?,?)",
            id,
            plant.value,
            input.trimmedName,
            input.trimmedDescription,
            input.scope,
        )
        replaceProfileRights(id, input.rights)
    }

    override fun updateProfile(plant: PlantId, input: ProfileInput, id: UUID) {
        db.update(
            "update access_profile set name=?,description=?,scope=?,revision=revision+1 where plant_id=? and id=?",
            input.trimmedName,
            input.trimmedDescription,
            input.scope,
            plant.value,
            id,
        )
        replaceProfileRights(id, input.rights)
        db.update("update user_policy set revision=revision+1 where plant_id=? and profile_id=?", plant.value, id)
    }

    override fun removeProfile(plant: PlantId, id: UUID) {
        db.update(
            """insert into removed_record(kind,plant_id,record_id,snapshot)
            select 'profile',f.plant_id,f.id,json_object('name',f.name,'description',f.description,'scope',f.scope,'revision',f.revision,
                'rights',(select json_arrayagg(r.permission_key) from access_profile_right r where r.profile_id=f.id),
                'people',(select json_arrayagg(u.account_id) from user_policy u where u.plant_id=f.plant_id and u.profile_id=f.id))
            from access_profile f where f.plant_id=? and f.id=?""",
            plant.value,
            id,
        )
        db.update("update user_policy set profile_id=null,revision=revision+1 where plant_id=? and profile_id=?", plant.value, id)
        db.update("delete from access_profile where plant_id=? and id=?", plant.value, id)
    }
}

/** Os perfis da fábrica, ou só [id], com permissões e quantas pessoas ativas os usam: duas consultas no total. */
private fun JdbcTemplate.profiles(plant: PlantId, id: UUID?): List<AdminProfile> {
    val only = if (id == null) "" else " and f.id=?"
    val keys = listOfNotNull<Any>(plant.value, id).toTypedArray()
    val profiles = query(
        """select f.id,f.name,f.description,f.scope,f.revision,(select count(*) from user_policy u join account a on a.id=u.account_id
            where a.active and u.plant_id=f.plant_id and u.profile_id=f.id) from access_profile f where f.plant_id=?$only order by f.name,f.id""",
        { row, _ ->
            AdminProfile(
                row.getObject(1, UUID::class.java),
                row.getString(2),
                row.getString(3),
                row.getString(4),
                emptySet(),
                row.getInt(5),
                row.getInt(6),
            )
        },
        *keys,
    )
    if (profiles.isEmpty()) return profiles
    val rights = query(
        """select f.id,r.permission_key from access_profile_right r join access_profile f on f.id=r.profile_id
            where f.plant_id=?$only order by r.permission_key""",
        { row, _ -> row.getObject(1, UUID::class.java) to row.getString(2) },
        *keys,
    ).groupBy({ it.first }, { it.second })
    return profiles.map { it.copy(rights = rights[it.id].orEmpty().toSet()) }
}
