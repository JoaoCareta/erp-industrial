package erp

import erp.access.api.AdministrationChanged
import erp.dashboard.adapters.web.FactoryChanges
import erp.dashboard.adapters.web.FactoryRevision
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
class DashboardChangesTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val signals: FactoryChanges,
    val transactions: TransactionTemplate,
    val events: ApplicationEventPublisher,
) {
    /** Caracterização (Fase 0): o catálogo acorda todas as fábricas do grupo, e a administração só a sua, depois do commit. */
    @Test fun catalogChangesWakeEveryFactoryOfTheGroupAndAdministrationChangesOnlyItsPlant() {
        val group = UUID.randomUUID().toString()
        val outsider = UUID.randomUUID().toString()
        val plants = listOf("first-$group", "second-$group")
        val foreign = "foreign-$outsider"
        db.createGroup(group)
        db.createGroup(outsider)
        for (p in plants) db.update("insert into plant(id,group_id,name) values(?,?,?)", p, group, p)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", foreign, outsider, foreign)
        val someone = Actor(System.getenv("OIDC_ISSUER"), "someone")
        fun revision(plant: String) = (signals.listen(PlantId(plant), null, someone).result as FactoryRevision).revision
        fun revisions() = (plants + foreign).associateWith(::revision)
        val before = revisions()
        transactions.executeWithoutResult {
            events.publishEvent(CatalogChanged(GroupId(group)))
            assertEquals(before, revisions())
        }
        val catalog = revisions()
        for (p in plants) assertNotEquals(before[p], catalog[p])
        assertEquals(before[foreign], catalog[foreign])
        transactions.executeWithoutResult { events.publishEvent(AdministrationChanged(PlantId(plants[0]))) }
        val administration = revisions()
        assertNotEquals(catalog[plants[0]], administration[plants[0]])
        assertEquals(catalog - plants[0], administration - plants[0])
    }

    @Test fun changesWakeOnlyTheFactoryAfterCommittedWrites() {
        val group = UUID.randomUUID().toString()
        val plant = "factory-$group"
        val other = "other-$group"
        val account = UUID.randomUUID()
        val product = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        db.createGroup(group)
        for (p in listOf(plant, other)) db.update("insert into plant(id,group_id,name) values(?,?,?)", p, group, p)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            issuer,
            account.toString(),
            "Gestão",
        )
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,'admin',?)", group, account, plant)
        db.update("insert into item(id,group_id,kind,code,name,dimension,active) values(?,?,'product','P','Kit','',true)", product, group)
        val token = jwt().jwt { it.subject(account.toString()).issuer(issuer) }
        val base = "/api/units/$plant"
        val endpoint = "$base/dashboard/changes"
        val initial = mvc.get(endpoint) { with(token) }.andExpect { request { asyncStarted() } }.andReturn()
        val first = json.readTree(mvc.perform(asyncDispatch(initial)).andReturn().response.contentAsString)["revision"].stringValue()
        mvc.get(endpoint.replace(plant, other)) { with(token) }.andExpect { status { isForbidden() } }
        mvc.get(endpoint).andExpect {
            status { isUnauthorized() }
            header { string("WWW-Authenticate", "Bearer") }
        }
        mvc.get(endpoint) { header("Authorization", "Bearer token-invalido") }.andExpect {
            status { isUnauthorized() }
            header { string("WWW-Authenticate", "Bearer") }
        }
        val pending = mvc.get("$endpoint?after=$first") { with(token) }.andExpect { request { asyncStarted() } }.andReturn()
        val someone = Actor(issuer, "someone")
        fun revision(p: String) = (signals.listen(PlantId(p), null, someone).result as FactoryRevision).revision
        val otherPending = signals.listen(PlantId(other), revision(other), someone)
        fun receive(q: Int) = mvc.put("$base/sales/products/$product/opening/${UUID.randomUUID()}") {
            with(token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"quantity":$q}"""
        }
        mvc.get("$base/sales/products") { with(token) }.andExpect { status { isOk() } }
        receive(-1).andExpect { status { isBadRequest() } }
        transactions.executeWithoutResult { tx ->
            receive(10).andExpect { status { isOk() } }
            assertEquals(first, revision(plant).toString())
            tx.setRollbackOnly()
        }
        assertEquals(first, revision(plant).toString())
        transactions.executeWithoutResult {
            receive(12).andExpect { status { isOk() } }
            assertEquals(first, revision(plant).toString())
        }
        val reply = json.readTree(mvc.perform(asyncDispatch(pending)).andReturn().response.contentAsString)
        assertEquals(setOf("revision"), reply.propertyNames().toSet())
        assertNotEquals(first, reply["revision"].stringValue())
        assertFalse(otherPending.hasResult())
        val missed = mvc.get("$endpoint?after=$first") { with(token) }.andReturn()
        assertEquals(reply, json.readTree(mvc.perform(asyncDispatch(missed)).andReturn().response.contentAsString))
    }
}
