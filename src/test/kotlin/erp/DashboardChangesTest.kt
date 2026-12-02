package erp

import erp.dashboard.adapters.web.FactoryChanges
import erp.dashboard.adapters.web.FactoryRevision
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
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
) {
    @Test fun changesWakeOnlyTheFactoryAfterCommittedWrites() {
        val group = UUID.randomUUID().toString()
        val plant = "factory-$group"
        val other = "other-$group"
        val account = UUID.randomUUID()
        val product = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        db.update("insert into business_group values(?,?)", group, group)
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
        mvc.get(endpoint).andExpect { status { isUnauthorized() } }
        val pending = mvc.get("$endpoint?after=$first") { with(token) }.andExpect { request { asyncStarted() } }.andReturn()
        fun revision(p: String) = (signals.listen(PlantId(p), null).result as FactoryRevision).revision
        val otherPending = signals.listen(PlantId(other), revision(other))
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
