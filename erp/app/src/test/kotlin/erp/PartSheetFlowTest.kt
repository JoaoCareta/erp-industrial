package erp

import erp.engineering.adapters.web.RevisionRequest
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetKind
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartDraft
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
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

/**
 * Composição, 3.2: a ficha da peça usa as tabelas da ficha do produto, e nenhuma leitura de produto, do estoque ou da Nova OS
 * a enxerga. Os cadastros nascem dentro da transação de cada teste (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PartSheetFlowTest @Autowired constructor(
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

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val gram by lazy { item(Kind.UNIT, "G") }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }
    private val glue by lazy { item(Kind.MATERIAL, "Cola", gram) }
    private val chalet by lazy { item(Kind.PART, "Chalé") }
    private val path by lazy { "/api/units/eduk/parts/${chalet.id}" }

    /** O Chalé do plano: a placa pintada, 33 peças por placa, 57 min a cada 66 peças, e cola na montagem. */
    private val sheet by lazy {
        PartSheet(
            listOf(yieldInput(painted, 33), PartInput(glue.id, gram.id, "0.5".toBigDecimal(), "Montagem")),
            listOf(cutStep(57.toBigDecimal(), 66), RouteStep("Montagem")),
            mapOf("Montagem" to "0.4".toBigDecimal()),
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
    private fun edit(revision: Int, sheet: PartSheet) = mapOf("revision" to revision, "sheet" to sheet)
    private fun read(path: String): JsonNode = json.readTree(
        mvc.get(path) { with(actor) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )
    private fun ok(result: ResultActionsDsl): String = result.andExpect { status { isOk() } }.andReturn().response.contentAsString
    private fun refused(result: ResultActionsDsl, status: Int, message: String) = result.andExpect {
        status { isEqualTo(status) }
        jsonPath("$.error") { value(Text.sentence(message)) }
    }
    private fun create(): PartDraft = json.readValue(ok(post("$path/drafts", sheet)))
    private fun kind(table: String, id: UUID) =
        db.one("select json_value(body,'$.kind') from $table where ${if (table == "draft") "id" else "draft_id"}=?", String::class.java, id)

    @Test fun aPartSheetIsDraftedEditedAndPublishedOnce() {
        assertTrue(read("$path/draft")["draft"].isNull)
        val created = create()
        assertEquals("part", kind("draft", created.id))
        val edited = sheet.copy(stageMinutes = mapOf("Montagem" to "0.75".toBigDecimal()))
        val saved: PartDraft = json.readValue(ok(put("$path/drafts/${created.id}", edit(1, edited))))
        assertEquals(2, saved.revision)
        refused(put("$path/drafts/${created.id}", edit(1, sheet)), 409, "O rascunho foi alterado ou já publicado")
        val open = read("$path/draft")["draft"]
        assertFalse(read("$path/draft")["savedAt"].isNull)
        assertEquals(created.id.toString(), open["id"].stringValue())
        val (board, drop) = open["sheet"]["inputs"].toList()
        assertEquals(listOf(33, 2), listOf("piecesPerUnit", "unitsPerCycle").map { board[it].intValue() })
        assertTrue(board["perPiece"].isNull && board["step"].isNull)
        assertEquals(0, "0.5".toBigDecimal().compareTo(drop["perPiece"].decimalValue()))
        assertEquals("Montagem", drop["step"].stringValue())
        refused(post("$path/drafts/${created.id}/publication", RevisionRequest(1)), 409, "O rascunho foi alterado")
        repeat(2) { assertEquals("1", ok(post("$path/drafts/${created.id}/publication", RevisionRequest(2)))) }
        assertEquals("part", kind("publication", created.id))
        assertTrue(read("$path/draft")["draft"].isNull)
        assertEquals("[1]", read("$path/versions").toString())
        val version = read("$path/versions/1")
        assertEquals("part", version["kind"].stringValue())
        assertEquals(1, version["version"].intValue())
        assertEquals("Chalé", version["part"]["value"]["name"].stringValue())
        assertEquals("Placa branca pintada", version["materials"][0]["material"]["value"]["name"].stringValue())
        assertEquals(33, version["sheet"]["inputs"][0]["piecesPerUnit"].intValue())
        assertEquals(0, "0.75".toBigDecimal().compareTo(version["sheet"]["stageMinutes"]["Montagem"].decimalValue()))
        mvc.get("$path/versions/2") { with(actor) }.andExpect { status { isNotFound() } }
    }

    /** Achado 1 do manual: o rascunho que a publicação recusou se exclui na revisão que a pessoa viu; o publicado, não. */
    @Test fun aRefusedPartDraftCanBeRemoved() {
        fun remove(id: UUID, revision: Int) = mvc.delete("$path/drafts/$id?revision=$revision") { with(actor) }
        val steps = listOf(RouteStep("Montagem"), RouteStep("Verniz"))
        val refused: PartDraft = json.readValue(ok(post("$path/drafts", sheet.copy(steps = steps))))
        refused(post("$path/drafts/${refused.id}/publication", RevisionRequest(1)), 409, "Escolha o setor da etapa Verniz")
        refused(remove(refused.id, 2), 409, "O rascunho foi alterado ou já publicado")
        remove(refused.id, 1).andExpect { status { isNoContent() } }
        assertTrue(read("$path/draft")["draft"].isNull)
        remove(refused.id, 1).andExpect { status { isNotFound() } }
        val published = create()
        ok(post("$path/drafts/${published.id}/publication", RevisionRequest(1)))
        refused(remove(published.id, 1), 409, "O rascunho foi alterado ou já publicado")
    }

    /**
     * Decisão D3: a ficha da peça só publica com o setor de cada etapa, como a do produto. O rascunho grava; a publicação
     * recusa a etapa sem setor conhecido. A etapa em texto acha o setor pelo nome.
     */
    @Test fun aPartSheetPublishesOnlyWithTheSectorOfEachStep() {
        val unknown = sheet.copy(steps = listOf(RouteStep("Corte Laser"), RouteStep("Montagem"), RouteStep("Serigrafia")))
        val draft: PartDraft = json.readValue(ok(post("$path/drafts", unknown)))
        refused(post("$path/drafts/${draft.id}/publication", RevisionRequest(1)), 409, "Escolha o setor da etapa Serigrafia")
        val chosen = unknown.copy(steps = unknown.steps.dropLast(1) + RouteStep("Serigrafia", "pintura"))
        ok(put("$path/drafts/${draft.id}", edit(1, chosen)))
        assertEquals("1", ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(2))))
    }

    /** Insumo é matéria-prima ou produto intermediário do cadastro, na unidade dele; a ficha é só do cadastro de peça. */
    @Test fun onlyMaterialsOfTheRegistrationGoIntoThePart() {
        for (other in listOf(item(Kind.PART, "Telhado"), item(Kind.PRODUCT, "Vila"))) {
            val wrong = sheet.copy(inputs = listOf(PartInput(other.id, gram.id, BigDecimal.ONE)))
            refused(post("$path/drafts", wrong), 404, "Cadastro ausente: material")
        }
        val wrongUnit = sheet.copy(inputs = listOf(PartInput(glue.id, plate.id, BigDecimal.ONE)))
        refused(post("$path/drafts", wrongUnit), 400, "Insumo 1: confira a unidade")
        refused(post("$path/drafts", sheet.copy(steps = emptyList(), stageMinutes = emptyMap())), 400, "Inclua de 1 a 50 etapas")
        for (other in listOf(painted, item(Kind.PRODUCT, "Casinha"))) {
            refused(post("/api/units/eduk/parts/${other.id}/drafts", sheet), 404, "Cadastro ausente: peça")
        }
        val draft = create()
        val other = item(Kind.PART, "Outra peça")
        refused(put("/api/units/eduk/parts/${other.id}/drafts/${draft.id}", edit(1, sheet)), 404, "Rascunho ausente")
        mvc.post("$path/drafts") {
            with(leader)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(sheet)
        }.andExpect { status { isForbidden() } }
        mvc.get("/api/units/birigui/parts/${chalet.id}/versions") { with(actor) }.andExpect { status { isForbidden() } }
    }

    /**
     * ADR 0016: a ficha da peça que a pessoa envia tem no máximo duas casas, no rascunho novo e na edição; a quantidade por peça,
     * quatro (ADR 0018).
     */
    @Test fun aPartSheetTakesTwoPlacesAndFourInTheQuantityPerPiece() {
        val typed = "Informe no máximo 2 casas decimais"
        fun drop(perPiece: String) =
            sheet.copy(inputs = listOf(sheet.inputs.first(), PartInput(glue.id, gram.id, perPiece.toBigDecimal(), "Montagem")))
        refused(post("$path/drafts", drop("0.00375")), 400, "Informe no máximo 4 casas decimais")
        val draft: PartDraft = json.readValue(ok(post("$path/drafts", drop("0.0037"))))
        val precise = drop("0.0037").copy(stageMinutes = mapOf("Montagem" to "0.125".toBigDecimal()))
        refused(put("$path/drafts/${draft.id}", edit(1, precise)), 400, typed)
    }

    /**
     * ADR 0023: a aba aberta desde antes manda a ficha com o bloco do laser e o servidor a grava já nos campos do cliente, com a
     * mesma composição. A versão publicada com o corpo antigo sai como foi gravada e vale a mesma conta.
     */
    @Test fun aSheetWithTheOldLaserBlockBecomesTheFieldsOfTheClient() {
        val old = mapOf(
            "inputs" to listOf(mapOf("materialId" to painted.id, "unitId" to plate.id, "perPiece" to null, "plate" to true)),
            "steps" to listOf("Montagem", mapOf("name" to "Chapa", "sectorId" to "corte-laser", "cutting" to true)),
            "thicknessMm" to "2.5".toBigDecimal(),
            "piecesPerPlate" to 33,
            "minutesPerCut" to 57,
        )
        val draft: PartDraft = json.readValue(ok(post("$path/drafts", old)))
        val thickness = StepParameter(ParameterKind.NUMBER, "Espessura (mm)", value = "2.5".toBigDecimal())
        val chapa = cutStep(57.toBigDecimal(), 66, "Chapa")
            .let { it.copy(sectorId = "corte-laser", parameters = it.parameters + thickness) }
        val current = PartSheet(listOf(yieldInput(painted, 33).copy(step = "Chapa")), listOf(RouteStep("Montagem"), chapa))
        assertEquals(current, draft.sheet)
        ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(1)))
        val translated = compositions.composition(group, chalet.id, null)
        // A V2 como ela está em produção: o corpo com o bloco, que a publicação imutável guarda para sempre.
        val stored: PartDraft = json.readValue(ok(post("$path/drafts", old)))
        db.update(
            """insert into publication(product_id,version,draft_id,actor,body)
            select product_id,2,?,actor,json_set(body,'$.version',2,'$.sheet',json_compact(?)) from publication where draft_id=?""",
            stored.id.toString(),
            json.writeValueAsString(old),
            draft.id.toString(),
        )
        assertEquals(json.valueToTree<JsonNode>(old).toString(), read("$path/versions/2")["sheet"].toString())
        val legacy = compositions.composition(group, chalet.id, null)
        assertEquals(translated.copy(version = 2), legacy)
        val board = Quantity.of(BigDecimal.ONE.divide(33.toBigDecimal(), MathContext.DECIMAL128))
        val cut = Quantity.of(57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128))
        assertEquals(listOf(board, cut), listOf(translated.inputs.single().perUnit, translated.stageMinutes.getValue("Chapa")))
    }

    /** O tempo por ciclo e o rendimento vão e voltam pela API, e o servidor recusa o "a cada" zero, com vírgula ou em texto. */
    @Test fun theTimePerCycleAndTheYieldTravelAndRefuseWhatIsNotAWholeNumber() {
        fun body(every: Any?, pieces: Any? = 237) = mapOf(
            "inputs" to listOf(mapOf("materialId" to painted.id, "unitId" to plate.id, "piecesPerUnit" to pieces, "unitsPerCycle" to 2)),
            "steps" to listOf(
                mapOf(
                    "name" to "Corte Laser",
                    "parameters" to listOf(mapOf("kind" to "time", "name" to "Tempo de corte", "minutes" to 120, "every" to every)),
                ),
            ),
        )
        ok(post("$path/drafts", body(474)))
        val saved = read("$path/draft")["draft"]["sheet"]
        assertEquals(474, saved["steps"][0]["parameters"][0]["every"].intValue())
        assertEquals(listOf(237, 2), listOf("piecesPerUnit", "unitsPerCycle").map { saved["inputs"][0][it].intValue() })
        refused(post("$path/drafts", body(0)), 400, "Peça: em a cada, use de 1 a 100000 na etapa Corte Laser")
        refused(post("$path/drafts", body(474, 0)), 400, "Insumo 1: o rendimento vai de 1 a 100000 peças")
        for (wrong in listOf(4.5, "muitas")) {
            post("$path/drafts", body(wrong)).andExpect { status { isBadRequest() } }
            post("$path/drafts", body(474, wrong)).andExpect { status { isBadRequest() } }
        }
    }

    /** O produto Vila, com o Chalé na ficha de kit, e o Chalé com a ficha dele publicada, para as leituras abaixo. */
    private fun publishBoth(): Item {
        val product = item(Kind.PRODUCT, "Vila")
        val kit = sheets.create(group, product.id, Sheet(listOf(PieceLine(chalet.id, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publish(group, product.id, kit.id, kit.revision, Actor("teste", "Direção"), PlantId("eduk"))
        val draft = create()
        assertEquals("1", ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(draft.revision))))
        return product
    }

    /** A Nova OS lista os produtos publicados (`ProductionCatalog.products`): a peça com ficha não entra nela. */
    @Test fun thePartIsNotAProductOfTheNewOrder() {
        val product = publishBoth()
        val listed = read("/api/units/eduk/production-orders/products").toList().map { it["productId"].stringValue() }
        assertTrue(product.id.toString() in listed)
        assertFalse(chalet.id.toString() in listed)
        assertEquals(listOf(product.id), production.products(group).map { it.productId }.filter { it in setOf(product.id, chalet.id) })
        assertTrue(production.kitSheets(group).none { it.product.productId == chalet.id })
        val versions = setOf(SheetVersion(chalet.id, 1), SheetVersion(product.id, 1))
        assertEquals(listOf(product.id), production.sheets(group, versions).map { it.product.productId })
        assertThrows<DomainError.NotFound> { production.sheet(group, chalet.id, 1) }
    }

    /**
     * As rotas da ficha do produto não mostram a ficha da peça. O estoque lê os insumos dela como da peça, sem saída
     * (composição, 4.9), e não a trata como acabado nem como produto intermediário.
     */
    @Test fun theProductReadingsDoNotShowAPartSheet() {
        publishBoth()
        assertEquals("[]", read("/api/units/eduk/products/${chalet.id}/versions").toString())
        mvc.get("/api/units/eduk/products/${chalet.id}/versions/1") { with(actor) }.andExpect { status { isNotFound() } }
        val uses = stock.materialUses(group).filter { it.parent.id == chalet.id }
        assertEquals(setOf(painted.id, glue.id), uses.map { it.input.id }.toSet())
        assertTrue(uses.all { it.sheet == SheetKind.PART && it.output == null })
        assertTrue(stock.finishedProducts(group, emptySet()).none { it.id == chalet.id })
        assertFalse(chalet.id in stock.intermediateProducts(group))
    }

    /** O insumo da ficha da peça, em rascunho ou publicado, não sai do cadastro (`mentions`). */
    @Test fun anInputOfAPartSheetStaysInTheCatalog() {
        val draft = create()
        val deleting = { mvc.delete("/api/units/eduk/catalog/material/${glue.id}") { with(actor) } }
        refused(
            deleting(),
            409,
            "Cola-$code está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo",
        )
        ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(draft.revision)))
        refused(
            deleting(),
            409,
            "Cola-$code está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo",
        )
    }

    /**
     * Composição, 3.3: a porta entrega a última ficha publicada da peça como a do produto intermediário, por peça: a placa que rende
     * 33 peças é a fração 1/33, sem arredondar, e o corte leva os 57 minutos ÷ as 66 peças do ciclo.
     */
    @Test fun theCompositionOfAPartIsItsLastPublishedSheetPerPiece() {
        val draft = create()
        ok(post("$path/drafts/${draft.id}/publication", RevisionRequest(draft.revision)))
        val composition = compositions.compositions(group, setOf(chalet.id, glue.id)).values.single()
        assertEquals(chalet.id, composition.itemId)
        assertEquals(1, composition.version)
        val share = Quantity.of(BigDecimal.ONE.divide(33.toBigDecimal(), MathContext.DECIMAL128))
        val board = CompositionInput(painted.id, painted.value.code, "Placa branca pintada", plate.id, plate.value.code, share)
        val drop = CompositionInput(glue.id, glue.value.code, "Cola", gram.id, gram.value.code, Quantity.of("0.5".toBigDecimal()))
        assertEquals(listOf(board, drop), composition.inputs)
        val cut = Quantity.of(57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128))
        assertEquals(mapOf("Corte Laser" to cut, "Montagem" to Quantity.of("0.4".toBigDecimal())), composition.stageMinutes)
        val saved = create()
        val edited = sheet.copy(inputs = listOf(yieldInput(painted, 30), sheet.inputs.last()))
        ok(put("$path/drafts/${saved.id}", edit(1, edited)))
        val thirty = Quantity.of(BigDecimal.ONE.divide(30.toBigDecimal(), MathContext.DECIMAL128))
        assertEquals(thirty, compositions.composition(group, chalet.id, saved.id).inputs[0].perUnit)
    }
}
