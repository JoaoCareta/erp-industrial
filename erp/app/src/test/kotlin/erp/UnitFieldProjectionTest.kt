package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UnitFieldProjectionTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val catalog: CatalogService,
    val sheets: SheetService,
    val json: ObjectMapper,
) {
    @Test fun pricesCommissionsAndSimulationUseIndependentPermissions() {
        val id = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        val group = db.one("select group_id from plant where id='eduk'", String::class.java)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values (?,?,?,?,?)",
            id,
            group,
            issuer,
            id.toString(),
            "Operador do teste financeiro",
        )
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", id)
        fun allow(key: String) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values ('eduk',?,?,'allow')", id, key)
        }
        val user = jwt().jwt { it.issuer(issuer).subject(id.toString()) }
        val product = catalog.save(GroupId(group), Kind.PRODUCT, ItemInput("PR-$id", "Kit do ensaio"), null).id
        val part = catalog.save(GroupId(group), Kind.PART, ItemInput("PE-$id", "Peça do ensaio"), null).id
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(part, 1, listOf(RouteStep("Corte")))), emptyList()))
        val version = sheets.publishIn(db, "eduk", GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia de teste"))
        val sale = UUID.randomUUID()
        db.update("insert into finished_stock(plant_id,product_id,opening) values ('eduk',?,2)", product)
        db.update(
            """insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_issuer,actor_subject)
            values ('eduk',?,?,'2026-11-20','Venda de teste',2,91.50,?,?)""",
            sale,
            product,
            issuer,
            id.toString(),
        )
        val channel = UUID.randomUUID().toString()
        db.update(
            "insert into sales_channel(plant_id,channel_id,name,name_key,active,commission_bp) values ('eduk',?,?,?,true,725)",
            channel,
            channel,
            channel,
        )
        db.update(
            "insert into product_channel_price(group_id,plant_id,product_id,channel_id,reference_cents) values (?,'eduk',?,?,11900)",
            group,
            product,
            channel,
        )
        fun row(path: String, rowId: String) = json.readTree(
            mvc.get("/api/units/eduk/" + path) {
                with(user)
            }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        ).let { it["items"] ?: it }
            .first { it["id"].stringValue() == rowId }
        val channels = "costs/channels?productId=$product"
        fun outcome() = json.readTree(
            mvc.get("/api/units/eduk/costs/products/$product/channels/$channel/outcome?price=11900&direct=2300") {
                with(user)
            }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        )
        val simulation = "/api/units/eduk/costs/products/$product/versions/$version/simulation"
        fun simulate() = mvc.post(simulation) {
            with(user)
            contentType = MediaType.APPLICATION_JSON
            content =
                """{"method":"last","stages":[{"name":"Corte","rate":"0"}],"external":"23","channel":"Teste","commission":"0","tax":"0","margin":"0"}"""
        }
        allow("sales.open")
        allow("costs.open")
        val hidden = row("sales", sale.toString())
        assertEquals(2, hidden["quantity"].intValue())
        assertTrue(hidden["unitPrice"].isNull && hidden["total"].isNull)
        fun terms() = json.readTree(
            mvc.get("/api/units/eduk/sales/channel-terms") {
                with(user)
            }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        ).first { it["productId"].stringValue() == product.toString() }["channels"].first { it["id"].stringValue() == channel }
        assertTrue(terms()["price"].isNull && terms()["rates"].isNull)
        allow("sales.data.prices")
        assertEquals("183.00", row("sales", sale.toString())["total"].stringValue())
        // Achado 18 do manual: quem registrou a venda, na lista e na venda aberta, só para quem vê os nomes em Vendas.
        fun opened() = json.readTree(
            mvc.get("/api/units/eduk/sales/$sale") { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        )
        fun sellers() = listOf(row("sales", sale.toString()), opened()).map {
            it["actorName"].let { name -> if (name.isNull) null else name.stringValue() }
        }
        assertEquals(listOf(null, null), sellers())
        allow("sales.data.people")
        assertEquals(List(2) { "Operador do teste financeiro" }, sellers())
        assertEquals("119.00", terms()["price"].stringValue())
        assertTrue(terms()["rates"].isNull)
        allow("sales.data.margin")
        assertEquals(725, terms()["rates"]["commission"].intValue())
        val basePrice = "/api/units/eduk/costs/products/$product/base-price"
        db.update("insert into product_base_price(group_id,plant_id,product_id,price_cents) values (?,'eduk',?,4500)", group, product)
        fun base() = json.readTree(
            mvc.get(basePrice) { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        ).path("price")
        assertTrue(base().run { isNull || isMissingNode })
        allow("costs.data.prices")
        assertEquals(4500, base().intValue())
        val prices = row(channels, channel)
        assertEquals(11900, prices["ref"].intValue())
        assertTrue(prices["rates"]["commission"].isNull)
        assertTrue(outcome()["fees"].all { it.isNull })
        allow("costs.data.margin")
        assertEquals(725, row(channels, channel)["rates"]["commission"].intValue())
        assertEquals(863, outcome()["fees"]["commission"].intValue())
        simulate().andExpect { status { isForbidden() } }
        allow("costs.simulate")
        mvc.get("/api/units/eduk/costs/stage-rates") { with(user) }.andExpect { content { json("{}") } }
        mvc.put("/api/units/eduk/costs/stage-rates") {
            with(user)
            contentType = MediaType.APPLICATION_JSON
            content = """{"Corte":"1"}"""
        }.andExpect { status { isForbidden() } }
        simulate().andExpect {
            status { isOk() }
            jsonPath("$.direct") { doesNotExist() }
            jsonPath("$.price") { doesNotExist() }
        }
        allow("costs.data.costs")
        simulate().andExpect {
            status { isOk() }
            jsonPath("$.direct") { value("23.00") }
            jsonPath("$.price") { value("23.00") }
        }
        val products = json.readTree(
            mvc.get("/api/units/eduk/costs/products") {
                with(user)
            }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray,
        )
        assertTrue(products.first { it["productId"].stringValue() == product.toString() }["visibleFields"]["costs"].booleanValue())
        for (withheld in listOf("costs.data.prices", "costs.data.margin")) {
            db.update("delete from person_rule where plant_id='eduk' and account_id=? and permission_key=?", id, withheld)
            simulate().andExpect {
                status { isOk() }
                jsonPath("$.direct") { value("23.00") }
                jsonPath("$.price") { doesNotExist() }
            }
            allow(withheld)
        }
    }

    @Test fun receiptAndVendorLotKeepQuantitiesWhenTheirFinancialFieldsAreHidden() {
        val id = UUID.randomUUID()
        val group = "mundo-eduk"
        val issuer = System.getenv("OIDC_ISSUER")
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values (?,?,?,?,?)",
            id,
            group,
            issuer,
            id.toString(),
            "Conferente teste",
        )
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", id)
        fun allow(key: String) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values ('eduk',?,?,'allow')", id, key)
        }
        val user = jwt().jwt { it.issuer(issuer).subject(id.toString()) }
        val admin = jwt().jwt { it.issuer(issuer).subject("00000000-0000-4000-8000-000000000002") }
        val prefix = "/api/units/eduk/"
        fun command(path: String, body: Map<String, Any> = emptyMap()) {
            mvc.put(prefix + path) {
                with(admin)
                if (body.isNotEmpty()) {
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsBytes(body)
                }
            }
                .andExpect { status { isOk() } }
        }
        fun read(path: String) =
            json.readTree(mvc.get(prefix + path) { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray)
        fun row(path: String, uuid: UUID) = read(path).let { it["items"] ?: it }.first { it["id"].stringValue() == uuid.toString() }
        val unit = catalog.save(GroupId(group), Kind.UNIT, ItemInput("U-$id", "Unidade de teste", "quantidade"), null).id
        val cat = catalog.save(GroupId(group), Kind.CATEGORY, ItemInput("C-$id", "Categoria de teste"), null).id
        val material = catalog.save(
            GroupId(group),
            Kind.MATERIAL,
            ItemInput("M-$id", "Chapa de teste", categoryId = cat, unitId = unit),
            null,
        ).id
        val receipt = UUID.randomUUID()
        command(
            "purchases/$receipt",
            mapOf(
                "unitId" to unit,
                "materialId" to material,
                "quantity" to "5",
                "amount" to "35",
                "date" to "2026-11-20",
                "supplier" to "Chapas de teste",
            ),
        )
        allow("purchases.open")
        val purchase = row("purchases", receipt)
        assertEquals("5", purchase["quantity"].stringValue())
        assertFalse(purchase.has("amount"))
        assertFalse(purchase.has("unitPrice"))
        assertTrue(purchase["actorName"].isNull)
        allow("purchases.data.prices")
        val priced = row("purchases", receipt)
        assertEquals(listOf("35.00", "7.00"), listOf("amount", "unitPrice").map { priced[it].stringValue() })
        allow("stock.open")
        val movement = read("stock/materials/$material")["movements"][0]
        assertEquals("5", movement["quantity"].stringValue())
        assertTrue(movement["actorName"].isNull)
        allow("stock.data.people")
        assertEquals("5", read("stock/materials/$material")["physical"].stringValue())
        // Achado 18 do manual: a compra é a entrada do Estoque, e o nome de quem a registrou segue o campo do Estoque.
        val clerk = db.one("select name from account where subject='00000000-0000-4000-8000-000000000002'", String::class.java)
        assertEquals(clerk, read("stock/materials/$material")["movements"][0]["actorName"].stringValue())
        assertEquals(clerk, row("purchases", receipt)["actorName"].stringValue())

        val product = catalog.save(GroupId(group), Kind.PRODUCT, ItemInput("P-$id", "Kit do lote"), null).id
        val part = catalog.save(GroupId(group), Kind.PART, ItemInput("T-$id", "Peça do lote"), null).id
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(part, 1, listOf(RouteStep("Montagem")))), emptyList()))
        sheets.publishIn(db, "eduk", GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia de teste"))
        val order = UUID.randomUUID()
        command("production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to 2))
        command("production-orders/$order/release")
        val lot = UUID.randomUUID()
        command(
            "outsourcing/$lot",
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "date" to "2026-11-20",
                "quantity" to 2,
                "partner" to "Oficina",
                "unitPrice" to "17.50",
            ),
        )
        allow("outsourcing.open")
        val hidden = row("outsourcing", lot)
        assertEquals(2, hidden["pending"].intValue())
        assertTrue(hidden["unitPrice"].isNull && hidden["serviceOnReturned"].isNull)
        // O lote é da OS: o nome de quem o mandou segue o campo das ordens de produção.
        assertTrue(hidden["actorName"].isNull)
        allow("orders.open")
        allow("orders.data.people")
        assertEquals(listOf(clerk, clerk), listOf(row("outsourcing", lot), read("outsourcing/$lot")).map { it["actorName"].stringValue() })
        allow("outsourcing.data.prices")
        assertTrue(row("outsourcing", lot)["unitPrice"].isNull)
        allow("outsourcing.data.costs")
        assertEquals("17.50", row("outsourcing", lot)["unitPrice"].stringValue())
        db.update("delete from person_rule where plant_id='eduk' and account_id=? and permission_key='outsourcing.data.prices'", id)
        assertTrue(row("outsourcing", lot)["unitPrice"].isNull)
        // Economia da OS: sem o campo de custos das OS, os indicadores vêm sem R$.
        val consumption = "production-orders/$order/consumption"
        assertTrue(read(consumption).let { it["saving"].isNull && it["net"].isNull && it["materials"].isEmpty })
        allow("orders.data.costs")
        assertEquals("0.00", read(consumption)["net"].stringValue())
    }

    @Test fun aCustomLegacyGrantNeverMakesItsOwnerAnAdministrator() {
        val id = UUID.randomUUID()
        val group = "mundo-eduk"
        val issuer = System.getenv("OIDC_ISSUER")
        val role = "legado-$id"
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values (?,?,?,?,?)",
            id,
            group,
            issuer,
            id.toString(),
            "Operador legado",
        )
        db.update("insert into job_role(id,name) values (?,?)", role, "Legado especial")
        for (key in listOf("access.operations", "admin.open", "stock.read")) {
            db.update("insert into role_action(role_id,action) values (?,?)", role, key)
        }
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values (?,?,?,'eduk')", group, id, role)
        val user = jwt().jwt { it.issuer(issuer).subject(id.toString()) }
        val view = mvc.get("/api/me/context") { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
        val actions = json.readTree(view)["units"][0]["actions"].values().map { it.stringValue() }
        assertTrue("stock.read" in actions)
        assertTrue("access.operations" !in actions && "admin.open" !in actions)
        mvc.get("/api/units/eduk/user-administration") { with(user) }.andExpect { status { isForbidden() } }
        val admin = jwt().jwt { it.issuer(issuer).subject("00000000-0000-4000-8000-000000000002") }
        mvc.get("/api/units/eduk/user-administration") { with(admin) }.andExpect { status { isOk() } }
    }

    @Test fun operationalReadsRemainAvailableWithoutMoneyAndSectorGrantsDoNotExposePlantWideRecords() {
        val id = UUID.randomUUID()
        val issuer = System.getenv("OIDC_ISSUER")
        val user = jwt().jwt { it.issuer(issuer).subject(id.toString()) }
        db.update(
            "insert into account(id,group_id,issuer,subject,name) select ?,group_id,?,?,? from plant where id='eduk'",
            id,
            issuer,
            id.toString(),
            "Operador de teste",
        )
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", id)
        fun allow(key: String, sector: String? = null) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values ('eduk',?,?,?,'allow')",
                id,
                key,
                sector,
            )
        }
        val prefix = "/api/units/eduk/"
        fun actions(): Set<String> {
            val response = mvc.get("/api/me/context") { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
            return json.readTree(response)["units"][0]["actions"].values().map { it.stringValue() }.toSet()
        }
        allow("admin.open")
        allow("sales.open", "pintura")
        // Revalidação R3AN01: Vendas só vale na unidade inteira; a concessão num setor não é anunciada.
        assertFalse("sales.open" in actions())
        assertTrue(actions().intersect(setOf("admin.open", "access.operations", "sales.unit")).isEmpty())
        mvc.get(prefix + "user-administration") { with(user) }.andExpect { status { isForbidden() } }
        mvc.get(prefix + "sales") { with(user) }.andExpect { status { isForbidden() } }
        allow("purchases.open")
        val summary = prefix + "purchases/summary?materialId=" + UUID.randomUUID()
        mvc.get(summary) { with(user) }.andExpect {
            status { isOk() }
            jsonPath("$.quantity") { value("0") }
            jsonPath("$.amount") { doesNotExist() }
        }
        allow("purchases.data.prices")
        mvc.get(summary) { with(user) }.andExpect {
            status { isOk() }
            jsonPath("$.amount") { value("0.00") }
        }
        allow("stock.open")
        mvc.get(prefix + "stock/materials") { with(user) }.andExpect { status { isOk() } }
        allow("outsourcing.open")
        mvc.get(prefix + "outsourcing") { with(user) }.andExpect { status { isOk() } }
        allow("sales.open")
        mvc.get(prefix + "sales/products") { with(user) }.andExpect { status { isOk() } }
        allow("sales.write")
        allow("sales.data.prices")
        allow("sales.data.people")
        assertFalse("sales.write.unit" in actions())
        allow("sales.data.margin")
        assertTrue("sales.write.unit" in actions())
        allow("stock.write", "pintura")
        assertFalse("sales.stock.unit" in actions())
        allow("stock.write")
        assertTrue("sales.stock.unit" in actions())
        allow("costs.open")
        allow("costs.simulate", "pintura")
        assertFalse("costs.simulate.unit" in actions())
        allow("costs.simulate")
        assertTrue("costs.simulate.unit" in actions())
        mvc.get(prefix + "costs/channels") { with(user) }.andExpect {
            status { isOk() }
            jsonPath("$[0].id") { exists() }
            jsonPath("$[0].visibleFields.prices") { value(false) }
        }
    }

    /** ADR 0038: o endereço do Financeiro só vai na resposta de quem o abre na unidade inteira, ou do administrador. */
    @Test fun theFinanceAddressOnlyReachesWhoOpensItInTheWholeUnit() {
        val person = "00000000-0000-4000-8000-000000000001"
        val user = jwt().jwt { it.issuer(System.getenv("OIDC_ISSUER")).subject(person) }
        fun register(url: String?) = db.update("update tenant set finance_url=? where group_id='mundo-eduk'", url)
        fun rule(decision: String, sector: String?) = db.update(
            "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values ('eduk',?,'finance.open',?,?)",
            person,
            sector,
            decision,
        )
        fun address(): String? {
            val response = mvc.get("/api/me/context") { with(user) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
            return json.readTree(response)["units"][0]["financeUrl"].takeUnless { it.isNull }?.stringValue()
        }
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", person)
        register("https://financeiro.example")
        assertNull(address(), "sem a permissão")
        rule("allow", "corte")
        assertNull(address(), "só num setor")
        rule("allow", null)
        assertEquals("https://financeiro.example", address())
        rule("deny", "pintura")
        assertNull(address(), "negado num setor")
        db.update("update user_policy set administrator=true where plant_id='eduk' and account_id=?", person)
        assertEquals("https://financeiro.example", address(), "administrador")
        register(null)
        assertNull(address(), "cliente sem endereço")
    }
}
