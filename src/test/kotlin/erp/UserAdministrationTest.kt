package erp

import erp.access.Access
import erp.access.DirectoryIdentity
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserAdministrationTest @Autowired constructor(val mvc: MockMvc, val db: JdbcTemplate, val access: Access) {
    @MockitoBean lateinit var identity: DirectoryIdentity
    val issuer = System.getenv("OIDC_ISSUER")
    val admin = "00000000-0000-4000-8000-000000000002"
    val leader = "00000000-0000-4000-8000-000000000001"
    val path = "/api/units/eduk/user-administration"
    fun token(id: String) = Jwt.withTokenValue("test").header("alg","none").issuer(issuer).subject(id).build()
    fun principal(id: String) = jwt().jwt(token(id))

    @Test fun managementRequiresAnAdministratorInTheSelectedPlant() {
        mvc.get(path) { with(principal(leader)) }.andExpect { status { isForbidden() } }
        mvc.get("/api/units/birigui/user-administration") { with(principal(admin)) }.andExpect { status { isForbidden() } }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.modules.length()") { value(12) }
            jsonPath("$.people[?(@.name == 'Líder Birigui')]") { isEmpty() }
        }
    }

    @Test fun teamInheritanceIndividualDenialPromotionRevocationAndDeletionUseCurrentRules() {
        val team = UUID.randomUUID()
        val id = UUID.randomUUID()
        val password = "temporaria-local-1234"
        val login = "maria.teste"
        `when`(identity.provision(issuer,id,login,"Maria",password)).thenReturn(id.toString())
        mvc.post("$path/teams") {
            with(principal(admin)); contentType=APPLICATION_JSON
            content="""{"id":"$team","name":"Pintura de placas","sectorId":"pintura","rights":["board.open","board.data.people","board.data.costs"],"memberIds":[]}"""
        }.andExpect { status { is2xxSuccessful() } }
        val deny = """[{"key":"board.data.costs","decision":"deny","sectorId":"pintura"}]"""
        fun person(isAdmin: Boolean, revision: Int, rules: String = deny) =
            """{"id":"$id","login":"$login","name":"Maria","administrator":$isAdmin,"revision":$revision,"teamIds":["$team"],"rules":$rules}"""
        mvc.post("$path/people") {
            with(principal(admin)); contentType=APPLICATION_JSON
            content=person(false,0).dropLast(1)+""","temporaryPassword":"$password"}"""
        }.andExpect { status { is2xxSuccessful() }; jsonPath("$.revision") { value(1) }; jsonPath("$.temporaryPassword") { doesNotExist() } }
        val maria = token(id.toString())
        val scope = access.scope(maria,"board.open","eduk")
        assertTrue(scope.allows("pintura")); assertFalse(scope.allows("corte")); assertFalse(scope.unrestricted)
        assertTrue(scope.allowsField("board.data.people","pintura")); assertFalse(scope.allowsField("board.data.costs","pintura"))
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=person(true,1) }
            .andExpect { status { isOk() } }
        mvc.get(path) { with(principal(id.toString())) }.andExpect { status { isOk() } }
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=person(false,1) }
            .andExpect { status { isConflict() } }
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=person(false,2) }
            .andExpect { status { isOk() } }
        mvc.get(path) { with(principal(id.toString())) }.andExpect { status { isForbidden() } }
        mvc.delete("$path/teams/$team") { with(principal(admin)); contentType=APPLICATION_JSON; content="""{"revision":2}""" }
            .andExpect { status { isNoContent() } }
        mvc.delete("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content="""{"revision":4}""" }
            .andExpect { status { isNoContent() } }
        mvc.get("/api/me/context") { with(principal(id.toString())) }.andExpect { status { isForbidden() } }
        assertEquals(1,db.queryForObject("select count(*) from account where id=? and removed_at is not null",Int::class.java,id))
        verify(identity).disable(issuer,id.toString())
    }

    @Test fun anOperatorCannotGiveAdministrativePrivilegesOrClaimForeignTeams() {
        val id=UUID.randomUUID()
        fun attempt(actor:String,person:String,expected:Int) {
            mvc.post("$path/people") { with(principal(actor)); contentType=APPLICATION_JSON; content=person }
                .andExpect { status { isEqualTo(expected) } }
        }
        val base="""{"id":"$id","login":"a.test","name":"A","temporaryPassword":"long-password-local","teamIds":[],"rules":[]}"""
        attempt(leader,base,403)
        attempt(admin,base.replace("long-password-local","curta"),400)
        attempt(admin,base.replace("\"rules\":[]",""" "rules":[{"key":"admin.delegate","decision":"allow"}]"""),400)
        attempt(admin,base.replace("\"rules\":[]",""" "rules":[{"key":"board.open","sectorId":"inexistente","decision":"allow"}]"""),400)
        attempt(admin,base.replace("\"teamIds\":[]",""" "teamIds":["${UUID.randomUUID()}"]"""),404)
        verifyNoInteractions(identity)
    }

    @Test fun changingTeamsAndPersonalOverridesTakesEffectOnTheSameToken() {
        val team=UUID.randomUUID()
        val id=UUID.fromString(leader)
        val jwt=token(leader)
        val base="""{"id":"$team","name":"Corte a laser","sectorId":"corte","rights":["board.open","board.data.prices"],"memberIds":["$id"]}"""
        mvc.post("$path/teams") { with(principal(admin)); contentType=APPLICATION_JSON; content=base }
            .andExpect { status { isOk() }; jsonPath("$.memberIds[0]") { value(leader) } }
        mvc.post("$path/teams") { with(principal(admin)); contentType=APPLICATION_JSON; content=base }
            .andExpect { status { isOk() }; jsonPath("$.revision") { value(1) } }
        assertTrue(access.scope(jwt,"board.open","eduk").allowsField("board.data.prices","corte"))
        val rules="""[{"key":"board.open","decision":"allow"},{"key":"board.open","sectorId":"pintura","decision":"deny"},
            {"key":"board.data.prices","decision":"deny"},{"key":"board.data.prices","sectorId":"corte","decision":"allow"}]"""
        val update="""{"name":"Ana","login":"","teamIds":["$team"],"rules":$rules,"revision":1}"""
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=update }
            .andExpect { status { isOk() }; jsonPath("$.revision") { value(2) } }
        val scope=access.scope(jwt,"board.open","eduk")
        assertTrue(scope.allows("corte")); assertTrue(scope.allowsField("board.data.prices","corte"))
        assertFalse(scope.allows("pintura")); assertFalse(scope.allowsField("board.data.prices","pintura"))
        val changed=base.replace("\"sectorId\":\"corte\"","\"sectorId\":\"pintura\"")
            .replace("""["$id"]""","[]").dropLast(1)+""","revision":1}"""
        mvc.put("$path/teams/$team") { with(principal(admin)); contentType=APPLICATION_JSON; content=changed }
            .andExpect { status { isOk() }; jsonPath("$.memberIds") { isEmpty() }; jsonPath("$.revision") { value(2) } }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.people[?(@.id == '$id' && @.revision == 3)]") { isNotEmpty() }
        }
        verifyNoInteractions(identity)
    }

    @Test fun anAdministratorCanCreateATeamlessAccountAndUpdateItsLoginAndName() {
        val id=UUID.randomUUID()
        val password="temporaria-mudar-123"
        val create="""{"id":"$id","name":"Nova pessoa","login":"nova","temporaryPassword":"$password"}"""
        `when`(identity.provision(issuer,id,"nova","Nova pessoa",password)).thenReturn(id.toString())
        repeat(2) {
            mvc.post("$path/people") { with(principal(admin)); contentType=APPLICATION_JSON; content=create }
                .andExpect { status { isOk() }; jsonPath("$.revision") { value(1) } }
        }
        verify(identity,times(1)).provision(issuer,id,"nova","Nova pessoa",password)
        mvc.get("/api/me/context") { with(principal(id.toString())) }.andExpect {
            jsonPath("$.units[0].managed") { value(true) }; jsonPath("$.units[0].actions") { isEmpty() }
        }
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON
            content="""{"name":"Pessoa editada","login":"pessoa.editada","revision":1}""" }
            .andExpect { status { isOk() }; jsonPath("$.login") { value("pessoa.editada") }; jsonPath("$.name") { value("Pessoa editada") } }
        verify(identity).update(issuer,id.toString(),"pessoa.editada","Pessoa editada")
    }

    @Test fun staleDirectoryRequestsCannotOverwriteOrRecreateRecords() {
        val id=UUID.randomUUID()
        val team=UUID.randomUUID()
        val other=UUID.randomUUID()
        val pass="temporaria-segura-local"
        `when`(identity.provision(issuer,id,"novo","Novo",pass)).thenReturn(id.toString())
        fun make(body:String,status:Int) {
            mvc.post("$path/people") { with(principal(admin)); contentType=APPLICATION_JSON; content=body }
                .andExpect { this.status { isEqualTo(status) } }
        }
        fun makeTeam(body:String,status:Int) {
            mvc.post("$path/teams") { with(principal(admin)); contentType=APPLICATION_JSON; content=body }
                .andExpect { this.status { isEqualTo(status) } }
        }
        val teamBody="""{"id":"$team","sectorId":"corte","name":"Equipe","rights":[]}"""
        makeTeam(teamBody,200)
        val person="""{"id":"$id","name":"Novo","login":"novo","temporaryPassword":"$pass"}"""
        make(person,200)
        for(suffix in listOf(""","teamIds":["$team"]""",""","administrator":true""",""","rules":[{"key":"board.open","decision":"allow"}]""")) {
            make(person.dropLast(1)+suffix+"}",409)
        }
        make(person.replace("Novo","Outro"),409)
        make(person.replace("\"novo\"","\"outro\""),409)
        make(person.replace(id.toString(),other.toString()),409)
        make(person.replace(id.toString(),"00000000-0000-4000-8000-000000000005"),409)
        for(login in listOf("","a b","x".repeat(129))) make(person.replace("\"novo\"","\"$login\""),400)
        make(person.replace("Novo",""),400)
        make(person.replace("Novo","a".repeat(129)),400)
        make(person.replace(""","temporaryPassword":"$pass"""",""),400)
        val allow="""{"key":"board.open","decision":"allow"}"""
        make(person.dropLast(1)+""","rules":[$allow,$allow]}""",400)
        make(person.dropLast(1)+""","rules":[{"key":"missing.open","decision":"allow"}]}""",400)
        make(person.dropLast(1)+""","rules":[{"key":"board.open","decision":"typo"}]}""",400)
        for(suffix in listOf(""","rights":["board.open"]""",""","memberIds":["$id"]"""))
            makeTeam(teamBody.dropLast(1)+suffix+"}",409)
        makeTeam(teamBody.replace("Equipe","Outro"),409)
        makeTeam(teamBody.replace("corte","pintura"),409)
        makeTeam(teamBody.replace("corte","unknown"),400)
        makeTeam(teamBody.replace("Equipe",""),400)
        makeTeam(teamBody.replace("Equipe","a".repeat(129)),400)
        mvc.put("$path/teams/$other") { with(principal(admin)); contentType=APPLICATION_JSON; content=teamBody }
            .andExpect { status { isNotFound() } }
        mvc.put("$path/people/$other") { with(principal(admin)); contentType=APPLICATION_JSON; content=person }
            .andExpect { status { isNotFound() } }
        val noPassword=person.replace(""","temporaryPassword":"$pass"""","").dropLast(1)
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=person.dropLast(1)+""","revision":1}""" }
            .andExpect { status { isBadRequest() } }
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=noPassword+""","teamIds":["$team"],"revision":1}""" }
            .andExpect { status { isOk() } }
        mvc.put("$path/people/$id") { with(principal(admin)); contentType=APPLICATION_JSON; content=noPassword+""","revision":2}""" }
            .andExpect { status { isOk() }; jsonPath("$.teamIds") { isEmpty() } }
        make(person,409)
        makeTeam(teamBody,409)
        verify(identity,times(1)).provision(issuer,id,"novo","Novo",pass)
    }

    @Test fun changingOrRemovingASharedLoginRequiresAuthorityInAllItsPlants() {
        val actor="00000000-0000-4000-8000-000000000007"
        val regional="00000000-0000-4000-8000-000000000006"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('birigui',?,true)",actor)
        val target="/api/units/birigui/user-administration/people/$regional"
        fun edit(login:String,name:String,expected:Int) {
            mvc.put(target) { with(principal(actor));contentType=APPLICATION_JSON
                content="""{"login":"$login","name":"$name","revision":0}""" }
                .andExpect { status { isEqualTo(expected) } }
        }
        edit("","Nome novo",400)
        edit("login.novo","Nome novo",403)
        mvc.delete(target) { with(principal(actor));contentType=APPLICATION_JSON;content="""{"revision":0}""" }
            .andExpect { status { isForbidden() } }
        edit("","Gerência regional",200)
        verifyNoInteractions(identity)
    }

    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    fun competingSavesOfATeamHaveOneWinnerAndOneStaleRevision() {
        val team=UUID.randomUUID()
        val target="$path/teams/$team"
        val start=java.util.concurrent.CountDownLatch(1)
        val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
        fun form(name:String)="""{"id":"$team","name":"$name","sectorId":"corte","rights":[],"revision":1}"""
        try {
            mvc.post("$path/teams") { with(principal(admin)); contentType=APPLICATION_JSON;content=form("Concorrência $team") }
                .andExpect { status { isOk() } }
            val saves=listOf("A","B").map { suffix ->
                pool.submit<Int> {
                    start.await()
                    mvc.put(target) { with(principal(admin));contentType=APPLICATION_JSON;content=form("$team-$suffix") }
                        .andReturn().response.status
                }
            }
            start.countDown()
            assertEquals(listOf(200,409),saves.map { it.get(12,java.util.concurrent.TimeUnit.SECONDS) }.sorted())
            assertEquals(2,db.queryForObject("select revision from access_team where id=?",Int::class.java,team))
        } finally {
            pool.shutdownNow()
            db.update("delete from access_team where id=?",team)
            db.update("delete from access_audit where target=?", "eduk/$team")
        }
    }
}
