package erp

import erp.access.application.AuditLog
import erp.shared.kernel.Actor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/** Auditoria P4: histórico com contexto, negativas agrupadas e lançamentos que só aceitam inclusão. */
@SpringBootTest
class AuditTrailTest @Autowired constructor(val audit: AuditLog, val db: JdbcTemplate) {
    private val admin = Actor(System.getenv("OIDC_ISSUER"), "00000000-0000-4000-8000-000000000002")

    private fun row(target: String) = db.queryForMap(
        "select actor,issuer,actor_name,group_id,plant_id,result,occurrences from access_audit where target=? order by id desc limit 1",
        target,
    )

    @Test fun eachEntryNamesWhoWhereAndInWhichGroup() {
        val target = "eduk/${UUID.randomUUID()}"
        audit.record(admin, "test.audit", target, "allowed", "Teste")
        val entry = row(target)
        assertEquals(
            listOf(admin.subject, admin.issuer, "Administrador", "mundo-eduk", "eduk", "allowed", 1),
            listOf("actor", "issuer", "actor_name", "group_id", "plant_id", "result", "occurrences").map { entry[it] },
        )
        // Sem fábrica no alvo (negativa no login), o grupo vem da conta.
        val login = "login-${UUID.randomUUID()}"
        audit.record(admin, "context.read", login, "denied", "Teste")
        assertEquals(listOf("mundo-eduk", null), listOf("group_id", "plant_id").map { row(login)[it] })
    }

    @Test fun repeatedDenialsWithinAMinuteBecomeOneLineWithACounter() {
        val target = "eduk/${UUID.randomUUID()}"
        repeat(1000) { audit.denied(admin, "stock.post", target, "Sem acesso efetivo") }
        assertEquals(1, db.queryForObject("select count(*) from access_audit where target=?", Int::class.java, target))
        assertEquals(1000, row(target)["occurrences"])
        audit.denied(admin, "stock.read", target, "Sem acesso efetivo")
        assertEquals(2, db.queryForObject("select count(*) from access_audit where target=?", Int::class.java, target))
    }

    @Test fun historyAndLedgersOnlyAcceptNewRows() {
        val target = "eduk/${UUID.randomUUID()}"
        audit.record(admin, "test.audit", target, "allowed", "Teste")
        assertThrows<DataAccessException> { db.update("delete from access_audit where target=?", target) }
        assertThrows<DataAccessException> { db.update("update access_audit set reason='outro' where target=?", target) }
        // Uma linha aceita nunca vira contador.
        assertThrows<DataAccessException> { db.update("update access_audit set occurrences=2 where target=?", target) }
        assertEquals(1, db.queryForObject("select count(*) from access_audit where target=?", Int::class.java, target))
        // Os mesmos guardas cobrem os lançamentos, as conferências e as vendas.
        val guarded = schemaOwner().queryForList(
            """select event_object_table from information_schema.triggers where trigger_schema=database()
            and trigger_name like '%append_only%' group by event_object_table having count(*)=2""",
            String::class.java,
        )
        assertEquals(LEDGERS.sorted(), guarded.filterNotNull().sorted())
    }

    @Test fun theApiAccountCannotChangeTheSchemaOrDropTheGuards() {
        assumeTrue(System.getenv("DB_MIGRATE_USER") != null, "A verificação separa a conta da API da conta das migrações")
        assertThrows<DataAccessException> { db.execute("drop trigger access_audit_append_only_delete") }
        assertThrows<DataAccessException> { db.execute("alter table access_audit drop column reason") }
    }
}

private val LEDGERS = listOf(
    "access_audit", "stock_movement", "production_stage_report", "piece_movement", "assembly_receipt", "internal_receipt",
    "external_return", "sale_dispatch", "sale_return_event", "material_purchase", "internal_consumption", "external_supplement",
    "product_sale", "finished_kit_receipt", "kit_correction", "assembly_separation", "external_shipment", "removed_record",
    "production_report_material", "production_report_reversal", "production_closure_material", "sale_inspection_reversal",
    "external_closure", "machine_maintenance", "machine_maintenance_reversal", "production_report_worked_fix", "bundle_component",
    "finished_kit_loss", "finished_adjustment",
)
