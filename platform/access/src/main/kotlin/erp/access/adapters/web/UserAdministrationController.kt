package erp.access.adapters.web

import erp.access.api.PlantSector
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.access.application.AccessHistoryQuery
import erp.access.application.AdministrationQuery
import erp.access.application.PersonAdministrationService
import erp.access.application.ProfileAdministrationService
import erp.access.application.TeamAdministrationService
import erp.access.domain.AdminPerson
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.AuditPage
import erp.access.domain.DirectoryView
import erp.access.domain.PersonEntry
import erp.access.domain.PersonInput
import erp.access.domain.ProfileInput
import erp.access.domain.SectorChange
import erp.access.domain.SectorInput
import erp.access.domain.TeamInput
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

/** As exclusões levam a revisão lida na URL (`?revision=`), não no corpo, que um proxy pode descartar num `DELETE`. */
@RestController
@RequestMapping("/api/units/{plant}/user-administration")
@UnitRoutes(UnitModule.ADMINISTRATION)
class UserAdministrationController(
    private val directory: AdministrationQuery,
    private val history: AccessHistoryQuery,
    private val people: PersonAdministrationService,
    private val teams: TeamAdministrationService,
    private val profiles: ProfileAdministrationService,
) {
    @GetMapping
    fun view(@PathVariable plant: String): DirectoryView = directory.view(currentActor(), PlantId(plant))

    @GetMapping("/history")
    fun history(
        @PathVariable plant: String,
        @RequestParam(required = false) person: UUID?,
        @RequestParam(required = false) from: LocalDate?,
        @RequestParam(required = false) until: LocalDate?,
        @RequestParam(required = false) before: Long?,
    ): AuditPage = history.history(currentActor(), PlantId(plant), person, from, until, before)

    @GetMapping("/people")
    fun people(
        @PathVariable plant: String,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) after: String?,
    ): Page<PersonEntry> = directory.people(currentActor(), PlantId(plant), q, after)

    @GetMapping("/people/{id}")
    fun person(@PathVariable plant: String, @PathVariable id: UUID): AdminPerson = directory.person(currentActor(), PlantId(plant), id)

    @PostMapping("/people")
    fun createPerson(@PathVariable plant: String, @RequestBody input: PersonInput): AdminPerson =
        people.createPerson(currentActor(), PlantId(plant), input)

    @PutMapping("/people/{id}")
    fun updatePerson(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: PersonInput): AdminPerson =
        people.updatePerson(currentActor(), PlantId(plant), id, input)

    @DeleteMapping("/people/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deletePerson(@PathVariable plant: String, @PathVariable id: UUID, @RequestParam revision: Int) =
        people.deletePerson(currentActor(), PlantId(plant), id, revision)

    @PostMapping("/teams")
    fun createTeam(@PathVariable plant: String, @RequestBody input: TeamInput): AdminTeam =
        teams.createTeam(currentActor(), PlantId(plant), input)

    @PutMapping("/teams/{id}")
    fun updateTeam(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: TeamInput): AdminTeam =
        teams.updateTeam(currentActor(), PlantId(plant), id, input)

    @DeleteMapping("/teams/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteTeam(@PathVariable plant: String, @PathVariable id: UUID, @RequestParam revision: Int) =
        teams.deleteTeam(currentActor(), PlantId(plant), id, revision)

    @PostMapping("/profiles")
    fun createProfile(@PathVariable plant: String, @RequestBody input: ProfileInput): AdminProfile =
        profiles.createProfile(currentActor(), PlantId(plant), input)

    @PutMapping("/profiles/{id}")
    fun updateProfile(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: ProfileInput): AdminProfile =
        profiles.updateProfile(currentActor(), PlantId(plant), id, input)

    @DeleteMapping("/profiles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteProfile(@PathVariable plant: String, @PathVariable id: UUID, @RequestParam revision: Int) =
        profiles.deleteProfile(currentActor(), PlantId(plant), id, revision)
}

/** Setores da unidade: cadastro, marca de etapa da produção, parâmetros e exclusão do setor sem uso. */
@RestController
@RequestMapping("/api/units/{plant}/user-administration/sectors")
@UnitRoutes(UnitModule.ADMINISTRATION)
class SectorAdministrationController(private val teams: TeamAdministrationService) {
    @PostMapping
    fun createSector(@PathVariable plant: String, @RequestBody input: SectorInput): PlantSector =
        teams.createSector(currentActor(), PlantId(plant), input)

    @PutMapping("/{id}")
    fun updateSector(@PathVariable plant: String, @PathVariable id: String, @RequestBody change: SectorChange): PlantSector =
        teams.updateSector(currentActor(), PlantId(plant), id, change)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteSector(@PathVariable plant: String, @PathVariable id: String) = teams.deleteSector(currentActor(), PlantId(plant), id)
}
