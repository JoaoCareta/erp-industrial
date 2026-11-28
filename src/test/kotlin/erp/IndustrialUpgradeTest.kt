package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/** Exercita o mesmo banco antes e depois das migrações no ensaio descartável de verify.ps1. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named="ERP_INDUSTRIAL_UPGRADE", matches="seed|check")
class IndustrialUpgradeTest @Autowired constructor(val db: JdbcTemplate) {
    @Test @EnabledIfEnvironmentVariable(named="ERP_INDUSTRIAL_UPGRADE",matches="seed")
    fun seedBeforeShipmentDatesWereRecorded() {
        val product=UUID.randomUUID()
        val draft=UUID.randomUUID()
        val order=UUID.randomUUID()
        db.update("insert into business_group values('legacy','Fábrica antiga')")
        db.update("insert into plant(id,group_id,name) values('old','legacy','Antiga')")
        db.update("insert into item(id,group_id,kind,code,name,dimension,active) values(?,'legacy','product','P','Kit','',true)",product)
        db.update("insert into draft(id,product_id,revision,body) values(?,?,1,'{}')",draft,product)
        db.update("insert into publication(product_id,version,draft_id,actor,body) values(?,1,?,'Engenharia','{}')",product,draft)
        db.update("""insert into production_order(plant_id,id,product_id,version,quantity,product_code,product_name,materials,pieces,created_by,created_issuer)
            values('old',?,?,1,100,'P','Kit','[]','[]','operador','local')""",order,product)
        db.update("insert into finished_stock(plant_id,product_id,opening,sold) values('old',?,30,10)",product)
        db.update("""insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_subject,actor_issuer)
            values('old',?,?,'2026-01-05','Loja',10,40,'operador','local')""",UUID.randomUUID(),product)
        for ((delivered,lost) in listOf(100 to 0,95 to 5)) {
            val shipment=UUID.randomUUID()
            db.update("""insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,actor_subject,actor_issuer)
                values('old',?,?,0,'Oficina','2026-01-05',100,2,'operador','local')""",shipment,order)
            db.update("""insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer)
                values('old',?,?,'2026-01-06',?,?,'Entrega','operador','local')""",shipment,UUID.randomUUID(),delivered,lost)
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="ERP_INDUSTRIAL_UPGRADE",matches="check")
    fun retainsLegacyPhysicalAndCommercialBalancesWithoutInventingRecognitionDates() {
        fun count(sql:String)=db.queryForObject(sql,Long::class.java)
        assertEquals(1L,count("select count(*) from product_sale where legacy and shipped=quantity and quantity=10"))
        assertEquals(20L,count("select opening+produced-sold-sale_reserved from finished_stock"))
        assertEquals(10L,count("select sum(quantity) from shift_event where kind='sale' and commercial_date='2026-01-05'"))
        assertEquals(0L,count("select count(*) from management_posting"))
        assertEquals(2L,count("select count(*) from external_lot_balance where contract_unit='piece' and pending=0"))
        assertEquals(2L,count("select count(*) from external_shipment where not release_on_completion and release_date is null"))
        assertEquals(195L,count("select sum(returned) from external_return"))
        assertEquals(0L,count("select count(*) from internal_receipt"))
    }
}
