package erp

import erp.access.api.Permission
import erp.access.application.AdministrationChanged
import erp.access.application.AuthorizationService
import erp.access.application.DirectoryIdentity
import erp.access.application.PolicyRepository
import erp.access.application.TeamAdministrationService
import erp.access.domain.personId
import erp.harness.Races
import erp.plant.api.SectorInput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class UserAdministrationTest @Autowired constructor(val mvc: MockMvc, val db: JdbcTemplate, val access: AuthorizationService) {
    @MockitoBean lateinit var identity: DirectoryIdentity

    @Autowired lateinit var teams: TeamAdministrationService

    @Autowired lateinit var policies: PolicyRepository
    val issuer = System.getenv("OIDC_ISSUER")
    val admin = "00000000-0000-4000-8000-000000000002"
    val leader = "00000000-0000-4000-8000-000000000001"
    val path = "/api/units/eduk/user-administration"
    fun token(id: String) = Jwt.withTokenValue("test").header("alg", "none").issuer(issuer).subject(id).build()
    fun principal(id: String) = jwt().jwt(token(id))
    fun actor(token: Jwt) = Actor(token.issuer.toString(), token.subject)

    /** P4.7: o administrador lê o histórico da própria fábrica e dos acessos sem fábrica do grupo, do mais novo ao mais antigo. */
    @Test fun historyShowsOnlyThisPlantAndTheGroupNewestFirstInPages() {
        // A negação grava em transação própria e só soma à linha de igual teor do último minuto; fora dessa janela abre
        // uma linha nova. Negada antes das linhas do teste, ela fica abaixo delas no histórico nos dois casos.
        mvc.get("$path/history") { with(principal(leader)) }.andExpect { status { isForbidden() } }
        val mark = UUID.randomUUID().toString()
        fun audit(group: String, plant: String?, target: String, at: String? = null) = db.update(
            """insert into access_audit(actor,issuer,actor_name,group_id,plant_id,action,target,result,reason,ip,correlation,occurred_at)
            values(?,?,'Administrador',?,?,'test.history',?,'allowed',?,'203.0.113.7',?,coalesce(?,utc_timestamp(6)))""",
            admin,
            issuer,
            group,
            plant,
            target,
            mark,
            UUID.randomUUID(),
            at,
        )
        repeat(51) { audit("mundo-eduk", "eduk", "eduk/$mark/$it") }
        audit("mundo-eduk", null, "login-$mark")
        audit("grupo-demo", "birigui", "birigui/$mark")
        audit("grupo-demo", null, "login-other-$mark")

        val first = mvc.get("$path/history") { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.entries.length()") { value(50) }
            jsonPath("$.entries[0].target") { value("login-$mark") }
            jsonPath("$.entries[0].actorName") { value("Administrador") }
            jsonPath("$.entries[0].ip") { value("203.0.113.7") }
            jsonPath("$.entries[1].target") { value("eduk/$mark/50") }
        }.andReturn().response.contentAsString
        assertFalse("birigui/$mark" in first || "login-other-$mark" in first)
        // Varredura V12: o nome de quem o alvo cita pelo id vem junto, para a tela mostrar o nome.
        val (cited, name) = db.queryForMap("select id,name from account where subject=?", leader).let { it["id"].toString() to it["name"] }
        audit("mundo-eduk", "eduk", "eduk/$cited")
        mvc.get("$path/history") { with(principal(admin)) }.andExpect {
            jsonPath("$.entries[0].target") { value("eduk/$cited") }
            jsonPath("$.names['$cited']") { value(name) }
        }
        val next = com.jayway.jsonpath.JsonPath.read<Number>(first, "$.next").toLong()
        mvc.get("$path/history?before=$next") { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.entries[0].target") { value("eduk/$mark/1") }
            jsonPath("$.entries[1].target") { value("eduk/$mark/0") }
        }
        // Auditoria de UI: por quem fez e por dias da fábrica, com o mesmo cursor; a pessoa de outro grupo não traz nada.
        fun ids(subject: String) = db.queryForObject("select id from account where subject=?", UUID::class.java, subject)
        fun targets(query: String): List<String> {
            val page = mvc.get("$path/history?$query") { with(principal(admin)) }.andExpect { status { isOk() } }.andReturn()
            return com.jayway.jsonpath.JsonPath.read(page.response.contentAsString, "$.entries[*].target")
        }
        val mine = "person=${ids(admin)}"
        assertEquals("eduk/$cited", targets(mine).first())
        audit("mundo-eduk", "eduk", "eduk/$mark/9 de janeiro", "2026-01-10 02:59:59")
        audit("mundo-eduk", "eduk", "eduk/$mark/10 de janeiro", "2026-01-10 03:00:00")
        assertEquals(listOf("eduk/$mark/1", "eduk/$mark/0"), targets("$mine&before=$next").take(2))
        assertTrue(targets("person=${ids(leader)}").none { mark in it })
        assertTrue(targets("person=${UUID.randomUUID()}").isEmpty())
        assertEquals(listOf("eduk/$mark/9 de janeiro"), targets("$mine&from=2026-01-09&until=2026-01-09"))
        assertEquals(listOf("eduk/$mark/10 de janeiro"), targets("from=2026-01-10&until=2026-01-10"))
        assertEquals(listOf("eduk/$mark/10 de janeiro", "eduk/$mark/9 de janeiro"), targets("until=2026-01-10&from=0002-01-01"))
        assertTrue(targets("from=9999-12-31").isEmpty())
        for (refused in listOf("from=2026-01-10&until=2026-01-09", "from=ontem", "person=maria")) {
            mvc.get("$path/history?$refused") { with(principal(admin)) }.andExpect { status { isBadRequest() } }
        }
        mvc.get("$path/history?$mine") { with(principal(leader)) }.andExpect { status { isForbidden() } }
    }

    @Test fun managementRequiresAnAdministratorInTheSelectedPlant() {
        mvc.get(path) { with(principal(leader)) }.andExpect { status { isForbidden() } }
        mvc.get("/api/units/birigui/user-administration") { with(principal(admin)) }.andExpect { status { isForbidden() } }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.modules.length()") { value(14) }
            jsonPath("$.people") { doesNotExist() }
        }
        mvc.get("$path/people") { with(principal(leader)) }.andExpect { status { isForbidden() } }
        mvc.get("/api/units/birigui/user-administration/people") { with(principal(admin)) }.andExpect { status { isForbidden() } }
        mvc.get("$path/people") { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.items[?(@.name == 'Líder Birigui')]") { isEmpty() }
            jsonPath("$.items[?(@.name == 'Administrador' && @.administrator == true)]") { isNotEmpty() }
        }
    }

    /** Caracterização (Fase 0): pela rota, a unidade inexistente é negada antes do serviço; o serviço responde 404. */
    @Test fun aWriteToAMissingPlantIsForbiddenByTheRouteAndNotFoundInTheService() {
        mvc.post("/api/units/inexistente/user-administration/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Pintura"}"""
        }.andExpect { status { isForbidden() } }
        val error = assertThrows(DomainError.NotFound::class.java) {
            teams.createSector(actor(token(admin)), PlantId("inexistente"), SectorInput("Pintura"))
        }
        assertEquals("Unidade não encontrada", error.message)
    }

    /** Caracterização (Fase 0): o login de outra conta do mesmo emissor é recusado antes de chegar ao diretório. */
    @Test fun aLoginAlreadyUsedByAnotherAccountIsAConflict() {
        val taken = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name,directory_login) values(?,'mundo-eduk',?,?,'Dona do login','Repetido')",
            taken,
            issuer,
            taken.toString(),
        )
        mvc.post("$path/people") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"id":"${UUID.randomUUID()}","name":"Outra","login":"repetido","temporaryPassword":"temporaria-repetida"}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("Login já cadastrado.") }
        }
        verifyNoInteractions(identity)
    }

    @Test fun peopleListIsPagedSearchedAndEachPersonIsReadAlone() {
        // Nomes com o separador do cursor e acima da página de 100: o cursor leva o nome em Base64.
        val ids = (1..101).map { index ->
            val id = UUID.randomUUID()
            db.update(
                "insert into account(id,group_id,issuer,subject,name) values(?,'mundo-eduk',?,?,?)",
                id,
                "https://issuer.example",
                "paged-$index",
                "Zz~Página %03d".format(index),
            )
            db.update("insert into user_policy(account_id,plant_id,administrator) values(?,'eduk',false)", id)
            id
        }
        val first = mvc.get("$path/people?q=zz~p") { with(principal(admin)) }.andReturn().response.contentAsString
        assertEquals(100, com.jayway.jsonpath.JsonPath.read<Int>(first, "$.items.length()"))
        assertEquals(ids.first().toString(), com.jayway.jsonpath.JsonPath.read<String>(first, "$.items[0].id"))
        val next = com.jayway.jsonpath.JsonPath.read<String>(first, "$.next")
        val second = mvc.get("$path/people?q=zz~p&after={next}", next) { with(principal(admin)) }
        second.andExpect {
            status { isOk() }
            jsonPath("$.items.length()") { value(1) }
            jsonPath("$.items[0].id") { value(ids.last().toString()) }
            jsonPath("$.next") { value(null) }
        }
        // Terceiro dia, T1-08: a busca não diferencia acento ("pagina" acha "Página").
        mvc.get("$path/people?q=zz~pagina 001") { with(principal(admin)) }.andExpect {
            jsonPath("$.items.length()") { value(1) }
            jsonPath("$.items[0].id") { value(ids.first().toString()) }
        }
        mvc.get("$path/people?q=ninguem") { with(principal(admin)) }.andExpect { jsonPath("$.items") { isEmpty() } }
        mvc.get("$path/people?after=x") { with(principal(admin)) }.andExpect { status { isBadRequest() } }
        mvc.get("$path/people/${ids.first()}") { with(principal(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Zz~Página 001") }
            jsonPath("$.effective") { isArray() }
        }
        mvc.get("$path/people/${ids.first()}") { with(principal(leader)) }.andExpect { status { isForbidden() } }
        mvc.get("$path/people/${UUID.randomUUID()}") { with(principal(admin)) }.andExpect { status { isNotFound() } }
    }

    @Test fun teamInheritanceIndividualDenialPromotionRevocationAndDeletionUseCurrentRules() {
        val team = UUID.randomUUID()
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        val password = "temporaria-local-1234"
        val login = "maria.teste"
        `when`(identity.provision(issuer, id, login, "Maria", password)).thenReturn(id.toString())
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                """{"id":"$team","name":"Pintura de placas","sectorId":"pintura","rights":["board.open","board.data.people","board.data.costs"],"memberIds":[]}"""
        }.andExpect { status { is2xxSuccessful() } }
        val deny = """[{"key":"board.data.costs","decision":"deny","sectorId":"pintura"}]"""
        fun person(isAdmin: Boolean, revision: Int, rules: String = deny) =
            """{"id":"$key","login":"$login","name":"Maria","administrator":$isAdmin,"revision":$revision,"teamIds":["$team"],"rules":$rules}"""
        mvc.post("$path/people") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = person(false, 0).dropLast(1) + ""","temporaryPassword":"$password"}"""
        }.andExpect {
            status { is2xxSuccessful() }
            jsonPath("$.revision") { value(1) }
            jsonPath("$.temporaryPassword") { doesNotExist() }
        }
        val maria = token(id.toString())
        val scope = access.scope(actor(maria), Permission.BOARD_OPEN, PlantId("eduk"))
        assertTrue(scope.allows("pintura"))
        assertFalse(scope.allows("corte"))
        assertFalse(scope.unrestricted)
        assertTrue(scope.allowsField(Permission.BOARD_PEOPLE, "pintura"))
        assertFalse(scope.allowsField(Permission.BOARD_COSTS, "pintura"))
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = person(true, 1)
        }
            .andExpect { status { isOk() } }
        mvc.get(path) { with(principal(id.toString())) }.andExpect { status { isOk() } }
        // Dia na fábrica A1-20: o que a Maria fez como administradora fica no histórico com o nome dela, marcado depois da remoção.
        mvc.post("$path/sectors") {
            with(principal(id.toString()))
            contentType = APPLICATION_JSON
            content = """{"name":"Setor da Maria"}"""
        }.andExpect { status { is2xxSuccessful() } }
        mvc.delete("$path/sectors/setor-da-maria") { with(principal(id.toString())) }.andExpect { status { isNoContent() } }
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = person(false, 1)
        }
            .andExpect { status { isConflict() } }
        mvc.put("$path/people/$id") {
            with(principal(id.toString()))
            contentType = APPLICATION_JSON
            content = person(false, 2)
        }
            .andExpect { status { isOk() } }
        mvc.get(path) { with(principal(id.toString())) }.andExpect { status { isForbidden() } }
        mvc.delete("$path/teams/$team?revision=2") {
            with(principal(admin))
        }
            .andExpect { status { isNoContent() } }
        mvc.delete("$path/people/$id?revision=4") {
            with(principal(admin))
        }
            .andExpect { status { isNoContent() } }
        mvc.get("/api/me/context") { with(principal(id.toString())) }.andExpect { status { isForbidden() } }
        // A negativa grava em transação própria: dentro da leitura do contexto, ela viraria 500 ou sumiria no rollback.
        val denied = "select count(*) from access_audit where actor=? and action='context.read' and result='denied'"
        assertEquals(1, db.queryForObject(denied, Int::class.java, id.toString()))
        assertEquals(1, db.queryForObject("select count(*) from account where id=? and removed_at is not null", Int::class.java, id))
        verify(identity).disable(issuer, id.toString())
        // Auditoria P4.5: a ficha removida fica guardada, com equipe e políticas de antes da remoção.
        val archived = "select json_value(snapshot,?) from removed_record where kind=? and record_id=?"
        assertEquals("Maria", db.queryForObject(archived, String::class.java, "$.name", "account", id))
        // O login sai da ficha removida, então pode ser cadastrado de novo; o arquivo guarda o login antigo.
        assertEquals(0, db.queryForObject("select count(*) from account where id=? and directory_login is not null", Int::class.java, id))
        assertNotNull(db.queryForObject(archived, String::class.java, "$.login", "account", id))
        assertEquals("eduk", db.queryForObject(archived, String::class.java, "$.policies[0].plant", "account", id))
        assertEquals(id.toString(), db.queryForObject(archived, String::class.java, "$.members[0]", "team", team))
        // Dia na fábrica A1-20: a pessoa removida sai com "(Removido)" em Quem e no Alvo; "Alterou usuário" diz o que mudou.
        mvc.get("$path/history") { with(principal(admin)) }.andExpect {
            jsonPath("$.names['$id']") { value("Maria (Removido)") }
            jsonPath("$.entries[?(@.action=='sector.create')].actorName") { value(org.hamcrest.Matchers.hasItem("Maria (Removido)")) }
            jsonPath("$.entries[?(@.action=='account.update')].reason") {
                value(org.hamcrest.Matchers.contains("administrator=true → false", "administrator=false → true"))
            }
        }
    }

    @Test fun sectorsAreCreatedAndRemovedOnlyWhileNoTeamUsesThem(events: ApplicationEvents) {
        fun create(name: String, key: UUID = UUID.randomUUID()) = mvc.post("$path/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"$name","id":"$key"}"""
        }
        // Varredura V18: o reenvio do mesmo pedido (mesma chave) devolve o setor; outro pedido com o mesmo nome é recusado.
        val key = UUID.randomUUID()
        repeat(2) {
            create(" Acabamento Fino ", key).andExpect {
                status { isOk() }
                jsonPath("$.id") { value("acabamento-fino") }
                jsonPath("$.name") { value("Acabamento Fino") }
            }
        }
        for (same in listOf(" Acabamento Fino ", "acabamento fino", "Acabámento Fino", "PINTURA")) {
            create(same).andExpect {
                status { isConflict() }
                jsonPath("$.error") { value("Já existe um setor com esse nome.") }
            }
        }
        mvc.post("$path/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Acabamento Fino"}"""
        }.andExpect { status { isConflict() } }
        create("   ").andExpect { status { isBadRequest() } }
        mvc.post("$path/sectors") {
            with(principal(leader))
            contentType = APPLICATION_JSON
            content = """{"name":"Outro"}"""
        }.andExpect { status { isForbidden() } }
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Acabamento","sectorId":"acabamento-fino","rights":[],"memberIds":[]}"""
        }.andExpect { status { is2xxSuccessful() } }
        // Auditoria de UI: o diretório diz em que cada setor está em uso, antes de alguém tentar excluir.
        db.update("insert into user_policy(plant_id,account_id) select 'eduk',id from account where subject=?", leader)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) select 'eduk',id,?,?,'allow' from account where subject=?",
            "kanban.open",
            "acabamento-fino",
            leader,
        )
        fun usage(teams: Int, people: Int) = mvc.get(path) { with(principal(admin)) }.andExpect {
            val used = "$.sectors[?(@.id=='acabamento-fino')].usage"
            jsonPath("$used.teams") { value(teams) }
            jsonPath("$used.people") { value(people) }
            jsonPath("$used.links") { value(0) }
            jsonPath("$used.inUse") { value(teams + people > 0) }
        }
        usage(teams = 1, people = 1)
        mvc.delete("$path/sectors/acabamento-fino") { with(principal(admin)) }.andExpect { status { isConflict() } }
        db.update("delete from person_rule where plant_id='eduk' and sector_id='acabamento-fino'")
        db.update("delete from access_team where plant_id='eduk' and sector_id='acabamento-fino'")
        usage(teams = 0, people = 0)
        mvc.delete("$path/sectors/acabamento-fino") { with(principal(admin)) }.andExpect { status { isNoContent() } }
        mvc.delete("$path/sectors/acabamento-fino") { with(principal(admin)) }.andExpect { status { isNotFound() } }
        // Revalidação da V12: o setor excluído aparece no histórico pelo nome com que foi criado, não pelo código.
        mvc.get("$path/history") { with(principal(admin)) }.andExpect {
            jsonPath("$.entries[0].target") { value("eduk/acabamento-fino") }
            jsonPath("$.names['acabamento-fino']") { value("Acabamento Fino") }
        }
        // Um fato por gravação (setor criado, equipe criada, setor removido); repetições e recusas não publicam.
        assertEquals(3, events.stream(AdministrationChanged::class.java).count())
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.capabilities") { value(org.hamcrest.Matchers.hasItem("sectors.write")) }
        }
    }

    /** Setor administrativo fica fora das etapas que a Engenharia oferece no roteiro; a marca pode mudar depois. */
    @Test fun onlyProductionSectorsAreOfferedAsRouteSteps(events: ApplicationEvents) {
        fun steps() = mvc.get("/api/units/eduk/route-steps") { with(principal(admin)) }
        fun mark(id: String, step: Boolean) = mvc.put("$path/sectors/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"productionStep":$step,"revision":1}"""
        }
        val key = UUID.randomUUID()
        repeat(2) {
            mvc.post("$path/sectors") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = """{"name":"Financeiro","productionStep":false,"id":"$key"}"""
            }.andExpect { jsonPath("$.productionStep") { value(false) } }
        }
        mvc.post("$path/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Estampa"}"""
        }.andExpect { jsonPath("$.productionStep") { value(true) } }
        steps().andExpect {
            status { isOk() }
            jsonPath("$[?(@.name == 'Estampa')].id") { value("estampa") }
            jsonPath("$[?(@.name == 'Financeiro')]") { doesNotExist() }
        }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.sectors[?(@.id == 'financeiro')].productionStep") { value(false) }
        }
        repeat(2) { mark("estampa", false).andExpect { jsonPath("$.productionStep") { value(false) } } }
        mark("financeiro", true).andExpect { status { isOk() } }
        mark("inexistente", true).andExpect { status { isNotFound() } }
        mvc.put("$path/sectors/financeiro") {
            with(principal(leader))
            contentType = APPLICATION_JSON
            content = """{"productionStep":false}"""
        }.andExpect { status { isForbidden() } }
        steps().andExpect {
            jsonPath("$[?(@.name == 'Estampa')]") { doesNotExist() }
            jsonPath("$[?(@.name == 'Financeiro')].id") { value("financeiro") }
        }
        // Setor criado duas vezes, marcado duas vezes: a repetição não publica.
        assertEquals(4, events.stream(AdministrationChanged::class.java).count())
    }

    /**
     * Os parâmetros do setor chegam ao diretório e aos setores do roteiro da Engenharia. A marca de corte a laser, que a aba
     * aberta desde antes ainda manda, é aceita e ignorada (ADR 0023).
     */
    @Test fun sectorParametersReachTheRouteStepsAndTheOldCuttingMarkIsIgnored(events: ApplicationEvents) {
        fun update(body: String, who: String = admin) = mvc.put("$path/sectors/plasma") {
            with(principal(who))
            contentType = APPLICATION_JSON
            content = body
        }
        mvc.post("$path/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Plasma"}"""
        }.andExpect {
            jsonPath("$.cutting") { doesNotExist() }
            jsonPath("$.parameters") { isEmpty() }
        }
        val body = """{"cutting":true,"revision":1,"parameters":[{"kind":"time","name":" Setup "},{"kind":"number","name":"Passadas"}]}"""
        repeat(2) {
            update(body).andExpect {
                status { isOk() }
                jsonPath("$.productionStep") { value(true) }
                jsonPath("$.cutting") { doesNotExist() }
                jsonPath("$.parameters[*].name") { value(org.hamcrest.Matchers.contains("Setup", "Passadas")) }
            }
        }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.sectors[?(@.id == 'plasma')].parameters[1].kind") { value("number") }
        }
        mvc.get("/api/units/eduk/route-steps") { with(principal(admin)) }.andExpect {
            jsonPath("$[?(@.id == 'plasma')].parameters[0].kind") { value("time") }
            jsonPath("$[*].cutting") { isEmpty() }
        }
        update("""{"parameters":[{"kind":"info","name":"Cor"},{"kind":"info","name":"COR"}]}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { value("Use até 20 parâmetros no setor, com nomes diferentes de até 80 caracteres.") }
        }
        update("""{"parameters":[{"kind":"outro","name":"Cor"}]}""").andExpect { status { isBadRequest() } }
        update("""{"cutting":false}""").andExpect { status { isOk() } }
        update("""{"productionStep":false}""", leader).andExpect { status { isForbidden() } }
        assertEquals(
            "productionStep=true;parameters=Setup:time,Passadas:number",
            db.one("select reason from access_audit where action='sector.update' and target='eduk/plasma'", String::class.java),
        )
        // Setor criado e alterado uma vez: a repetição e as recusas não publicam.
        assertEquals(2, events.stream(AdministrationChanged::class.java).count())
    }

    /** Duas pessoas com o mesmo setor aberto: a segunda a salvar é avisada; repetir o que já está gravado não é conflito. */
    @Test fun theSecondEditOfTheSameSectorRevisionIsRefused() {
        fun edit(change: String) = mvc.put("$path/sectors/solda") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = "{$change}"
        }
        mvc.post("$path/sectors") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Solda"}"""
        }.andExpect { jsonPath("$.revision") { value(1) } }
        repeat(2) { edit(""""productionStep":false,"revision":1""").andExpect { jsonPath("$.revision") { value(2) } } }
        for (stale in listOf(""","revision":1""", "")) {
            edit(""""parameters":[{"kind":"info","name":"Cor"}]$stale""").andExpect {
                status { isConflict() }
                jsonPath("$.error") { value("Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.") }
            }
        }
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.sectors[?(@.id == 'solda')].revision") { value(2) }
            jsonPath("$.sectors[?(@.id == 'solda')].parameters[*]") { isEmpty() }
        }
    }

    /** Terceiro dia, Q2-07: quem só consulta a Engenharia (sem "Nomes dos responsáveis") lê os setores do roteiro. */
    @Test fun aProfileWithOnlyEngineeringOpenReadsTheRouteSteps() {
        fun person(vararg keys: String): String {
            val id = UUID.randomUUID()
            db.update(
                "insert into account(id,group_id,issuer,subject,name) values(?,'mundo-eduk',?,?,?)",
                id,
                issuer,
                id.toString(),
                "Pessoa",
            )
            db.update("insert into user_policy(plant_id,account_id) values('eduk',?)", id)
            for (key in keys) {
                db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values('eduk',?,?,'allow')", id, key)
            }
            return id.toString()
        }
        mvc.get("/api/units/eduk/route-steps") { with(principal(person("engineering.open"))) }.andExpect {
            status { isOk() }
            jsonPath("$[?(@.id == 'corte')]") { exists() }
        }
        assertEquals(0, db.one("select count(*) from access_audit where action='engineering'", Int::class.java))
        mvc.get("/api/units/eduk/route-steps") { with(principal(person("orders.open"))) }.andExpect { status { isForbidden() } }
    }

    @Test fun readyProfilesGrantWorkBySectorOrTheWholeUnitAndFollowEveryEdit() {
        fun profile(name: String) = db.one("select id from access_profile where plant_id='eduk' and name=?", UUID::class.java, name)
        mvc.get(path) { with(principal(admin)) }.andExpect {
            jsonPath("$.profiles[*].name") {
                value(org.hamcrest.Matchers.containsInAnyOrder("Administrativo", "Encarregado de produção", "Produção", "Vendas"))
            }
        }
        val team = UUID.randomUUID()
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"id":"$team","name":"Pintura","sectorId":"pintura","rights":[],"memberIds":[]}"""
        }.andExpect { status { is2xxSuccessful() } }
        fun create(name: String, profile: UUID, teams: String): UUID {
            val key = UUID.randomUUID()
            val id = personId(GroupId("mundo-eduk"), key)
            val login = name.lowercase()
            `when`(identity.provision(issuer, id, login, name, "temporaria-local-1234")).thenReturn(id.toString())
            mvc.post("$path/people") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content =
                    """{"id":"$key","login":"$login","name":"$name","teamIds":$teams,"profileId":"$profile","temporaryPassword":"temporaria-local-1234"}"""
            }.andExpect {
                status { is2xxSuccessful() }
                jsonPath("$.profileId") { value(profile.toString()) }
            }
            return id
        }
        val production = profile("Produção")
        val maria = actor(token(create("Maria", production, """["$team"]""").toString()))
        val eduk = PlantId("eduk")
        val report = access.scope(maria, Permission.BOARD_REPORT, eduk)
        assertTrue(report.allows("pintura"))
        assertFalse(report.allows("corte"))
        assertFalse(access.scope(maria, Permission.ORDERS_OPEN, eduk).allowsField(Permission.ORDERS_COSTS, "pintura"))
        assertFalse(access.availableScope(maria, Permission.ORDERS_CREATE, eduk).granted)
        assertFalse(access.availableScope(maria, Permission.COSTS_OPEN, eduk).granted)

        val seller = actor(token(create("Joana", profile("Vendas"), "[]").toString()))
        assertTrue(access.scope(seller, Permission.ORDERS_OPEN, eduk).unrestricted)
        assertTrue(access.scope(seller, Permission.SALES_WRITE, eduk).unrestricted)
        assertFalse(access.scope(seller, Permission.ORDERS_OPEN, eduk).allowsField(Permission.ORDERS_COSTS))
        assertFalse(access.availableScope(seller, Permission.ORDERS_CREATE, eduk).granted)
        assertFalse(access.availableScope(seller, Permission.COSTS_OPEN, eduk).granted)

        val clerk = actor(token(create("Carla", profile("Administrativo"), "[]").toString()))
        assertTrue(access.scope(clerk, Permission.ORDERS_CREATE, eduk).unrestricted)
        assertTrue(access.scope(clerk, Permission.COSTS_WRITE, eduk).allowsField(Permission.COSTS_MARGIN))
        mvc.get(path) { with(principal(clerk.subject)) }.andExpect { status { isForbidden() } }

        mvc.put("$path/profiles/$production") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                """{"name":"Produção","scope":"sectors","rights":["orders.open","board.open","board.report","board.data.costs"],"revision":1}"""
        }.andExpect { status { isOk() } }
        assertTrue(access.scope(maria, Permission.BOARD_OPEN, eduk).allowsField(Permission.BOARD_COSTS, "pintura"))
        mvc.post("$path/profiles") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"vendas","scope":"unit","rights":["sales.open"]}"""
        }.andExpect { status { isConflict() } }
        mvc.post("$path/profiles") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Fiscal","scope":"unit","rights":["admin.open"]}"""
        }.andExpect { status { isBadRequest() } }
        // A revisão vai na URL: um proxy pode descartar o corpo do DELETE, e o corpo sozinho não basta.
        mvc.delete("$path/profiles/$production") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"revision":2}"""
        }.andExpect { status { isBadRequest() } }
        mvc.delete("$path/profiles/$production?revision=2") {
            with(principal(admin))
        }.andExpect { status { isNoContent() } }
        assertFalse(access.availableScope(maria, Permission.BOARD_REPORT, eduk).granted)
        assertEquals(
            1,
            db.queryForObject("select count(*) from removed_record where kind='profile' and record_id=?", Int::class.java, production),
        )
        // Revalidação da V12: o perfil excluído continua com nome no histórico ("sem perfil → Produção").
        mvc.get("$path/history") { with(principal(admin)) }.andExpect {
            jsonPath("$.names['$production']") { value("Produção") }
        }

        val fiscal = UUID.randomUUID()
        fun fiscal(name: String) = """{"id":"$fiscal","name":"$name","scope":"unit","rights":["orders.open"]}"""
        repeat(2) {
            mvc.post("$path/profiles") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = fiscal("Fiscal")
            }.andExpect { status { isOk() } }
        }
        mvc.post("$path/profiles") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = fiscal("Contábil")
        }.andExpect { status { isConflict() } }
        mvc.put("$path/profiles/${UUID.randomUUID()}") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Outro","scope":"unit","rights":["orders.open"],"revision":1}"""
        }.andExpect { status { isNotFound() } }
        // Excluir perfil ou equipe inexistente é 404, não exclusão silenciosa.
        for (kind in listOf("profiles", "teams")) {
            mvc.delete("$path/$kind/${UUID.randomUUID()}?revision=1") {
                with(principal(admin))
            }.andExpect { status { isNotFound() } }
        }
        for ((revision, chosen, expected) in listOf(
            Triple(1, "\"$fiscal\"", 200),
            Triple(2, "null", 200),
            Triple(3, "\"${UUID.randomUUID()}\"", 404),
        )) {
            mvc.put("$path/people/${seller.subject}") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = """{"login":"joana","name":"Joana","teamIds":[],"profileId":$chosen,"revision":$revision}"""
            }.andExpect { status { isEqualTo(expected) } }
        }
        assertFalse(access.availableScope(seller, Permission.ORDERS_OPEN, eduk).granted)
    }

    @Test fun anOperatorCannotGiveAdministrativePrivilegesOrClaimForeignTeams() {
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        fun attempt(actor: String, person: String, expected: Int) {
            mvc.post("$path/people") {
                with(principal(actor))
                contentType = APPLICATION_JSON
                content = person
            }
                .andExpect { status { isEqualTo(expected) } }
        }
        val base = """{"id":"$key","login":"a.test","name":"A","temporaryPassword":"long-password-local","teamIds":[],"rules":[]}"""
        attempt(leader, base, 403)
        attempt(admin, base.replace("long-password-local", "curta"), 400)
        attempt(admin, base.replace("\"rules\":[]", """ "rules":[{"key":"admin.open","decision":"allow"}]"""), 400)
        attempt(admin, base.replace("\"rules\":[]", """ "rules":[{"key":"board.open","sectorId":"inexistente","decision":"allow"}]"""), 400)
        attempt(admin, base.replace("\"rules\":[]", """ "rules":[{"key":"board.open","decision":"maybe"}]"""), 400)
        // Terceiro dia, T1-01: a ação sem o Consultar do módulo no mesmo alcance não vale e é recusada.
        attempt(admin, base.replace("\"rules\":[]", """ "rules":[{"key":"orders.receive","decision":"allow"}]"""), 400)
        attempt(admin, base.replace("\"teamIds\":[]", """ "teamIds":["${UUID.randomUUID()}"]"""), 404)
        verifyNoInteractions(identity)
    }

    @Test fun changingTeamsAndPersonalOverridesTakesEffectOnTheSameToken() {
        val team = UUID.randomUUID()
        val id = UUID.fromString(leader)
        val jwt = token(leader)
        val base =
            """{"id":"$team","name":"Corte a laser","sectorId":"corte","rights":["board.open","board.data.prices"],"memberIds":["$id"]}"""
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = base
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.memberIds[0]") { value(leader) }
                // Dia na fábrica A1-19: o cartão da equipe lista os integrantes pelo nome.
                jsonPath("$.memberNames[0]") { value(db.queryForObject("select name from account where id=?", String::class.java, id)) }
            }
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = base
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.revision") { value(1) }
            }
        assertTrue(access.scope(actor(jwt), Permission.BOARD_OPEN, PlantId("eduk")).allowsField(Permission.BOARD_PRICES, "corte"))
        val rules = """[{"key":"board.open","decision":"allow"},{"key":"board.open","sectorId":"pintura","decision":"deny"},
            {"key":"board.data.prices","decision":"deny"},{"key":"board.data.prices","sectorId":"corte","decision":"allow"}]"""
        val update = """{"name":"Ana","login":"","teamIds":["$team"],"rules":$rules,"revision":1}"""
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = update
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.revision") { value(2) }
            }
        val scope = access.scope(actor(jwt), Permission.BOARD_OPEN, PlantId("eduk"))
        assertTrue(scope.allows("corte"))
        assertTrue(scope.allowsField(Permission.BOARD_PRICES, "corte"))
        assertFalse(scope.allows("pintura"))
        assertFalse(scope.allowsField(Permission.BOARD_PRICES, "pintura"))
        val changed = base.replace("\"sectorId\":\"corte\"", "\"sectorId\":\"pintura\"")
            .replace("""["$id"]""", "[]").dropLast(1) + ""","revision":1}"""
        mvc.put("$path/teams/$team") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = changed
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.memberIds") { isEmpty() }
                jsonPath("$.memberNames") { isEmpty() }
                jsonPath("$.revision") { value(2) }
            }
        // Dia na fábrica, R1-10: "Alterou equipe" diz o que mudou, o setor e os integrantes.
        val reasons = db.queryForList(
            "select reason from access_audit where action='team.update' and target=? order by id",
            String::class.java,
            "eduk/$team",
        )
        assertEquals("sector=corte → pintura;members=$id → ", reasons.last())
        mvc.get("$path/people/$id") { with(principal(admin)) }.andExpect { jsonPath("$.revision") { value(3) } }
        verifyNoInteractions(identity)
    }

    @Test fun anAdministratorCanCreateATeamlessAccountAndUpdateItsLoginAndName() {
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        val password = "temporaria-mudar-123"
        val create = """{"id":"$key","name":"Nova pessoa","login":"nova","temporaryPassword":"$password"}"""
        `when`(identity.provision(issuer, id, "nova", "Nova pessoa", password)).thenReturn(id.toString())
        repeat(2) {
            mvc.post("$path/people") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = create
            }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.revision") { value(1) }
                }
        }
        verify(identity, times(1)).provision(issuer, id, "nova", "Nova pessoa", password)
        mvc.get("/api/me/context") { with(principal(id.toString())) }.andExpect {
            jsonPath("$.units[0].managed") { value(true) }
            jsonPath("$.units[0].actions") { isEmpty() }
        }
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Pessoa editada","login":"pessoa.editada","revision":1}"""
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.login") { value("pessoa.editada") }
                jsonPath("$.name") { value("Pessoa editada") }
            }
        verify(identity).update(issuer, id.toString(), "pessoa.editada", "Pessoa editada")
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Pessoa editada","revision":2,"temporaryPassword":"$password"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.login") { value("pessoa.editada") }
        }
        verify(identity).update(issuer, id.toString(), null, null, password)
        // A administração fica só no ERP: o diretório não ganha papel nem passa a exigir segundo fator.
        for ((revision, administrator, who) in listOf(Triple(3, true, admin), Triple(4, false, id.toString()))) {
            mvc.put("$path/people/$id") {
                with(principal(who))
                contentType = APPLICATION_JSON
                content = """{"name":"Pessoa editada","revision":$revision,"administrator":$administrator}"""
            }.andExpect { status { isOk() } }
        }
    }

    @Test fun theServerChoosesTheIdSoAKeyFromAnotherGroupRevealsNothing() {
        val key = UUID.randomUUID()
        val password = "temporaria-grupo-1234"
        val eduk = personId(GroupId("mundo-eduk"), key)
        val demo = personId(GroupId("grupo-demo"), key)
        assertNotEquals(eduk, demo)
        `when`(identity.provision(issuer, eduk, "chave.eduk", "Chave", password)).thenReturn(eduk.toString())
        `when`(identity.provision(issuer, demo, "chave.demo", "Chave", password)).thenReturn(demo.toString())
        mvc.post("$path/people") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"id":"$key","name":"Chave","login":"chave.eduk","temporaryPassword":"$password"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(eduk.toString()) }
        }
        // O mesmo id da tela em outro grupo não esbarra na pessoa da Mundo Eduk: vira outra pessoa, com outro id.
        val actor = "00000000-0000-4000-8000-000000000007"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('aracatuba',?,true)", actor)
        mvc.post("/api/units/aracatuba/user-administration/people") {
            with(principal(actor))
            contentType = APPLICATION_JSON
            content = """{"id":"$key","name":"Chave","login":"chave.demo","temporaryPassword":"$password"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(demo.toString()) }
        }
    }

    @Test fun theEmailForPasswordRecoveryIsSavedChangedAndCleared() {
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        val password = "temporaria-email-123"
        `when`(identity.provision(issuer, id, "com.email", "Com e-mail", password, "pessoa@fabrica.example")).thenReturn(id.toString())
        mvc.post("$path/people") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                """{"id":"$key","name":"Com e-mail","login":"com.email","email":" pessoa@fabrica.example ","temporaryPassword":"$password"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.email") { value("pessoa@fabrica.example") }
        }
        fun edit(revision: Int, email: String?) = mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"Com e-mail","revision":$revision${email?.let { ""","email":"$it"""" }.orEmpty()}}"""
        }
        edit(1, "sem-arroba").andExpect { status { isBadRequest() } }
        edit(1, null).andExpect { jsonPath("$.email") { value("pessoa@fabrica.example") } }
        edit(2, "outra@fabrica.example").andExpect { jsonPath("$.email") { value("outra@fabrica.example") } }
        edit(3, "").andExpect { jsonPath("$.email") { value("") } }
        assertNull(db.queryForObject("select email from account where id=?", String::class.java, id))
        verify(identity).update(issuer, id.toString(), null, null, null, "outra@fabrica.example")
        verify(identity).update(issuer, id.toString(), null, null, null, "")
    }

    @Test fun anAdministratorCannotResetAnotherAdministratorsPassword() {
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        val password = "temporaria-admin-1234"
        `when`(identity.provision(issuer, id, "outra.admin", "Outra", password)).thenReturn(id.toString())
        mvc.post("$path/people") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"id":"$key","name":"Outra","login":"outra.admin","administrator":true,"temporaryPassword":"$password"}"""
        }.andExpect { status { isOk() } }
        val ownPassword = "Um administrador não redefine a senha de outro administrador."
        for ((administrator, reason) in listOf(true to ownPassword, false to ownRole)) {
            mvc.put("$path/people/$id") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = """{"name":"Outra","administrator":$administrator,"revision":1,"temporaryPassword":"nova-senha-12345"}"""
            }.andExpect {
                status { isConflict() }
                jsonPath("$.error") { value(reason) }
            }
        }
        mvc.put("$path/people/$id") {
            with(principal(id.toString()))
            contentType = APPLICATION_JSON
            content = """{"name":"Outra","administrator":true,"revision":1,"temporaryPassword":"nova-senha-12345"}"""
        }.andExpect { status { isOk() } }
        verify(identity, times(1)).update(issuer, id.toString(), null, null, "nova-senha-12345")
    }

    private val manager = "00000000-0000-4000-8000-000000000007"
    private val regional = "00000000-0000-4000-8000-000000000006"
    private val names = mapOf(manager to "Gerência de Birigui", regional to "Gerência regional", admin to "Administrador")
    private val ownRole = "Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela."
    private val lastOne = "Esta é a única pessoa administradora. Dê o acesso a outra antes."

    private fun administers(unit: String, account: String, administrator: Boolean = true) =
        db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,?)", unit, account, administrator)

    /** [actor] grava a ficha de [person] na [unit] com o papel [administrator]; o nome fica o mesmo. */
    private fun role(unit: String, actor: String, person: String, revision: Int, administrator: Boolean, extra: String = "") =
        mvc.put("/api/units/$unit/user-administration/people/$person") {
            with(principal(actor))
            contentType = APPLICATION_JSON
            content = """{"name":"${names[person]}","revision":$revision,"administrator":$administrator$extra}"""
        }

    private fun leave(unit: String, person: String, revision: Int) =
        mvc.delete("/api/units/$unit/user-administration/people/$person?revision=$revision") { with(principal(person)) }

    private fun ResultActionsDsl.refused(message: String) = andExpect {
        status { isConflict() }
        jsonPath("$.error") { value(message) }
    }

    /** Toda unidade mantém um administrador: o único não larga o papel nem exclui a própria conta. */
    @Test fun theLastAdministratorNeverLeaves() {
        administers("birigui", manager)
        role("birigui", manager, manager, 1, false).refused(lastOne)
        leave("birigui", manager, 1).refused(lastOne)
        mvc.get("/api/units/birigui/user-administration/people/$manager") { with(principal(manager)) }.andExpect {
            jsonPath("$.administrator") { value(true) }
            jsonPath("$.revision") { value(1) }
        }
        role("birigui", manager, regional, 0, true).andExpect { status { isOk() } }
        role("birigui", manager, manager, 1, false).andExpect {
            status { isOk() }
            jsonPath("$.administrator") { value(false) }
        }
        verifyNoInteractions(identity)
    }

    /** Conta quem administra de verdade: a conta legada com o papel, e não a removida nem a que a ficha já tirou dele. */
    @Test fun onlyWhoStillAdministersThePlantCounts() {
        val others = db.queryForList(
            "select account_id from assignment where group_id='mundo-eduk' and role_id='admin' and account_id<>?",
            String::class.java,
            admin,
        ).filterNotNull()
        val (removed, demoted) = others
        db.update("update account set active=false where id=?", removed)
        leave("eduk", admin, 0).andExpect { status { isNoContent() } }
        db.update("update account set active=true,removed_at=null where id=?", admin)
        administers("eduk", demoted, false)
        leave("eduk", admin, 0).refused(lastOne)
    }

    /** A conta sai de todas as unidades: basta uma ficar sem administrador para a exclusão ser recusada. */
    @Test fun everyPlantKeepsAnAdministrator() {
        for (unit in listOf("birigui", "aracatuba")) administers(unit, manager)
        administers("birigui", regional)
        leave("birigui", manager, 1).refused(lastOne)
        administers("aracatuba", regional)
        leave("birigui", manager, 1).andExpect { status { isNoContent() } }
    }

    @Test fun onlyTheHolderDropsTheAdministratorRole() {
        for (person in listOf(manager, regional)) administers("birigui", person)
        role("birigui", manager, regional, 1, false).refused(ownRole)
        mvc.get("/api/units/birigui/user-administration/people/$regional") { with(principal(manager)) }.andExpect {
            jsonPath("$.administrator") { value(true) }
            jsonPath("$.revision") { value(1) }
        }
        role("birigui", regional, regional, 1, false).andExpect { status { isOk() } }
    }

    /** Vale para quem é administrador em qualquer unidade, como a senha. */
    @Test fun onlyTheHolderChangesAnAdministratorsEmail() {
        for (unit in listOf("birigui", "aracatuba")) administers(unit, manager)
        administers("aracatuba", regional)
        val email = ""","email":"regional@fabrica.example""""
        role("birigui", manager, regional, 1, false, email).refused("Um administrador não altera o e-mail de outro administrador.")
        assertNull(db.queryForObject("select email from account where id=?", String::class.java, regional))
        verifyNoInteractions(identity)
        administers("birigui", regional)
        role("birigui", regional, regional, 1, true, email).andExpect {
            status { isOk() }
            jsonPath("$.email") { value("regional@fabrica.example") }
        }
    }

    /** A contagem que segura o último administrador vale o mesmo que a autoridade de cada conta. */
    @Test fun theAdministratorCountAgreesWithEachAccountsAuthority() {
        fun account(active: Boolean = true) = UUID.randomUUID().also {
            db.update(
                "insert into account(id,group_id,issuer,subject,name,active) values(?,'grupo-demo',?,?,'Conta',?)",
                it,
                issuer,
                it.toString(),
                active,
            )
        }
        fun legacy(id: UUID, unit: String?, sector: String? = null) = db.update(
            "insert into assignment(group_id,account_id,role_id,plant_id,sector_id) values('grupo-demo',?,'admin',?,?)",
            id,
            unit,
            sector,
        )
        db.update("insert into sector(plant_id,id,name) values('birigui','conferida','Conferida')")
        val managed = account().also { administers("birigui", it.toString()) }
        val demoted = account().also {
            legacy(it, null)
            administers("birigui", it.toString(), false)
        }
        val wholeGroup = account().also { legacy(it, null) }
        val oneUnit = account().also { legacy(it, "birigui") }
        val oneSector = account().also { legacy(it, "birigui", "conferida") }
        val inactive = account(active = false).also { legacy(it, null) }
        val cases = listOf(managed, demoted, wholeGroup, oneUnit, oneSector, inactive)
        val plants = listOf(PlantId("birigui"), PlantId("aracatuba"))

        val counted = policies.administrators(plants)

        for (id in cases) {
            val authorities = policies.authorities(id, plants)
            for (plant in plants) {
                val administrator = authorities[plant]?.administrator == true
                assertEquals(administrator, id in counted[plant].orEmpty(), "caso ${cases.indexOf(id)} em ${plant.value}")
            }
        }
        assertEquals(listOf(managed, wholeGroup, oneUnit), cases.filter { it in counted[plants.first()].orEmpty() })
    }

    @Test fun legacyAccountCanBeRenamedAndItsPasswordResetWithoutEnteringItsLogin() {
        val target = "$path/people/$leader"
        fun edit(revision: Int, name: String, password: String? = null) = mvc.put(target) {
            with(principal(admin))
            contentType = APPLICATION_JSON
            val credential = password?.let { ""","temporaryPassword":"$it"""" }.orEmpty()
            content = """{"name":"$name","login":"","revision":$revision$credential}"""
        }
        edit(0, "Ana Silva").andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Ana Silva") }
            jsonPath("$.login") { value("") }
            jsonPath("$.revision") { value(1) }
        }
        assertNull(db.queryForObject("select directory_login from account where id=?", String::class.java, leader))
        for (invalid in listOf("", "x".repeat(11), "x".repeat(129))) {
            edit(1, "Ana Silva", invalid).andExpect { status { isBadRequest() } }
        }
        verify(identity).update(issuer, leader, null, "Ana Silva")
        val password = "a".repeat(12)
        edit(1, "Ana Silva", password).andExpect {
            status { isOk() }
            jsonPath("$.revision") { value(2) }
            jsonPath("$.temporaryPassword") { doesNotExist() }
        }
        edit(1, "Ana Silva", password).andExpect { status { isConflict() } }
        val longPassword = "z".repeat(128)
        edit(2, "Ana Santos", longPassword).andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Ana Santos") }
            jsonPath("$.revision") { value(3) }
        }
        verify(identity).update(issuer, leader, null, null, password)
        verify(identity).update(issuer, leader, null, "Ana Santos", longPassword)
        verifyNoMoreInteractions(identity)
        val audit = db.queryForList(
            "select reason from access_audit where actor=? and target=? and action='account.password.reset'",
            String::class.java,
            admin,
            "eduk/$leader",
        ).filterNotNull()
        assertEquals(2, audit.size)
        assertTrue(audit.none { it.contains(password) || it.contains(longPassword) })
    }

    @Test fun staleDirectoryRequestsCannotOverwriteOrRecreateRecords() {
        val key = UUID.randomUUID()
        val id = personId(GroupId("mundo-eduk"), key)
        val team = UUID.randomUUID()
        val other = UUID.randomUUID()
        val pass = "temporaria-segura-local"
        `when`(identity.provision(issuer, id, "novo", "Novo", pass)).thenReturn(id.toString())
        fun make(body: String, status: Int) {
            mvc.post("$path/people") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = body
            }
                .andExpect { this.status { isEqualTo(status) } }
        }
        fun makeTeam(body: String, status: Int) {
            mvc.post("$path/teams") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = body
            }
                .andExpect { this.status { isEqualTo(status) } }
        }
        val teamBody = """{"id":"$team","sectorId":"corte","name":"Equipe","rights":[]}"""
        makeTeam(teamBody, 200)
        val person = """{"id":"$key","name":"Novo","login":"novo","temporaryPassword":"$pass"}"""
        make(person, 200)
        for (suffix in listOf(
            ""","teamIds":["$team"]""",
            ""","administrator":true""",
            ""","rules":[{"key":"board.open","decision":"allow"}]""",
        )) {
            make(person.dropLast(1) + suffix + "}", 409)
        }
        make(person.replace("Novo", "Outro"), 409)
        make(person.replace("\"novo\"", "\"outro\""), 409)
        make(person.replace(key.toString(), other.toString()), 409)
        make(person.replace(key.toString(), "00000000-0000-4000-8000-000000000005"), 409)
        for (login in listOf("", "a b", "x".repeat(129))) make(person.replace("\"novo\"", "\"$login\""), 400)
        make(person.replace("Novo", ""), 400)
        make(person.replace("Novo", "a".repeat(129)), 400)
        make(person.replace(""","temporaryPassword":"$pass"""", ""), 400)
        val allow = """{"key":"board.open","decision":"allow"}"""
        make(person.dropLast(1) + ""","rules":[$allow,$allow]}""", 400)
        make(person.dropLast(1) + ""","rules":[{"key":"missing.open","decision":"allow"}]}""", 400)
        make(person.dropLast(1) + ""","rules":[{"key":"board.open","decision":"typo"}]}""", 400)
        for (suffix in listOf(""","rights":["board.open"]""", ""","memberIds":["$id"]""")) {
            makeTeam(teamBody.dropLast(1) + suffix + "}", 409)
        }
        makeTeam(teamBody.replace("Equipe", "Outro"), 409)
        makeTeam(teamBody.replace("corte", "pintura"), 409)
        makeTeam(teamBody.replace("corte", "unknown"), 400)
        makeTeam(teamBody.replace("Equipe", ""), 400)
        makeTeam(teamBody.replace("Equipe", "a".repeat(129)), 400)
        mvc.put("$path/teams/$other") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamBody
        }
            .andExpect { status { isNotFound() } }
        mvc.put("$path/people/$other") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = person
        }
            .andExpect { status { isNotFound() } }
        val noPassword = person.replace(""","temporaryPassword":"$pass"""", "").dropLast(1)
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                """{"name":"Novo","login":"","revision":1}"""
        }
            .andExpect { status { isBadRequest() } }
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                noPassword + ""","teamIds":["$team"],"revision":1}"""
        }
            .andExpect { status { isOk() } }
        mvc.put("$path/people/$id") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = noPassword + ""","revision":2}"""
        }
            .andExpect {
                status { isOk() }
                jsonPath("$.teamIds") { isEmpty() }
            }
        make(person, 409)
        makeTeam(teamBody, 409)
        verify(identity, times(1)).provision(issuer, id, "novo", "Novo", pass)
    }

    @Test fun stalePasswordResetFromAnotherLegacyPlantRequiresReloadingThePerson() {
        val actor = "00000000-0000-4000-8000-000000000007"
        val regional = "00000000-0000-4000-8000-000000000006"
        for (unit in listOf("birigui", "aracatuba")) {
            db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,true)", unit, actor)
        }
        fun reset(plant: String, revision: Int, password: String) = mvc.put("/api/units/$plant/user-administration/people/$regional") {
            with(principal(actor))
            contentType = APPLICATION_JSON
            content = """{"name":"Gerência regional","revision":$revision,"temporaryPassword":"$password"}"""
        }
        val first = "primeira-temporaria"
        val next = "segunda-temporaria"
        reset("birigui", 0, first).andExpect {
            status { isOk() }
            jsonPath("$.revision") { value(1) }
        }
        reset("aracatuba", 0, next).andExpect { status { isConflict() } }
        reset("aracatuba", 1, next).andExpect {
            status { isOk() }
            jsonPath("$.revision") { value(2) }
        }
        reset("birigui", 1, first).andExpect { status { isConflict() } }
        verify(identity).update(issuer, regional, null, null, first)
        verify(identity).update(issuer, regional, null, null, next)
        verifyNoMoreInteractions(identity)
    }

    @Test fun firstTeamMembershipContinuesTheRevisionOfASharedLegacyAccount() {
        val actor = "00000000-0000-4000-8000-000000000007"
        val regional = "00000000-0000-4000-8000-000000000006"
        val administration = "/api/units/aracatuba/user-administration"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('aracatuba',?,true)", actor)
        db.update("insert into user_policy(plant_id,account_id) values('birigui',?)", regional)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values('grupo-demo',?,'admin','aracatuba')", regional)
        db.update("update account set directory_login='regional' where id=?", regional)
        mvc.post("$administration/people") {
            with(principal(actor))
            contentType = APPLICATION_JSON
            content =
                """{"id":"$regional","login":"regional","name":"Gerência regional","administrator":true,"temporaryPassword":"senha-de-entrada"}"""
        }.andExpect { status { isConflict() } }
        mvc.post("$administration/teams") {
            with(principal(actor))
            contentType = APPLICATION_JSON
            content = """{"name":"Equipe regional","sectorId":"corte","memberIds":["$regional"]}"""
        }.andExpect { status { isOk() } }
        mvc.get("$administration/people") { with(principal(actor)) }.andExpect {
            jsonPath("$.items[?(@.id == '$regional' && @.administrator == true)]") { isNotEmpty() }
        }
        mvc.get("$administration/people/$regional") { with(principal(actor)) }.andExpect {
            jsonPath("$.administrator") { value(true) }
            jsonPath("$.revision") { value(2) }
        }
        verifyNoInteractions(identity)
    }

    /** Volta ao 10/10, 3.4: a equipe lê as fichas dos integrantes em lote, e quem vem do legado entra com as regras que tinha. */
    @Test fun aTeamReadsItsMembersInABatchAndLegacyMembersKeepTheirRules() {
        val members = (1..3).map { index ->
            UUID.randomUUID().also { id ->
                db.update(
                    "insert into account(id,group_id,issuer,subject,name) values(?,'mundo-eduk',?,?,?)",
                    id,
                    "https://issuer.example",
                    "lote-$id",
                    "Integrante $index",
                )
                db.update(
                    "insert into assignment(group_id,account_id,role_id,plant_id,sector_id) values('mundo-eduk',?,'leader','eduk','corte')",
                    id,
                )
            }
        }
        fun rules(id: UUID) = com.jayway.jsonpath.JsonPath.read<List<Any>>(
            mvc.get("$path/people/$id") { with(principal(admin)) }.andReturn().response.contentAsString,
            "$.rules",
        )
        val legacy = members.associateWith(::rules)
        val team = UUID.randomUUID()
        fun create(ids: List<UUID>) = mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content =
                """{"id":"$team","name":"Lote $team","sectorId":"corte","rights":[],"memberIds":[${ids.joinToString(",") { "\"$it\"" }}]}"""
        }
        create(members + UUID.randomUUID()).andExpect { status { isNotFound() } }
        assertEquals(0, db.queryForObject("select count(*) from access_team where id=?", Int::class.java, team))
        create(members).andExpect { status { isOk() } }
        assertTrue(legacy.values.all { it.isNotEmpty() })
        // A ficha gerenciada lista as regras pela chave; a legada, pela ordem do catálogo.
        assertEquals(legacy.mapValues { it.value.toSet() }, members.associateWith { rules(it).toSet() })
        assertEquals(
            3,
            db.queryForObject(
                "select count(*) from user_policy where plant_id='eduk' and account_id in (?,?,?)",
                Int::class.java,
                *members.toTypedArray(),
            ),
        )
    }

    /** Volta ao 10/10, 3.5: a tela lê as equipes com direitos e integrantes em três consultas, não em três por equipe. */
    @Test fun theDirectoryReadsEveryTeamWithItsRightsAndMembersAtOnce() {
        val ids = (1..3).map { UUID.randomUUID() }
        ids.forEachIndexed { index, id ->
            mvc.post("$path/teams") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content =
                    """{"id":"$id","name":"Zz tela $index","sectorId":"corte","rights":["board.open","board.data.people"],"memberIds":["$leader"]}"""
            }.andExpect { status { isOk() } }
        }
        val body = mvc.get(path) { with(principal(admin)) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        val listed = com.jayway.jsonpath.JsonPath.read<List<Map<String, Any>>>(body, "$.teams[?(@.name =~ /Zz tela.*/)]")
        assertEquals(ids.map(UUID::toString), listed.map { it["id"] })
        assertEquals(listOf("board.data.people", "board.open"), listed[1]["rights"])
        assertEquals(listOf(leader), listed[2]["memberIds"])
        assertEquals(1, listed[2]["revision"])
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    fun directoryRejectionRollsBackTheIdentityPolicyAndPasswordAudit() {
        val password = "recusada-pelo-diretorio"
        val name = "Nome recusado"
        val rejection = DomainError.Invalid("Cadastro recusado pelo diretório")
        doThrow(rejection).`when`(identity).update(issuer, leader, null, name, password)
        fun auditCount() = db.queryForObject(
            "select count(*) from access_audit where target=? and result='allowed'",
            Int::class.java,
            "eduk/$leader",
        )
        val initialAuditCount = auditCount()
        mvc.put("$path/people/$leader") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"name":"$name","administrator":true,"revision":0,"temporaryPassword":"$password"}"""
        }.andExpect { status { isBadRequest() } }
        assertEquals("Ana", db.queryForObject("select name from account where id=?", String::class.java, leader))
        assertEquals(0, db.queryForObject("select count(*) from user_policy where account_id=?", Int::class.java, leader))
        assertEquals(initialAuditCount, auditCount())
    }

    @Test fun changingOrRemovingASharedLoginRequiresAuthorityInAllItsPlants() {
        val actor = "00000000-0000-4000-8000-000000000007"
        val regional = "00000000-0000-4000-8000-000000000006"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('birigui',?,true)", actor)
        val target = "/api/units/birigui/user-administration/people/$regional"
        fun edit(login: String, name: String, expected: Int, password: String? = null) {
            mvc.put(target) {
                with(principal(actor))
                contentType = APPLICATION_JSON
                val credential = password?.let { ""","temporaryPassword":"$it"""" }.orEmpty()
                content = """{"login":"$login","name":"$name","revision":0$credential}"""
            }
                .andExpect { status { isEqualTo(expected) } }
        }
        edit("", "Nome novo", 403)
        edit("", "Gerência regional", 403, "temporaria-local-1234")
        edit("login.novo", "Nome novo", 403)
        mvc.delete("$target?revision=0") {
            with(principal(actor))
        }
            .andExpect { status { isForbidden() } }
        edit("", "Gerência regional", 200)
        verifyNoInteractions(identity)
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/user-administration/teams/{id}")
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    fun competingSavesOfATeamHaveOneWinnerAndOneStaleRevision() {
        val team = UUID.randomUUID()
        val target = "$path/teams/$team"
        val start = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val shift = """{"days":[1],"start":"07:00","end":"17:00","breakMinutes":90,"breakStart":"11:30"}"""
        fun form(name: String, stations: Int) = """{"id":"$team","name":"$name","sectorId":"corte","rights":[],"revision":1,
            "schedule":{"since":"2026-12-07","stations":$stations,"shifts":[$shift]}}"""
        try {
            mvc.post("$path/teams") {
                with(principal(admin))
                contentType = APPLICATION_JSON
                content = form("Concorrência $team", 1)
            }
                .andExpect { status { isOk() } }
            val saves = listOf("A" to 2, "B" to 3).map { (suffix, stations) ->
                pool.submit<Int> {
                    start.await()
                    mvc.put(target) {
                        with(principal(admin))
                        contentType = APPLICATION_JSON
                        content = form("$team-$suffix", stations)
                    }
                        .andReturn().response.status
                }
            }
            start.countDown()
            assertEquals(listOf(200, 409), saves.map { it.get(12, java.util.concurrent.TimeUnit.SECONDS) }.sorted())
            assertEquals(2, db.queryForObject("select revision from access_team where id=?", Int::class.java, team))
            // O horário que fica é um só, o de quem ganhou.
            val winner = if (db.queryForObject("select name from access_team where id=?", String::class.java, team) == "$team-A") 2 else 3
            assertEquals(listOf(winner), db.queryForList("select stations from team_schedule where team_id=?", Int::class.java, team))
        } finally {
            pool.shutdownNow()
            db.update("delete from team_schedule where team_id=?", team)
            db.update("delete from access_team where id=?", team)
            db.rewritingLedger("access_audit") { db.update("delete from access_audit where target=?", "eduk/$team") }
        }
    }

    private fun teamForm(id: UUID, name: String, revision: Int? = null) =
        """{"id":"$id","name":"$name","sectorId":"corte","rights":[]${revision?.let { ""","revision":$it""" }.orEmpty()}}"""

    /** Volta ao 10/10, 2.1: o nome repetido no setor é recusado, na criação e na edição, em vez de estourar a chave. */
    @Test fun aTeamNameRepeatedInTheSectorIsAConflict() {
        val (first, second) = UUID.randomUUID() to UUID.randomUUID()
        val name = "Repetida $first"
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(first, name)
        }.andExpect { status { isOk() } }
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(second, name)
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("Já existe uma equipe com esse nome nesse setor.") }
        }
        // Varredura V18: caixa, acento e espaço nas pontas não fazem outro nome.
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(second, " repetída ${first.toString().uppercase()} ")
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("Já existe uma equipe com esse nome nesse setor.") }
        }
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(second, "Outra $first")
        }.andExpect { status { isOk() } }
        mvc.put("$path/teams/$second") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(second, name, revision = 1)
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("Já existe uma equipe com esse nome nesse setor.") }
        }
        // Salvar a própria equipe com o próprio nome não conflita com ela mesma.
        mvc.put("$path/teams/$first") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(first, name, revision = 1)
        }.andExpect { status { isOk() } }
    }

    /** Volta ao 10/10, 2.2: o id que já existe em outra fábrica tem a resposta da ficha alterada, sem dizer onde. */
    @Test fun anIdTakenInAnotherPlantIsAStaleRecordThatDoesNotSayWhere() {
        val (team, profile) = UUID.randomUUID() to UUID.randomUUID()
        db.update("insert into sector(plant_id,id,name) values('birigui',?,?)", "alheio-$team", "Alheio $team")
        db.update("insert into access_team(id,plant_id,sector_id,name) values(?,'birigui',?,?)", team, "alheio-$team", "Alheia")
        db.update("insert into access_profile(id,plant_id,name,scope) values(?,'birigui',?,'unit')", profile, "Alheio $profile")
        mvc.post("$path/teams") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = teamForm(team, "Alheia")
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("O cadastro foi alterado. Atualize a ficha.") }
        }
        mvc.post("$path/profiles") {
            with(principal(admin))
            contentType = APPLICATION_JSON
            content = """{"id":"$profile","name":"Alheio $profile","scope":"unit","rights":["orders.open"]}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("O cadastro foi alterado. Atualize a ficha.") }
        }
        assertEquals(0, db.one("select count(*) from access_team where plant_id='eduk' and id=?", Int::class.java, team))
    }

    @Test
    @Tag("concurrency")
    @Races("POST /api/units/{plant}/user-administration/teams")
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    fun competingCreationsOfOneTeamNameHaveOneWinnerAndOneConflict() {
        val ids = listOf(UUID.randomUUID(), UUID.randomUUID())
        val name = "Disputada ${ids[0]}"
        val start = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val saves = ids.map { id ->
                pool.submit<Int> {
                    start.await()
                    mvc.post("$path/teams") {
                        with(principal(admin))
                        contentType = APPLICATION_JSON
                        content = teamForm(id, name)
                    }.andReturn().response.status
                }
            }
            start.countDown()
            assertEquals(listOf(200, 409), saves.map { it.get(12, java.util.concurrent.TimeUnit.SECONDS) }.sorted())
            assertEquals(1, db.one("select count(*) from access_team where plant_id='eduk' and name=?", Int::class.java, name))
        } finally {
            pool.shutdownNow()
            db.update("delete from access_team where name=?", name)
            db.rewritingLedger("access_audit") {
                ids.forEach { db.update("delete from access_audit where target=?", "eduk/$it") }
            }
        }
    }
}
