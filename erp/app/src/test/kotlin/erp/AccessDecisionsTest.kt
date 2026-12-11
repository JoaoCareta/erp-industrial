package erp

import erp.access.api.Permission
import erp.access.api.UnitModule
import erp.access.application.AuthorizationService
import erp.access.application.WorkContextQuery
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
class AccessDecisionsTest @Autowired constructor(
    private val access: AuthorizationService,
    private val contexts: WorkContextQuery,
    private val db: JdbcTemplate,
) {
    private val plant = "eduk"
    private val unit = PlantId(plant)
    private val member = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val admin = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private fun token(id: UUID) = Actor(System.getenv("OIDC_ISSUER"), id.toString())
    private fun denied(status: Int = 403, call: () -> Unit) {
        val error = assertThrows<DomainError> { call() }
        assertEquals(
            status,
            if (error is DomainError.NotFound) {
                404
            } else if (error is DomainError.Forbidden) {
                403
            } else {
                0
            },
        )
    }
    private fun grant(key: String, sector: String? = null) {
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,'allow')",
            plant,
            member,
            key,
            sector,
        )
    }

    @Test fun aggregateAndRecordReadsRequireDifferentScopeAndSensitiveFields() {
        val actor = token(member)
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        grant("stock.open", "corte")
        grant("board.open", "corte")
        denied { access.unitScope(actor, Permission.STOCK_OPEN, unit) }
        denied { access.require(actor, Permission.STOCK_OPEN, unit, "pintura") }
        denied { access.require(actor, Permission.STOCK_OPEN, unit) }
        assertEquals(GroupId("mundo-eduk"), access.require(actor, Permission.STOCK_OPEN, unit, "corte").group)
        assertEquals("Ana", access.require(actor, Permission.BOARD_OPEN, unit, "corte").actorName)
        assertEquals(setOf("corte"), access.scopeForPerson(unit, member, Permission.BOARD_OPEN).sectors)
        assertTrue(access.availableScope(actor, Permission.BOARD_REPORT, unit).sectors.isEmpty())
        denied { access.requireWholeRecords(actor, unit, UnitModule.STOCK) }
        denied { access.requireWholeRecords(actor, unit, null) }
        denied { access.requireWholeRecords(actor, unit, UnitModule.ADMINISTRATION) }
        grant("stock.open")
        grant("stock.data.costs")
        assertTrue(access.unitScope(actor, Permission.STOCK_OPEN, unit).unrestricted)
        denied { access.requireWholeRecords(actor, unit, UnitModule.STOCK) }
        grant("stock.data.people")
        access.requireWholeRecords(actor, unit, UnitModule.STOCK)
        db.update("update user_policy set administrator=true where account_id=? and plant_id=?", member, plant)
        access.requireWholeRecords(actor, unit, UnitModule.STOCK)
        access.requireWholeRecords(actor, unit, UnitModule.ADMINISTRATION)
        assertEquals(GroupId("mundo-eduk"), access.requireAdmin(actor, unit))
    }

    @Test fun anOrphanOrForeignIdentityCannotProbeTheDirectory() {
        val id = UUID.randomUUID()
        val token = token(id)
        denied { access.scope(token, Permission.BOARD_OPEN, unit) }
        denied(404) { access.scopeForPerson(unit, id, Permission.BOARD_OPEN) }
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,'mundo-eduk',?,?,'Sem unidade')",
            id,
            System.getenv("OIDC_ISSUER"),
            id.toString(),
        )
        denied { access.availableScope(token, Permission.TEAM_OPEN, unit) }
        denied { access.availableScope(token, Permission.TEAM_OPEN, PlantId("birigui")) }
        assertTrue(access.availableScope(token(admin), Permission.BOARD_OPEN, unit).unrestricted)
        denied { access.scope(token(member), Permission.COSTS_OPEN, unit) }
        access.requireWholeRecords(token(member), unit, UnitModule.PLANNING)
    }

    @Test fun unitWriteFlagsFollowTheSameActionsAndFieldsAsTheServer() {
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        fun actions() = contexts.context(token(member)).units.single().actions.toSet()
        for (key in listOf(
            "sales.open", "sales.write", "sales.data.prices", "sales.data.margin", "sales.data.people",
            "costs.open", "costs.data.costs", "costs.data.prices", "costs.data.margin",
            "dashboard.open", "orders.open", "orders.data.costs",
        )) {
            grant(key)
        }
        grant("dashboard.data.management", "corte")
        assertTrue("sales.write.unit" in actions())
        assertFalse("sales.stock.unit" in actions())
        assertFalse("costs.write.unit" in actions())
        assertFalse("costs.simulate.unit" in actions())
        assertTrue("orders.data.costs" in actions())
        assertTrue("dashboard.management" in actions())
        assertFalse("dashboard.data.management" in actions())
        grant("stock.open")
        grant("stock.write")
        grant("costs.simulate")
        assertTrue("sales.stock.unit" in actions())
        assertTrue("costs.simulate.unit" in actions())
        assertFalse("stock.write.unit" in actions())
        db.update("update user_policy set administrator=true where plant_id=? and account_id=?", plant, member)
        assertTrue(
            actions().containsAll(
                listOf(
                    "admin.open",
                    "sales.stock.unit",
                    "stock.write.unit",
                    "costs.write.unit",
                    "costs.simulate.unit",
                    "dashboard.data.management",
                ),
            ),
        )
    }

    @Test fun contextRevisionTracksSectorFieldsAndInheritedChangesWithTheSameToken() {
        val jwt = token(member)
        fun revision() = contexts.context(jwt).units.single().accessRevision
        val legacy = revision()
        assertTrue(legacy.matches(Regex("[0-9a-f]{64}")))
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, member)
        val managed = revision()
        assertNotEquals(legacy, managed)
        grant("board.open", "corte")
        val initial = revision()
        assertEquals(initial, revision())
        grant("board.data.costs", "corte")
        val financial = revision()
        assertNotEquals(initial, financial)
        db.update("delete from person_rule where account_id=? and permission_key='board.data.costs'", member)
        assertNotEquals(financial, revision())
        val team = UUID.randomUUID()
        db.update("insert into access_team(id,plant_id,sector_id,name) values(?,?,'corte','Equipe de ensaio')", team, plant)
        db.update("insert into access_team_member(plant_id,team_id,account_id) values(?,?,?)", plant, team, member)
        val joined = revision()
        assertNotEquals(initial, joined)
        db.update("insert into access_team_right(team_id,permission_key) values(?,'board.data.people')", team)
        val inherited = revision()
        assertNotEquals(joined, inherited)
        db.update("update access_team set sector_id='pintura' where id=?", team)
        val moved = revision()
        assertNotEquals(inherited, moved)
        assertEquals(moved, revision())
        // Varredura V01: um setor sem uso entra e sai sem mudar a autoridade; a lista nova chega no contexto.
        db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,'team.open','allow')", plant, member)
        val reading = revision()
        assertNotEquals(moved, reading)
        db.update("insert into sector(plant_id,id,name) values(?,'costura','Costura')", plant)
        assertEquals(reading, revision())
        assertTrue("costura" in contexts.context(jwt).units.single().sectors.map { it.id })
        db.update("delete from sector where plant_id=? and id='costura'", plant)
        assertEquals(reading, revision())
        assertFalse("costura" in contexts.context(jwt).units.single().sectors.map { it.id })
    }
}
