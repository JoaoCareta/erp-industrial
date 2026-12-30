package erp

import erp.engineering.adapters.web.IntermediateProductEditRequest
import erp.engineering.adapters.web.RevisionRequest
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetKind
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.IntermediateProductDraft
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.purchasing.domain.INTERMEDIATE_PRODUCT_PURCHASE
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Composição, Fase 2: a ficha do produto intermediário usa as tabelas da ficha do produto, e nenhuma leitura de produto a enxerga. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class IntermediateProductSheetFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val production: ProductionCatalog,
    val stock: StockCatalog,
    val compositions: CompositionCatalog,
    val db: JdbcTemplate,
) {
    private val group = GroupId("mundo-eduk")
    private val actor = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val leader = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000001").issuer(System.getenv("OIDC_ISSUER")) }
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null, intermediateProduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input =
            ItemInput(
                "$name-$code",
                name,
                "contagem",
                categoryId = family?.id,
                unitId = unit?.id,
                isIntermediateProduct = intermediateProduct,
            )
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    // Os cadastros nascem dentro da transação de cada teste (`by lazy`), e o rollback os leva embora.
    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }
    private val path by lazy { "/api/units/eduk/intermediate-products/${painted.id}" }

    private fun line(material: Item, perUnit: String) =
        IntermediateProductMaterial(material.id, checkNotNull(material.value.unitId), perUnit.toBigDecimal())
    private val sheet by lazy {
        IntermediateProductSheet(
            listOf(line(raw, "1"), line(paint, "0.15")),
            listOf(RouteStep("Pintura")),
            mapOf("Pintura" to BigDecimal.TEN),
        )
    }

    private fun send(request: MockHttpServletRequestDsl, body: Any?) {
        request.with(actor)
        if (body != null) {
            request.contentType = MediaType.APPLICATION_JSON
            request.content = json.writeValueAsString(body)
        }
    }
    private fun post(path: String, body: Any) = mvc.post(path) { send(this, body) }
    private fun put(path: String, body: Any) = mvc.put(path) { send(this, body) }
    private fun read(path: String): JsonNode = json.readTree(
        mvc.get(path) { with(actor) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )
    private fun ok(result: ResultActionsDsl): String = result.andExpect { status { isOk() } }.andReturn().response.contentAsString
    private fun refused(result: ResultActionsDsl, status: Int, message: String) = result.andExpect {
        status { isEqualTo(status) }
        jsonPath("$.error") { value(Text.sentence(message)) }
    }
    private fun publish(): Int = ok(publishing(painted, line(raw, "1"), line(paint, "0.15"))).toInt()

    /** Salva o rascunho da ficha de [intermediateProduct] com os [inputs], pintados em 10 minutos, e pede a publicação. */
    private fun publishing(intermediateProduct: Item, vararg inputs: IntermediateProductMaterial): ResultActionsDsl {
        val drafts = "/api/units/eduk/intermediate-products/${intermediateProduct.id}/drafts"
        val draft: IntermediateProductDraft = json.readValue(ok(post(drafts, sheet.copy(materials = inputs.toList()))))
        return post("$drafts/${draft.id}/publication", RevisionRequest(draft.revision))
    }
    private fun kind(table: String, id: UUID) =
        db.one("select json_value(body,'$.kind') from $table where ${if (table == "draft") "id" else "draft_id"}=?", String::class.java, id)

    /** Decisão D3: a ficha do produto intermediário só publica com o setor de cada etapa. */
    @Test fun anIntermediateProductSheetPublishesOnlyWithTheSectorOfEachStep() {
        val draft: IntermediateProductDraft = json.readValue(
            ok(post("$path/drafts", sheet.copy(steps = listOf(RouteStep("Verniz")), stageMinutes = emptyMap()))),
        )
        refused(post("$path/drafts/${draft.id}/publication", RevisionRequest(1)), 409, "Escolha o setor da etapa Verniz")
        // Achado 1 do manual: o rascunho que a publicação recusou se exclui.
        mvc.delete("$path/drafts/${draft.id}?revision=1") { with(actor) }.andExpect { status { isNoContent() } }
        assertTrue(read("$path/draft")["draft"].isNull)
    }

    @Test fun anIntermediateProductSheetIsDraftedEditedAndPublishedOnce() {
        assertTrue(read("$path/draft")["draft"].isNull)
        val created: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet)))
        assertEquals("intermediateProduct", kind("draft", created.id))
        val edited = sheet.copy(stageMinutes = mapOf("Pintura" to "12.5".toBigDecimal()))
        val saved: IntermediateProductDraft = json.readValue(
            ok(put("$path/drafts/${created.id}", IntermediateProductEditRequest(1, edited))),
        )
        assertEquals(2, saved.revision)
        refused(put("$path/drafts/${created.id}", IntermediateProductEditRequest(1, sheet)), 409, "O rascunho foi alterado ou já publicado")
        val open = read("$path/draft")["draft"]
        assertFalse(read("$path/draft")["savedAt"].isNull)
        assertEquals(created.id.toString(), open["id"].stringValue())
        assertEquals(0, "0.15".toBigDecimal().compareTo(open["sheet"]["materials"][1]["perUnit"].decimalValue()))
        refused(post("$path/drafts/${created.id}/publication", RevisionRequest(1)), 409, "O rascunho foi alterado")
        repeat(2) { assertEquals("1", ok(post("$path/drafts/${created.id}/publication", RevisionRequest(2)))) }
        assertEquals("intermediateProduct", kind("publication", created.id))
        assertTrue(read("$path/draft")["draft"].isNull)
        assertEquals("[1]", read("$path/versions").toString())
        val version = read("$path/versions/1")
        assertEquals("intermediateProduct", version["kind"].stringValue())
        assertEquals(1, version["version"].intValue())
        assertEquals("Placa branca pintada", version["intermediateProduct"]["value"]["name"].stringValue())
        assertEquals("Tinta branca", version["materials"][1]["material"]["value"]["name"].stringValue())
        assertEquals(0, "12.5".toBigDecimal().compareTo(version["sheet"]["stageMinutes"]["Pintura"].decimalValue()))
        mvc.get("$path/versions/2") { with(actor) }.andExpect { status { isNotFound() } }
    }

    /** ADR 0030: o que foi gravado como `subproduct` até 28/12/2026 não é reescrito; toda leitura o devolve com o nome de hoje. */
    @Test fun whatWasStoredWithTheFormerNameIsStillRead() {
        fun former(body: String) = "replace(replace($body,'\"intermediateProduct\":','\"subproduct\":')," +
            "'\"kind\":\"intermediateProduct\"','\"kind\":\"subproduct\"')"
        assertEquals("1", ok(publishing(painted, *sheet.materials.toTypedArray())))
        val second: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet)))
        db.update(
            "insert into publication(product_id,version,draft_id,actor,body) " +
                "select product_id,2,?,'teste',${former("body")} from publication where product_id=? and version=1",
            second.id,
            painted.id,
        )
        val open: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet)))
        db.update("update draft set body=${former("body")} where id=?", open.id)
        assertEquals(listOf("subproduct", "subproduct"), listOf(kind("publication", second.id), kind("draft", open.id)))

        val (today, before) = listOf(1, 2).map { read("$path/versions/$it") }
        assertFalse(before.has("subproduct"))
        for (name in listOf("kind", "intermediateProduct", "sheet", "materials")) assertEquals(today[name], before[name], name)
        assertEquals("[1,2]", read("$path/versions").toString())
        assertEquals(open.id.toString(), read("$path/draft")["draft"]["id"].stringValue())
        val listed = production.products(group).filter { it.productId == painted.id }.associateBy { it.version }
        assertEquals(setOf(1, 2), listed.keys)
        assertEquals(listed.getValue(1), listed.getValue(2).copy(version = 1))
        assertEquals(production.sheet(group, painted.id, 1).materials, production.sheet(group, painted.id, 2).materials)
        assertEquals("3", ok(post("$path/drafts/${open.id}/publication", RevisionRequest(open.revision))))
    }

    @Test fun onlyMaterialsOfTheRegistrationGoIntoTheIntermediateProduct() {
        val itself = sheet.copy(materials = listOf(line(painted, "1")))
        refused(post("$path/drafts", itself), 400, "A ficha não pode consumir o material que ela mesma produz")
        val part = IntermediateProductMaterial(item(Kind.PART, "Chalé").id, plate.id, BigDecimal.ONE)
        refused(post("$path/drafts", sheet.copy(materials = listOf(part))), 404, "Cadastro ausente: material")
        val wrongUnit = IntermediateProductMaterial(paint.id, plate.id, BigDecimal.ONE)
        refused(post("$path/drafts", sheet.copy(materials = listOf(wrongUnit))), 400, "Insumo 1: confira a unidade")
        refused(post("$path/drafts", sheet.copy(steps = emptyList(), stageMinutes = emptyMap())), 400, "Inclua de 1 a 50 etapas")
        for (other in listOf(raw, item(Kind.PRODUCT, "Vila"))) {
            refused(post("/api/units/eduk/intermediate-products/${other.id}/drafts", sheet), 404, "Cadastro ausente: produto intermediário")
        }
        val draft: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet)))
        val other = item(Kind.MATERIAL, "Outra pintada", plate, intermediateProduct = true)
        refused(
            put("/api/units/eduk/intermediate-products/${other.id}/drafts/${draft.id}", IntermediateProductEditRequest(1, sheet)),
            404,
            "Rascunho ausente",
        )
        mvc.post("$path/drafts") {
            with(leader)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(sheet)
        }.andExpect { status { isForbidden() } }
        mvc.get("/api/units/birigui/intermediate-products/${painted.id}/versions") { with(actor) }.andExpect { status { isForbidden() } }
    }

    /**
     * ADR 0016: a ficha do produto intermediário que a pessoa envia tem no máximo duas casas, no rascunho novo e na edição; a quantidade por
     * unidade, quatro (ADR 0018: 1 GL de tinta para 270 placas, 0,0037 GL por placa).
     */
    @Test fun anIntermediateProductSheetTakesTwoPlacesAndFourInTheQuantityPerUnit() {
        val typed = "Informe no máximo 2 casas decimais"
        val fifth = sheet.copy(materials = listOf(line(raw, "1"), line(paint, "0.00375")))
        refused(post("$path/drafts", fifth), 400, "Informe no máximo 4 casas decimais")
        val painted = sheet.copy(materials = listOf(line(raw, "1"), line(paint, "0.0037")))
        val draft: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", painted)))
        val slow = painted.copy(stageMinutes = mapOf("Pintura" to "10.125".toBigDecimal()))
        refused(put("$path/drafts/${draft.id}", IntermediateProductEditRequest(1, slow)), 400, typed)
    }

    /**
     * "1 L rende 270 placas": o rendimento grava no rascunho e na versão como foi digitado, sem quantidade, e o custo lê a fração
     * cheia, 1 ÷ 270. Quantidade e rendimento juntos, ou nenhum, são recusados pela rota.
     */
    @Test fun aRawMaterialIsRecordedByItsYield() {
        val yields = line(paint, "1").copy(perUnit = null, unitsYielded = 270)
        fun with(line: IntermediateProductMaterial) = sheet.copy(materials = listOf(line(raw, "1"), line))
        val either = "Insumo 2: informe a quantidade por unidade ou o rendimento"
        for (bad in listOf(yields.copy(perUnit = BigDecimal.ONE), yields.copy(unitsYielded = null))) {
            refused(post("$path/drafts", with(bad)), 400, either)
        }
        val draft: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", with(yields))))
        assertEquals("1", ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(1))))
        val recorded = read("$path/versions/1")["sheet"]["materials"][1]
        assertEquals(270, recorded["unitsYielded"].intValue())
        assertTrue(recorded["perUnit"].isNull)
        val perUnit = compositions.compositions(group, setOf(painted.id)).getValue(painted.id).inputs.last().perUnit
        assertEquals(BigDecimal.ONE.divide(270.toBigDecimal(), MathContext.DECIMAL128), perUnit.value)
    }

    /** Um produto com ficha de kit publicada e o produto intermediário com a ficha dele publicada, para as leituras abaixo. */
    private fun publishBoth(): Item {
        val product = item(Kind.PRODUCT, "Vila")
        val kit = sheets.create(
            group,
            product.id,
            Sheet(listOf(PieceLine(item(Kind.PART, "Chalé").id, 1, listOf(RouteStep("Corte")))), emptyList()),
        )
        sheets.publish(group, product.id, kit.id, kit.revision, Actor("teste", "Direção"), PlantId("eduk"))
        assertEquals(1, publish())
        return product
    }

    /**
     * Composição, 2.2 e 6.1: o catálogo publicado para a produção (`ProductionCatalog`) lista a ficha do produto intermediário para a OS de
     * produto intermediário, sem produto de mentira: ela é lida como uma ficha que produz o próprio produto intermediário, na unidade dele. As leituras
     * de kit (as fichas de kit e as versões pedidas pelas peças concluídas) continuam só com fichas de produto.
     */
    @Test fun theProductionCatalogReadsTheIntermediateProductSheetAsItsOwnOutput() {
        val product = publishBoth()
        val published = production.products(group).filter { it.productId in setOf(product.id, painted.id) }
        assertEquals(listOf(product.id to null, painted.id to plate.value.code), published.map { it.productId to it.outputUnitCode })
        assertTrue(production.kitSheets(group).none { it.product.productId == painted.id })
        val versions = setOf(SheetVersion(painted.id, 1), SheetVersion(product.id, 1))
        assertEquals(listOf(product.id), production.sheets(group, versions).map { it.product.productId })
        val order = production.sheet(group, painted.id, 1)
        assertEquals(painted.id to plate.id, order.output?.let { it.materialId to it.unitId })
        assertEquals(listOf(raw.id, paint.id), order.materials.map { it.materialId })
        assertThrows<DomainError.NotFound> { production.sheet(group, painted.id, 2) }
    }

    /** Composição, 2.2: as rotas da ficha do produto (`JdbcSheetRepository`) não mostram a ficha do produto intermediário. */
    @Test fun theProductSheetRoutesDoNotShowAnIntermediateProductSheet() {
        publishBoth()
        assertEquals("[]", read("/api/units/eduk/products/${painted.id}/versions").toString())
        mvc.get("/api/units/eduk/products/${painted.id}/versions/1") { with(actor) }.andExpect { status { isNotFound() } }
    }

    /**
     * Composição, 4.9: as leituras do estoque (`JdbcMaterialReferenceRepository`) leem os insumos da ficha do produto intermediário, que
     * produz ele mesmo; ele não vira acabado.
     */
    @Test fun theStockReadingsSeeTheIntermediateProductSheetAsItsOwnOutput() {
        publishBoth()
        val uses = stock.materialUses(group).filter { it.parent.id == painted.id }
        assertEquals(setOf(raw.id, paint.id), uses.map { it.input.id }.toSet())
        assertTrue(uses.all { it.sheet == SheetKind.INTERMEDIATE_PRODUCT && it.output?.id == painted.id })
        assertTrue(stock.finishedProducts(group, emptySet()).none { it.id == painted.id })
        assertTrue(painted.id in stock.intermediateProducts(group))
    }

    /** Composição, 2.2: o insumo da ficha do produto intermediário, em rascunho ou publicado, não sai do cadastro (`mentions`). */
    @Test fun aRawMaterialOfAnIntermediateProductSheetStaysInTheCatalog() {
        val draft: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet)))
        val deleting = { mvc.delete("/api/units/eduk/catalog/material/${paint.id}") { with(actor) } }
        refused(
            deleting(),
            409,
            "Tinta branca-$code está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo",
        )
        ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(draft.revision)))
        refused(
            deleting(),
            409,
            "Tinta branca-$code está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo",
        )
    }

    /** Composição, 2.3: a porta entrega a última versão publicada de cada produto intermediário pedido, com os nomes da publicação. */
    @Test fun theCompositionIsTheLastPublishedIntermediateProductSheet() {
        val product = publishBoth()
        val draft: IntermediateProductDraft = json.readValue(ok(post("$path/drafts", sheet.copy(materials = listOf(line(raw, "2"))))))
        assertEquals("2", ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(draft.revision))))
        // Mais ids que um lote do IN: a leitura vai em pedaços, e o que não é produto intermediário publicado fica de fora.
        val asked = (1..IN_CHUNK).map { UUID.randomUUID() }.toSet() + painted.id + product.id + raw.id
        val composition = compositions.compositions(group, asked)
        assertEquals(setOf(painted.id), composition.keys)
        val last = composition.getValue(painted.id)
        assertEquals(2, last.version)
        val input = CompositionInput(raw.id, raw.value.code, "Placa crua", plate.id, plate.value.code, Quantity.of(2.toBigDecimal()))
        assertEquals(listOf(input), last.inputs)
        assertEquals(mapOf("Pintura" to Quantity.of(BigDecimal.TEN)), last.stageMinutes)
    }

    /** Salva o cadastro de [material] com a classificação e a situação pedidas. */
    private fun register(material: Item, intermediateProduct: Boolean, active: Boolean = true) {
        val value = material.value
        val references = mapOf("categoryId" to value.categoryId, "unitId" to value.unitId)
        val revision = catalog.get(group, material.id, Kind.MATERIAL).revision
        val body = references + mapOf("code" to value.code, "name" to value.name, "revision" to revision)
        ok(
            put(
                "/api/units/eduk/catalog/material/${material.id}",
                body + ("isIntermediateProduct" to intermediateProduct) + ("active" to active),
            ),
        )
    }

    /** ADR 0027: a matéria-prima da ficha publicada de um produto intermediário vira produto intermediário e ganha a ficha dela; o custo desce por ela. */
    @Test fun aRawMaterialOfAPublishedIntermediateProductBecomesAnIntermediateProductWithItsOwnSheet() {
        assertEquals(1, publish())
        register(paint, true)
        assertEquals(true, catalog.get(group, paint.id, Kind.MATERIAL).value.isIntermediateProduct)
        assertEquals(listOf(painted.id), compositions.nested(group, setOf(painted.id)).map { it.itemId })
        val pigment = item(Kind.MATERIAL, "Pigmento", liter)
        assertEquals("1", ok(publishing(paint, line(pigment, "1"))))
        assertEquals(setOf(painted.id, paint.id), compositions.nested(group, setOf(painted.id)).map { it.itemId }.toSet())
    }

    /** Os insumos da ficha publicada e o produto intermediário dono dela guardam a unidade: o custo por unidade sai dela. */
    @Test fun aPublishedIntermediateProductAndItsInputsKeepTheirUnits() {
        val kept = "Este material já está em ficha publicada ou tem preço nesta unidade. Para usar outra unidade, cadastre um material novo"
        assertEquals(1, publish())
        for (material in listOf(painted, paint)) {
            val other = if (material == paint) plate else liter
            val read = mapOf("revision" to material.revision, "categoryId" to material.value.categoryId)
            val body = read + mapOf("code" to material.value.code, "name" to material.value.name, "unitId" to other.id)
            refused(put("/api/units/eduk/catalog/material/${material.id}", body), 409, kept)
        }
    }

    /**
     * ADR 0027: sem limite de níveis, só o ciclo é recusado, direto ou por outra ficha. A trava conta também a ficha guardada do
     * cadastro inativo e a do produto intermediário que voltou a matéria-prima: reativado, ou reclassificado, ele fecharia o ciclo.
     */
    @Test fun onlyASheetThatClosesACycleIsRefused() {
        val (green, striped) = listOf("Placa verde", "Placa listrada").map { item(Kind.MATERIAL, it, plate, intermediateProduct = true) }
        assertEquals(1, publish())
        assertEquals("1", ok(publishing(green, line(painted, "1"))))
        assertEquals("1", ok(publishing(striped, line(green, "1"), line(painted, "1"), line(raw, "1"))))
        assertEquals(3, compositions.nested(group, setOf(striped.id, raw.id)).size)
        val cycle = "A ficha forma um ciclo com outra ficha publicada"
        refused(publishing(green, line(striped, "1")), 409, cycle)
        refused(publishing(painted, line(raw, "1"), line(striped, "1")), 409, cycle)
        register(green, true, active = false)
        refused(publishing(painted, line(striped, "1")), 409, cycle)
        register(green, false)
        refused(publishing(painted, line(striped, "1")), 409, cycle)
        refused(publishing(painted, line(green, "1")), 409, cycle)
        // A listrada deixa de levar a verde e a branca: nada mais volta para a branca por ela.
        register(green, true)
        assertEquals("2", ok(publishing(striped, line(raw, "1"))))
        assertEquals("2", ok(publishing(painted, line(striped, "1"))))
        assertEquals("[1,2]", read("$path/versions").toString())
    }

    /**
     * Lacuna inversa (Fase 4): o produto intermediário que volta a matéria-prima guarda a ficha publicada, sem uso. Custos não o custeia por
     * ela, e Compras não o marca calculado: aceita o preço digitado. Voltando a produto intermediário, sem recusa nova, a ficha vale de novo.
     */
    @Test fun anIntermediateProductReclassifiedAsRawKeepsItsSheetStoredButUnused() {
        assertEquals(1, publish())
        val catalogPath = "/api/units/eduk/catalog/material/${painted.id}"
        val body = with(painted.value) { mapOf("code" to code, "name" to name, "categoryId" to categoryId, "unitId" to plate.id) }
        ok(put(catalogPath, body + ("isIntermediateProduct" to false)))
        assertEquals(emptyMap<UUID, Any>(), compositions.compositions(group, setOf(painted.id)))
        refused(mvc.get("/api/units/eduk/costs/items/${painted.id}?method=last") { with(actor) }, 404, "Ficha publicada ausente")
        val typed = mapOf("unitId" to painted.value.unitId, "unitPrice" to "50")
        val price = json.readTree(ok(put("/api/units/eduk/purchases/prices/${painted.id}", typed)))
        assertEquals("typed", price["source"].stringValue())
        ok(put(catalogPath, body + ("isIntermediateProduct" to true)))
        assertEquals(setOf(painted.id), compositions.compositions(group, setOf(painted.id)).keys)
        assertEquals("[1]", read("$path/versions").toString())
    }

    /**
     * Defeito 16 do manual: Compras registra só matéria-prima. O produto intermediário continua na lista de Compras, que nomeia as compras
     * antigas dele no histórico, mas sem aceitar compra; a compra dele é recusada.
     */
    @Test fun purchasesTakeOnlyRawMaterials() {
        val materials = listOf(raw, painted)
        val listed = read("/api/units/eduk/purchases/materials").associate { it["id"].stringValue() to it["canReceive"].booleanValue() }
        assertEquals(listOf(true, false), materials.map { listed[it.id.toString()] })
        fun purchase(material: Item) = put(
            "/api/units/eduk/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to material.id,
                "unitId" to plate.id,
                "quantity" to "2",
                "amount" to "20",
                "date" to "2026-01-05",
                "supplier" to "Madeireira",
            ),
        )
        refused(purchase(painted), 400, INTERMEDIATE_PRODUCT_PURCHASE)
        ok(purchase(raw))
    }

    /** A ficha antiga de produto, com destino, produz até a matéria-prima de um produto intermediário; só o ciclo com a ficha dele é recusado. */
    @Test fun anOldProductSheetProducesAnInputOfAnIntermediateProductButClosesNoCycle() {
        assertEquals(1, publish())
        val product = item(Kind.PRODUCT, "Placa cortada")
        val scrap = PieceLine(item(Kind.PART, "Retalho").id, 1, listOf(RouteStep("Corte")))
        fun publishing(consumed: List<MaterialLine>): ResultActionsDsl {
            val draft = sheets.create(group, product.id, Sheet(listOf(scrap), consumed, StockOutput(raw.id, plate.id)))
            return post("/api/units/eduk/products/${product.id}/drafts/${draft.id}/publication", RevisionRequest(draft.revision))
        }
        val closing = listOf(MaterialLine(painted.id, plate.id, BigDecimal.ONE))
        refused(publishing(closing), 409, "A ficha forma um ciclo com outra ficha publicada")
        assertEquals("1", ok(publishing(emptyList())))
    }
}
