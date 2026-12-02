package erp

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.FileSystemResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import java.util.UUID

/** Exercita o mesmo banco antes e depois das migrações no ensaio descartável de verify.ps1. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ERP_INDUSTRIAL_UPGRADE", matches = "seed|check")
class IndustrialUpgradeTest @Autowired constructor(val db: JdbcTemplate, val flyway: Flyway) {
    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_INDUSTRIAL_UPGRADE", matches = "seed")
    fun seedBeforeShipmentDatesWereRecorded() {
        val product = UUID.randomUUID()
        val draft = UUID.randomUUID()
        val order = UUID.randomUUID()
        val receipt = UUID.randomUUID()
        db.update("insert into business_group values('legacy','Fábrica antiga')")
        db.update("insert into plant(id,group_id,name) values('old','legacy','Antiga')")
        db.update("insert into item(id,group_id,kind,code,name,dimension,active) values(?,'legacy','product','P','Kit','',true)", product)
        db.update("insert into draft(id,product_id,revision,body) values(?,?,1,'{}')", draft, product)
        db.update("insert into publication(product_id,version,draft_id,actor,body) values(?,1,?,'Engenharia','{}')", product, draft)
        db.update(
            """insert into production_order(plant_id,id,product_id,version,quantity,product_code,product_name,materials,pieces,created_by,created_issuer)
            values('old',?,?,1,100,'P','Kit','[]','[]','operador','local')""",
            order,
            product,
        )
        db.update(
            """insert into finished_kit_receipt(plant_id,order_id,request_id,quantity,actor_name,actor_subject,actor_issuer)
            values('old',?,?,12,'Operador','operador','local')""",
            order,
            receipt,
        )
        Flyway.configure().configuration(flyway.configuration).target("31").load().migrate()
        assertEquals(12, db.queryForObject("select effective_quantity from finished_kit_receipt", Int::class.java))
        db.update(
            "update finished_kit_receipt set effective_quantity=11,revision=1 where plant_id='old' and order_id=? and request_id=?",
            order,
            receipt,
        )
        db.update(
            """insert into kit_correction(plant_id,order_id,id,receipt_id,revision,prior,counted,reason,actor_subject,actor_issuer,state)
            values('old',?,?,?,0,12,11,'Recontagem','operador','local','applied')""",
            order,
            UUID.randomUUID(),
            receipt,
        )
        db.update("insert into finished_stock(plant_id,product_id,opening,produced,sold) values('old',?,19,11,10)", product)
        db.update(
            """insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_subject,actor_issuer)
            values('old',?,?,'2026-01-05','Loja',10,40,'operador','local')""",
            UUID.randomUUID(),
            product,
        )
        for ((delivered, lost) in listOf(100 to 0, 95 to 5)) {
            val shipment = UUID.randomUUID()
            db.update(
                """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,actor_subject,actor_issuer)
                values('old',?,?,0,'Oficina','2026-01-05',100,2,'operador','local')""",
                shipment,
                order,
            )
            db.update(
                """insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer)
                values('old',?,?,'2026-01-06',?,?,'Entrega','operador','local')""",
                shipment,
                UUID.randomUUID(),
                delivered,
                lost,
            )
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_INDUSTRIAL_UPGRADE", matches = "check")
    fun retainsLegacyPhysicalAndCommercialBalancesWithoutInventingRecognitionDates() {
        fun count(sql: String) = db.queryForObject(sql, Long::class.java)
        assertEquals(1L, count("select count(*) from product_sale where legacy and shipped=quantity and quantity=10"))
        assertEquals(20L, count("select opening+produced-sold-sale_reserved from finished_stock"))
        assertEquals(10L, count("select sum(quantity) from shift_event where kind='sale' and commercial_date='2026-01-05'"))
        assertEquals(0L, count("select count(*) from management_posting"))
        assertEquals(2L, count("select count(*) from external_lot_balance where contract_unit='piece' and pending=0"))
        assertEquals(2L, count("select count(*) from external_shipment where not release_on_completion and release_date is null"))
        assertEquals(195L, count("select sum(returned) from external_return"))
        assertEquals(0L, count("select count(*) from internal_receipt"))
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_INDUSTRIAL_UPGRADE", matches = "check")
    fun adoptsOnlyPublishedPilotChecksumsAndPreservesLaterRecounts() {
        val adopter = ResourceDatabasePopulator(FileSystemResource("scripts/upgrade/pilot-checksums.sql"))
        fun adopt() = adopter.execute(requireNotNull(db.dataSource))
        fun history() = db.queryForList("select * from flyway_schema_history order by installed_rank")
        fun checksum(version: String) =
            db.queryForObject("select checksum from flyway_schema_history where version=?", Int::class.java, version)!!
        fun change(version: String, value: Int) = db.update("update flyway_schema_history set checksum=? where version=?", value, version)
        val expected = history()
        val v19 = checksum("19")
        val v43 = checksum("43")
        try {
            change("19", PILOT_V19)
            change("43", PILOT_V43)
            assertFalse(flyway.validateWithResult().validationSuccessful)
            adopt()
            adopt()
            assertEquals(expected, history())
            assertTrue(flyway.validateWithResult().validationSuccessful)
            assertEquals(0, flyway.migrate().migrationsExecuted)
            assertEquals(11, db.queryForObject("select effective_quantity from finished_kit_receipt where revision=1", Int::class.java))
            change("43", 123)
            adopt()
            assertEquals(123, checksum("43"))
            assertFalse(flyway.validateWithResult().validationSuccessful)
        } finally {
            change("19", v19)
            change("43", v43)
        }
    }

    private companion object {
        const val PILOT_V19 = -33288567
        const val PILOT_V43 = 1393876311
    }
}
