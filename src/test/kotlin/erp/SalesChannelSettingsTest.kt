package erp

import erp.costs.ChannelDirectory
import erp.costs.ChannelRates
import erp.costs.ChannelSettingsApi
import erp.engineering.Catalog
import erp.engineering.ItemInput
import erp.engineering.Kind
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@Transactional
class SalesChannelSettingsTest @Autowired constructor(
    private val api:ChannelSettingsApi, private val directory:ChannelDirectory, private val catalog:Catalog,
    private val json:ObjectMapper, private val db:JdbcTemplate
) {
    private val plant="eduk"
    private fun token(suffix:Int)=Jwt.withTokenValue("channel-test").header("alg","none")
        .issuer(System.getenv("OIDC_ISSUER")).subject("00000000-0000-4000-8000-%012d".format(suffix)).build()
    private val admin=token(2)
    private fun update(id:String,body:String)=api.change(admin,plant,id,json.readTree(body))
    private fun product(group:String="mundo-eduk")=catalog.save(group,Kind.product,ItemInput(UUID.randomUUID().toString(),"Relógio"),null).id

    @Test fun storesDefaultsAndPartialRatesInThePlantAndListingValuesPerProduct() {
        val p=product()
        val otherProduct=product()
        val initial=api.list(admin,plant,p)
        assertEquals(listOf("shopee","ml","tiktok","shein","site","whatsapp"),initial.map { it.id })
        assertTrue(initial.all { !it.active && it.rates==ChannelRates() && it.ref==null && it.fixedOverride==null })
        assertThrows<IllegalArgumentException> { directory.activeName(plant,"site") }
        val custom=UUID.randomUUID().toString()
        val created=update(custom,"""{"name":"  Balcão  ","active":true}""")
        assertEquals("Balcão",created.name)
        assertEquals(created,update(custom,"""{"name":"Balcão","active":true}"""))
        val expected=ChannelRates(1500L,400L,0L,null)
        update("ml","""{"active":true,"rates":{"commission":1500,"fixed":400,"payment":0}}""")
        assertEquals(expected,api.list(admin,plant,null).first { it.id=="ml" }.rates)
        fun listing(body:String)=api.listing(admin,plant,p,"ml",json.readTree(body))
        assertEquals(5300L,listing("""{"ref":5300}""").ref)
        val saved=listing("""{"fixedOverride":0}""")
        assertEquals(5300L,saved.ref)
        assertEquals(0L,saved.fixedOverride)
        update("ml","""{"rates":{"tax":900,"fixed":null}}""")
        val read=api.list(admin,plant,p).first { it.id=="ml" }
        assertEquals(expected.copy(tax=900L,fixed=null),read.rates)
        assertEquals(0L,read.fixedOverride)
        assertEquals(5300L,read.ref)
        assertNull(api.list(admin,plant,otherProduct).first { it.id=="ml" }.ref)
        val direct=api.listing(admin,plant,p,"whatsapp",json.readTree("""{"fixedOverride":100}"""))
        assertNull(direct.ref)
        assertEquals(100L,direct.fixedOverride)
        assertNull(listing("""{"ref":null,"fixedOverride":null}""").ref)
        assertEquals("Mercado Livre",directory.activeName(plant,"ml"))
        assertEquals(setOf(custom,"ml"),api.sales(admin,plant).map { it.id }.toSet())
        update("ml","""{"active":false}""")
        assertEquals(listOf(custom),api.sales(admin,plant).map { it.id })
        assertThrows<IllegalArgumentException> { directory.activeName(plant,"ml") }
        assertEquals(HttpStatus.NOT_FOUND,assertThrows<ResponseStatusException> { directory.activeName(plant,"missing") }.statusCode)
    }

    @Test fun validatesAllChangesBeforeWritingAndRejectsDuplicateNames() {
        val p=product()
        for (body in listOf("[]","{}","""{"bogus":1}""","""{"name":"  "}""","""{"active":null}""","""{"name":25}""",
            """{"rates":null}""","""{"rates":{}}""","""{"rates":{"unknown":1}}""","""{"rates":{"commission":10001}}""",
            """{"rates":{"tax":0.1}}""","""{"rates":{"payment":-1}}""","""{"rates":{"fixed":"400"}}""",
            """{"rates":{"fixed":90000000000000000000}}""","""{"active":true,"rates":{"tax":10001}}""")) {
            assertThrows<IllegalArgumentException>(body) { update("shopee",body) }
        }
        assertFalse(api.list(admin,plant,null).first().active)
        val id=UUID.randomUUID().toString()
        assertThrows<IllegalArgumentException> { update("not-a-uuid","""{"name":"A"}""") }
        assertThrows<IllegalArgumentException> { update(id,"""{"active":true}""") }
        for (name in listOf("a".repeat(71),"\u0301")) {
            assertThrows<IllegalArgumentException> { update(id,json.writeValueAsString(mapOf("name" to name))) }
        }
        assertEquals(HttpStatus.CONFLICT,assertThrows<ResponseStatusException> { update(id,"""{"name":"SHÓPEE"}""") }.statusCode)
        assertEquals("Varejo",update(id,"""{"name":"Varejo"}""").name)
        assertEquals("Loja",update(id,"""{"name":"Loja"}""").name)
        assertEquals(HttpStatus.CONFLICT,assertThrows<ResponseStatusException> { update("site","""{"name":"Loja"}""") }.statusCode)
        for (body in listOf("{}","""{"rates":{}}""","""{"ref":0}""","""{"fixedOverride":-1}""","""{"ref":"5300"}""")) {
            assertThrows<IllegalArgumentException>(body) { api.listing(admin,plant,p,"shopee",json.readTree(body)) }
        }
        assertEquals(HttpStatus.NOT_FOUND,assertThrows<ResponseStatusException> {
            api.listing(admin,plant,p,"missing",json.readTree("""{"ref":100}"""))
        }.statusCode)
    }

    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    fun concurrentPartialChangesToANewPlantsChannelPreserveBothValues() {
        val isolated="channel-test-"+UUID.randomUUID()
        db.update("insert into plant(id,group_id,name) values (?,'mundo-eduk',?)",isolated,isolated)
        try {
            val start=CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { pool->
                val writes=listOf("""{"rates":{"commission":1234}}""","""{"active":true}""").map { body->
                    pool.submit {
                        start.await()
                        directory.change(isolated,"site",json.readTree(body))
                    }
                }
                start.countDown()
                writes.forEach { it.get(20,TimeUnit.SECONDS) }
            }
            val site=directory.list(isolated).first { it.id=="site" }
            assertTrue(site.active)
            assertEquals(1234L,site.rates.commission)
            assertFalse(directory.list(plant).first { it.id=="site" }.active)
        } finally {
            db.update("delete from sales_channel where plant_id=?",isolated)
            db.update("delete from plant where id=?",isolated)
        }
    }

    @Test fun validatesTheProductAgainstThePlantsGroupAndSeparatesSalesReadingAndPriceAdministration() {
        val unknown=product("grupo-demo")
        assertEquals(HttpStatus.NOT_FOUND,assertThrows<ResponseStatusException> { api.list(admin,plant,unknown) }.statusCode)
        assertEquals(HttpStatus.NOT_FOUND,assertThrows<ResponseStatusException> {
            api.listing(admin,plant,unknown,"ml",json.readTree("""{"ref":500}"""))
        }.statusCode)
        val manager=token(7)
        assertTrue(api.sales(manager,"birigui").isEmpty())
        assertEquals(HttpStatus.FORBIDDEN,assertThrows<ResponseStatusException> { api.list(manager,"birigui",null) }.statusCode)
        db.update("""insert into operational_grant(group_id,plant_id,account_id,action,enabled)
            values ('grupo-demo','birigui','00000000-0000-4000-8000-000000000007','costs.read',true)""")
        assertEquals(6,api.list(manager,"birigui",null).size)
        assertEquals(HttpStatus.FORBIDDEN,assertThrows<ResponseStatusException> {
            api.change(manager,"birigui","ml",json.readTree("""{"active":true}"""))
        }.statusCode)
        assertEquals(HttpStatus.FORBIDDEN,assertThrows<ResponseStatusException> { api.list(manager,plant,null) }.statusCode)
    }
}
