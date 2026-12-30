package erp

import erp.engineering.adapters.web.EditRequest
import erp.engineering.adapters.web.RevisionRequest
import erp.engineering.api.ProductionCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.hamcrest.Matchers.endsWith
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.convertValue
import tools.jackson.module.kotlin.readValue
import java.time.Duration
import java.time.Instant
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class EngineeringTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val db: JdbcTemplate,
    val published: ProductionCatalog,
) {
    val actor = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    fun post(path: String, body: Any): String = mvc.post("/api/units/eduk/$path") {
        with(actor)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andExpect { status { isOk() } }.andReturn().response.contentAsString
    fun put(path: String, body: Any) = mvc.put("/api/units/eduk/$path") {
        with(actor)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andExpect { status { isOk() } }
    fun item(kind: Kind, value: ItemInput = ItemInput(kind.key, kind.key)): Item = json.readValue(post("catalog/$kind", value))

    /** Salva [value] no cadastro [item], sobre a revisão em que ele foi lido. */
    private fun update(item: Item, value: ItemInput) =
        put("catalog/${item.kind}/${item.id}", json.convertValue<Map<String, Any?>>(value) + ("revision" to item.revision))

    @Test fun materialCanBeClassifiedBeforeItHasAProductionSheet() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("PL", "Placa", "contagem"))
        val input = mapOf("code" to "UF", "name" to "Placa 2,5 mm branca UF", "categoryId" to category.id, "unitId" to unit.id)
        val material = json.readTree(post("catalog/material", input))
        assertFalse(material["value"]["isIntermediateProduct"].booleanValue())
        val path = "catalog/material/${material["id"].stringValue()}"
        put(path, input + mapOf("isIntermediateProduct" to true, "revision" to 1))
            .andExpect { jsonPath("$.value.isIntermediateProduct") { value(true) } }
        // Older clients update the description without sending a classification.
        put(path, input + mapOf("name" to "Placa pintada", "revision" to 2))
            .andExpect { jsonPath("$.value.isIntermediateProduct") { value(true) } }
        put(path, input + mapOf("isIntermediateProduct" to false, "revision" to 3))
            .andExpect { jsonPath("$.value.isIntermediateProduct") { value(false) } }
        mvc.post("/api/units/eduk/catalog/product") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code":"PA","name":"Quadro","isIntermediateProduct":true}"""
        }.andExpect { status { isBadRequest() } }
    }

    private fun publishRequest(product: Item, sheet: Sheet) = mvc.post("/api/units/eduk/products/${product.id}/drafts") {
        with(actor)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(sheet)
    }.andReturn().response.contentAsString.let { json.readValue<Draft>(it) }.let { draft ->
        mvc.post("/api/units/eduk/products/${product.id}/drafts/${draft.id}/publication") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(RevisionRequest(draft.revision))
        }
    }

    private fun stocked(): Pair<Item, Item> {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("LT", "Litro", "contagem"))
        return item(Kind.MATERIAL, ItemInput("TNT", "Tinta", categoryId = category.id, unitId = unit.id)) to unit
    }

    private fun paint(material: Item, unit: Item, quantity: String) =
        StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = material.id, unitId = unit.id, quantity = quantity.toBigDecimal())

    /** Etapas 3: a versão publicada leva setor e parâmetros das etapas, o roteiro do produto e a tinta somada. */
    @Test fun publishesStepsWithSectorParametersAndProductRoute() {
        val (material, unit) = stocked()
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        val time = StepParameter(ParameterKind.TIME, "Secagem", minutes = 2.toBigDecimal())
        val painting = RouteStep("Pintura", "pintura", listOf(time, paint(material, unit, "0.1")))
        val packing = RouteStep("Embalagem", "montagem", listOf(StepParameter(ParameterKind.TIME, "Caixa", minutes = 3.toBigDecimal())))
        val sheet = Sheet(listOf(PieceLine(part.id, 1, listOf(painting))), emptyList(), productSteps = listOf(packing))
        publishRequest(product, sheet).andExpect { status { isOk() } }
        val version = published.sheet(GroupId("mundo-eduk"), product.id, 1)
        assertEquals(listOf(painting), version.pieces.single().steps)
        assertEquals(listOf(packing), version.productSteps)
        assertEquals(listOf("Pintura", "Embalagem"), version.steps())
        assertEquals(0, 3.toBigDecimal().compareTo(version.stageMinutes.getValue("Embalagem").value))
        assertEquals(0, "0.1".toBigDecimal().compareTo(version.materials.single().perKit.value))
        assertEquals(material.id, version.materials.single().materialId)
    }

    @Test fun refusesToPublishAStepWithoutAKnownSector() {
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        publishRequest(product, Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("Furação")))), emptyList())).andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("Escolha o setor da etapa Furação.") }
        }
        val other = item(Kind.PRODUCT, ItemInput("OUTRO", "Outro"))
        publishRequest(other, Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("Furação", "inexistente")))), emptyList()))
            .andExpect { status { isConflict() } }
    }

    @Test fun legacyStepNamedAfterASectorStillPublishes() {
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        publishRequest(product, Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("Pintura")))), emptyList()))
            .andExpect { status { isOk() } }
    }

    /** Uma etapa sem nome (objeto sem `name` ou um número) é recusada com a mensagem da regra, nunca um erro 500. */
    @Test fun aStepWithoutNameIsABadRequest() {
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        val valid = json.writeValueAsString(Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("Corte", "corte")))), emptyList()))
        for (step in listOf("""{"sectorId":"corte"}""", "7")) {
            val node = json.readTree(valid) as ObjectNode
            (node["pieces"][0]["steps"] as ArrayNode).set(0, json.readTree(step))
            mvc.post("/api/units/eduk/products/${product.id}/drafts") {
                with(actor)
                contentType = MediaType.APPLICATION_JSON
                content = node.toString()
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error") { value(endsWith("use nomes de etapa com até 80 caracteres.")) }
            }
        }
    }

    /** R4: o insumo de uma etapa conta nos usos do material, então um ciclo por parâmetro de etapa é recusado. */
    @Test fun aCycleThroughStepMaterialsIsRefused() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("LT", "Litro", "contagem"))
        fun material(code: String) = item(Kind.MATERIAL, ItemInput(code, code, categoryId = category.id, unitId = unit.id))
        val (outA, outB) = material("SAIDA-A") to material("SAIDA-B")
        val part = item(Kind.PART)
        val (a, b) = item(Kind.PRODUCT, ItemInput("PA", "A")) to item(Kind.PRODUCT, ItemInput("PB", "B"))
        fun sheet(consumes: Item, produces: Item) = Sheet(
            listOf(PieceLine(part.id, 1, listOf(RouteStep("Pintura", "pintura", listOf(paint(consumes, unit, "1")))))),
            emptyList(),
            StockOutput(produces.id, unit.id),
        )
        publishRequest(a, sheet(outB, outA)).andExpect { status { isOk() } }
        publishRequest(b, sheet(outA, outB)).andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("A ficha forma um ciclo com outra ficha publicada.") }
        }
    }

    /** Sem estoque lançado, o material ainda troca de unidade; um id inexistente não vira cadastro novo. */
    @Test fun materialWithoutStockChangesUnitAndUnknownIdIsNotFound() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("UNT", "Unidade", "contagem"))
        val pair = item(Kind.UNIT, ItemInput("PRT", "Par", "contagem"))
        val input = ItemInput("FIOT", "Fio de nylon", categoryId = category.id, unitId = unit.id)
        val material = item(Kind.MATERIAL, input)
        val group = GroupId("mundo-eduk")
        assertEquals(pair.id, catalog.edit(group, Kind.MATERIAL, input.copy(unitId = pair.id), material.id).value.unitId)
        assertThrows<DomainError.NotFound> { catalog.save(group, Kind.MATERIAL, input, UUID.randomUUID()) }
    }

    /** O material citado só num rascunho ainda troca de unidade; o de uma ficha publicada, não: a versão guarda a quantidade nela. */
    @Test fun aMaterialInAPublishedSheetKeepsItsUnit() {
        val (material, unit) = stocked()
        val pair = item(Kind.UNIT, ItemInput("PRT", "Par", "contagem"))
        val group = GroupId("mundo-eduk")
        val product = item(Kind.PRODUCT)
        val painting = RouteStep("Pintura", "pintura", listOf(paint(material, unit, "0.1")))
        val sheet = Sheet(listOf(PieceLine(item(Kind.PART).id, 1, listOf(painting))), emptyList())
        post("products/${product.id}/drafts", sheet)
        for (other in listOf(pair, unit)) catalog.edit(group, Kind.MATERIAL, material.value.copy(unitId = other.id), material.id)
        publishRequest(product, sheet).andExpect { status { isOk() } }
        val refused = assertThrows<DomainError.Conflict> {
            catalog.edit(group, Kind.MATERIAL, material.value.copy(unitId = pair.id), material.id)
        }
        assertEquals(
            "Este material já está em ficha publicada ou tem preço nesta unidade. Para usar outra unidade, cadastre um material novo",
            refused.message,
        )
        catalog.edit(group, Kind.MATERIAL, material.value.copy(name = "Tinta fosca"), material.id)
    }

    /** Caracterização (0.6): salvar, publicar e excluir avisam o grupo; rascunho, recusa e repetição não avisam. */
    @Test fun catalogChangesPublishOneFactPerRecordedChange(events: ApplicationEvents) {
        val part = item(Kind.PART)
        update(part, part.value.copy(name = "renomeada"))
        val product = item(Kind.PRODUCT)
        val path = "products/${product.id}"
        val draft: Draft = json.readValue(
            post("$path/drafts", Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("corte")))), emptyList())),
        )
        mvc.post("/api/units/eduk/catalog/part") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code":"","name":"recusada"}"""
        }.andExpect { status { isBadRequest() } }
        assertEquals(3, events.stream(CatalogChanged::class.java).count())
        repeat(2) { assertEquals("1", post("$path/drafts/${draft.id}/publication", RevisionRequest(1))) }
        val spare = item(Kind.PART, ItemInput("SOBRA-FATO", "Peça sem uso"))
        mvc.delete("/api/units/eduk/catalog/part/${spare.id}") { with(actor) }.andExpect { status { isNoContent() } }
        assertEquals(List(6) { GroupId("mundo-eduk") }, events.stream(CatalogChanged::class.java).map { it.group }.toList())
    }

    /** Duas pessoas com o mesmo cadastro aberto: a segunda a salvar é avisada e nada do que a primeira gravou se perde. */
    @Test fun theSecondEditOfTheSameItemRevisionIsRefused() {
        val id = item(Kind.PRODUCT).id
        fun edit(name: String, revision: Int?) = mvc.put("/api/units/eduk/catalog/product/$id") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("code" to "PA", "name" to name, "revision" to revision))
        }
        edit("Quadro azul", 1).andExpect { status { isOk() } }
        for (stale in listOf(1, null)) {
            edit("Quadro verde", stale).andExpect {
                status { isConflict() }
                jsonPath("$.error") { value("Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.") }
            }
        }
        mvc.get("/api/units/eduk/catalog/product") { with(actor) }.andExpect {
            jsonPath("$[?(@.id=='$id')].value.name") { value("Quadro azul") }
            jsonPath("$[?(@.id=='$id')].revision") { value(2) }
        }
        edit("Quadro verde", 2).andExpect { status { isOk() } }
    }

    /** Só o administrador do grupo exclui, e só o que nada usa: ficha, estoque ou outro cadastro barram com 409. */
    @Test fun administratorRemovesOnlyUnusedItems() {
        val remove = { path: String, who: RequestPostProcessor ->
            mvc.delete("/api/units/eduk/catalog/$path") { with(who) }
        }
        val leader = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000001").issuer(System.getenv("OIDC_ISSUER")) }
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("PL", "Placa", "contagem"))
        val material = item(Kind.MATERIAL, ItemInput("MAD", "Madeira", categoryId = category.id, unitId = unit.id))
        val product = item(Kind.PRODUCT)
        val part = item(Kind.PART)
        post("products/${product.id}/drafts", Sheet(listOf(PieceLine(part.id, 1, listOf(RouteStep("corte")))), emptyList()))
        val spare = item(Kind.PART, ItemInput("SOBRA", "Peça sem uso"))

        remove("part/${spare.id}", leader).andExpect { status { isForbidden() } }
        remove("part/${part.id}", actor).andExpect {
            status { isConflict() }
            jsonPath("$.error") {
                value("part está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo.")
            }
        }
        remove("category/${category.id}", actor).andExpect {
            status { isConflict() }
            jsonPath("$.error") { value("category já foi usado em outros registros. Desative o cadastro em vez de excluí-lo.") }
        }
        remove("unit/${spare.id}", actor).andExpect { status { isNotFound() } }
        val before = db.one("select count(*) from access_audit where action='engineering.catalog.remove'", Int::class.java)
        remove("part/${spare.id}", actor).andExpect { status { isNoContent() } }
        remove("part/${spare.id}", actor).andExpect { status { isNotFound() } }
        assertNull(catalog.list(GroupId("mundo-eduk"), Kind.PART).find { it.id == spare.id })
        assertEquals(before + 1, db.one("select count(*) from access_audit where action='engineering.catalog.remove'", Int::class.java))
        remove("material/${material.id}", actor).andExpect { status { isNoContent() } }
        remove("category/${category.id}", actor).andExpect { status { isNoContent() } }
    }

    @Test fun preservesPublishedVersions() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("pl", "Placa", "contagem"))
        val material = item(Kind.MATERIAL, ItemInput("md", "Madeira", categoryId = category.id, unitId = unit.id))
        val product = item(Kind.PRODUCT)
        val part = item(Kind.PART)
        val path = "products/${product.id}"
        val first =
            Sheet(
                listOf(PieceLine(part.id, 2, listOf(RouteStep("corte"), RouteStep("pintura")))),
                listOf(MaterialLine(material.id, unit.id, "0.50".toBigDecimal())),
            )
        val second = Sheet(
            listOf(
                PieceLine(part.id, 4, listOf(cutStep(5.toBigDecimal(), 40, "corte"), RouteStep("lixa", "pintura"), RouteStep("pintura"))),
            ),
            listOf(MaterialLine(material.id, unit.id, "0.75".toBigDecimal())),
        )
        val d1: Draft = json.readValue(post("$path/drafts", first))
        assertEquals("1", post("$path/drafts/${d1.id}/publication", RevisionRequest(1)))
        assertEquals("1", post("$path/drafts/${d1.id}/publication", RevisionRequest(1)))
        assertThrows<DomainError> { sheets.edit(GroupId("mundo-eduk"), product.id, d1.id, 1, second) }
        val d2: Draft = json.readValue(post("$path/drafts", first))
        assertThrows<DomainError> { sheets.edit(GroupId("mundo-eduk"), product.id, d2.id, 9, second) }
        put("$path/drafts/${d2.id}", EditRequest(1, second))
        assertThrows<DomainError> { sheets.publishIn(db, "eduk", GroupId("mundo-eduk"), product.id, d2, 1, Actor("teste", "admin")) }
        assertEquals("2", post("$path/drafts/${d2.id}/publication", RevisionRequest(2)))
        update(part, part.value.copy(name = "renomeada"))
        update(material, material.value.copy(active = false))
        mvc.get("/api/units/eduk/catalog/part") { with(actor) }.andExpect { jsonPath("$[0].value.name") { value("renomeada") } }
        // A rota aceita só a chave do contrato: nem o nome da constante Kotlin nem um tipo desconhecido.
        for (kind in listOf("PART", "peca")) {
            mvc.get("/api/units/eduk/catalog/$kind") { with(actor) }.andExpect { status { isBadRequest() } }
        }
        mvc.get("/api/units/eduk/$path/versions") { with(actor) }.andExpect { content { json("[1,2]") } }
        for ((version, expected) in listOf(first, second).withIndex()) {
            val result = mvc.get("/api/units/eduk/$path/versions/${version + 1}") { with(actor) }.andExpect {
                status { isOk() }
                jsonPath("$.parts[0].value.name") { value("part") }
                // A revisão é do cadastro vivo: a cópia da versão publicada não a leva (ADR 0043).
                jsonPath("$.parts[0].revision") { doesNotExist() }
            }.andReturn().response.contentAsString
            val actual = json.treeToValue(json.readTree(result)["sheet"], Sheet::class.java)
            assertEquals(expected.pieces, actual.pieces)
            assertEquals(0, expected.materials.single().quantity.compareTo(actual.materials.single().quantity))
        }
    }

    /** C11: o rascunho em aberto mais recente volta depois de recarregar e pode ser excluído; o publicado não. */
    @Test fun theOpenDraftIsReadBackAndCanBeRemoved() {
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        val path = "products/${product.id}"
        fun sheet(pieces: Int) = Sheet(listOf(PieceLine(part.id, pieces, listOf(RouteStep("corte")))), emptyList())
        fun open() = json.readTree(
            mvc.get("/api/units/eduk/$path/draft") { with(actor) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )
        fun current() = open()["draft"]
        fun savedAt() = Instant.parse(open()["savedAt"].stringValue())
        fun remove(id: UUID, revision: Int) = mvc.delete("/api/units/eduk/$path/drafts/$id?revision=$revision") { with(actor) }
        assertTrue(current().isNull && open()["savedAt"].isNull)
        val first: Draft = json.readValue(post("$path/drafts", sheet(1)))
        // A data de gravação, para a tela dizer que a ficha aberta é um rascunho salvo: a da última gravação, em UTC.
        val created = savedAt()
        assertTrue(Duration.between(created, Instant.now()).abs() < Duration.ofMinutes(5))
        put("$path/drafts/${first.id}", EditRequest(1, sheet(2)))
        assertTrue(savedAt() > created)
        assertEquals(Draft(first.id, 2, sheet(2)), json.treeToValue(current(), Draft::class.java))
        val second: Draft = json.readValue(post("$path/drafts", sheet(3)))
        assertEquals(second.id.toString(), current()["id"].stringValue())
        remove(second.id, 9).andExpect { status { isConflict() } }
        remove(second.id, 1).andExpect { status { isNoContent() } }
        remove(second.id, 1).andExpect { status { isNotFound() } }
        assertEquals(first.id.toString(), current()["id"].stringValue())
        assertEquals("1", post("$path/drafts/${first.id}/publication", RevisionRequest(2)))
        assertTrue(current().isNull)
        remove(first.id, 2).andExpect { status { isConflict() } }
        mvc.get("/api/units/birigui/$path/draft") { with(actor) }.andExpect { status { isForbidden() } }
        mvc.delete("/api/units/birigui/$path/drafts/${first.id}?revision=2") { with(actor) }.andExpect { status { isForbidden() } }
    }

    @Test fun stockReadsRequestedVersion() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("PL", "Placa", "contagem"))
        val material = item(Kind.MATERIAL, ItemInput("MAD", "Madeira", categoryId = category.id, unitId = unit.id))
        val part = item(Kind.PART)
        val product = item(Kind.PRODUCT)
        val path = "products/${product.id}"
        val quantities = listOf("0.50", "0.75")
        for (quantity in quantities) {
            val draft: Draft = json.readValue(
                post(
                    "$path/drafts",
                    Sheet(
                        listOf(PieceLine(part.id, 2, listOf(RouteStep("corte")))),
                        listOf(MaterialLine(material.id, unit.id, quantity.toBigDecimal())),
                    ),
                ),
            )
            post("$path/drafts/${draft.id}/publication", RevisionRequest(1))
        }
        update(material, material.value.copy(name = "Novo nome", active = false))
        update(unit, unit.value.copy(name = "Outra descrição"))
        for ((index, quantity) in quantities.withIndex()) {
            val version = index + 1
            val response = mvc.get("/api/units/eduk/$path/versions/$version") { with(actor) }
                .andExpect { status { isOk() } }.andReturn().response.contentAsString
            val snapshot = json.readTree(response)
            val line = snapshot["sheet"]["materials"].single()
            val copy = snapshot["materials"].single()
            assertEquals(version, snapshot["version"].intValue())
            assertEquals(material.id.toString(), line["materialId"].stringValue())
            assertEquals(unit.id.toString(), line["unitId"].stringValue())
            assertEquals(0, quantity.toBigDecimal().compareTo(line["quantity"].decimalValue()))
            assertEquals(line["materialId"], copy["material"]["id"])
            assertEquals(line["unitId"], copy["unit"]["id"])
            assertEquals("Madeira", copy["material"]["value"]["name"].stringValue())
            assertEquals("Placa", copy["unit"]["value"]["name"].stringValue())
        }
        mvc.get("/api/units/eduk/$path/versions/3") { with(actor) }.andExpect { status { isNotFound() } }
        mvc.get("/api/units/birigui/$path/versions/1") { with(actor) }.andExpect { status { isForbidden() } }
        val regional = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000006").issuer(System.getenv("OIDC_ISSUER")) }
        mvc.get("/api/units/birigui/$path/versions/1") { with(regional) }.andExpect { status { isNotFound() } }
    }

    /**
     * ADR 0016: a ficha que a pessoa envia tem no máximo duas casas em cada decimal, no rascunho novo e na edição, e a quantidade
     * de material, quatro (ADR 0018: 0,0037 GL de tinta); a ficha que o sistema grava (a republicação, a conversão) segue com a
     * precisão que já tinha.
     */
    @Test fun aDraftTakesTwoPlacesAndFourInTheMaterialQuantity() {
        val category = item(Kind.CATEGORY)
        val unit = item(Kind.UNIT, ItemInput("pl", "Placa", "contagem"))
        val material = item(Kind.MATERIAL, ItemInput("md", "Madeira", categoryId = category.id, unitId = unit.id))
        val product = item(Kind.PRODUCT)
        val part = item(Kind.PART)
        val path = "/api/units/eduk/products/${product.id}/drafts"
        fun sheet(quantity: String, minutes: String = "1.5"): Sheet {
            val time = StepParameter(ParameterKind.TIME, "Corte", minutes.toBigDecimal())
            val line = PieceLine(part.id, 1, listOf(RouteStep("corte", parameters = listOf(time))))
            return Sheet(listOf(line), listOf(MaterialLine(material.id, unit.id, quantity.toBigDecimal())))
        }
        fun send(request: MockHttpServletRequestDsl, body: Any) {
            request.with(actor)
            request.contentType = MediaType.APPLICATION_JSON
            request.content = json.writeValueAsString(body)
        }
        fun refused(result: ResultActionsDsl, message: String = "Informe no máximo 2 casas decimais.") = result.andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { value(message) }
        }
        refused(mvc.post(path) { send(this, sheet("0.00375")) }, "Informe no máximo 4 casas decimais.")
        val draft: Draft = json.readValue(post("products/${product.id}/drafts", sheet("0.0037")))
        refused(mvc.put("$path/${draft.id}") { send(this, EditRequest(1, sheet("0.0037", "1.125"))) })
        sheets.create(GroupId("mundo-eduk"), product.id, sheet("0.00375"))
    }

    @Test fun rejectsInvalidCatalogsAndDrafts() {
        val product = item(Kind.PRODUCT)
        val part = item(Kind.PART)
        val id = UUID.randomUUID()
        val line = PieceLine(part.id, 1, listOf(RouteStep("corte")))
        val sheet = Sheet(listOf(line), emptyList())
        for (bad in listOf(
            sheet.copy(pieces = emptyList()),
            sheet.copy(pieces = listOf(line, line)),
            sheet.copy(pieces = listOf(line.copy(quantity = 0))),
            sheet.copy(pieces = listOf(line.copy(steps = emptyList(), stageMinutes = mapOf("corte" to 1.toBigDecimal())))),
            sheet.copy(pieces = listOf(line.copy(steps = listOf(RouteStep(""))))),
            sheet.copy(pieces = listOf(line.copy(stageMinutes = mapOf("corte" to (-1).toBigDecimal())))),
        )) {
            assertThrows<DomainError> { sheets.create(GroupId("mundo-eduk"), product.id, bad) }
        }
        for (bad in listOf(
            ItemInput("", "n"),
            ItemInput("c", ""),
            ItemInput("c", "n", unitId = id),
            ItemInput("c", "n", categoryId = id),
        )) {
            assertThrows<DomainError> { catalog.save(GroupId("mundo-eduk"), Kind.PART, bad, null) }
        }
        assertThrows<DomainError> { catalog.save(GroupId("mundo-eduk"), Kind.UNIT, ItemInput("u", "u"), null) }
        assertThrows<DomainError> { catalog.save(GroupId("mundo-eduk"), Kind.MATERIAL, ItemInput("m", "m"), null) }
        val cat = item(Kind.CATEGORY)
        assertThrows<DomainError> { catalog.save(GroupId("mundo-eduk"), Kind.MATERIAL, ItemInput("m", "m", categoryId = cat.id), null) }
        val unit = item(Kind.UNIT, ItemInput("kg", "Quilo", "massa"))
        val m = item(Kind.MATERIAL, ItemInput("m", "m", unitId = unit.id, categoryId = cat.id))
        for (bad in listOf(MaterialLine(m.id, id, 1.toBigDecimal()), MaterialLine(m.id, unit.id, 0.toBigDecimal()))) {
            assertThrows<DomainError> { sheets.create(GroupId("mundo-eduk"), product.id, sheet.copy(materials = listOf(bad))) }
        }
        catalog.edit(GroupId("mundo-eduk"), Kind.PART, part.value.copy(active = false), part.id)
        assertThrows<DomainError> { sheets.create(GroupId("mundo-eduk"), product.id, sheet) }
        assertThrows<DomainError> { catalog.get(GroupId("mundo-eduk"), id, Kind.PRODUCT) }
        assertThrows<DomainError> { sheets.version(GroupId("mundo-eduk"), product.id, 1) }
        assertThrows<DomainError> { sheets.edit(GroupId("mundo-eduk"), product.id, id, 1, sheet) }
    }

    @Test fun theGroupCatalogNeedsAuthorityInEveryPlantOfTheGroup() {
        // P7.1: administrador só de Araçatuba não muda o catálogo que Birigui também usa.
        val manager = "00000000-0000-4000-8000-000000000007"
        db.update("insert into user_policy(plant_id,account_id,administrator) values('aracatuba',?,true)", manager)
        val token = jwt().jwt { it.subject(manager).issuer(System.getenv("OIDC_ISSUER")) }
        fun edits(expected: Boolean) = mvc.get("/api/me/context") { with(token) }.andExpect {
            jsonPath("$.units[?(@.id == 'aracatuba')].actions[?(@ == 'engineering.edit')]") {
                if (expected) isNotEmpty() else isEmpty()
            }
        }
        fun create(code: String) = mvc.post("/api/units/aracatuba/catalog/part") {
            with(token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code":"$code","name":"Peça do grupo"}"""
        }
        create("grupo-1").andExpect { status { isForbidden() } }
        edits(false)
        // Presente em Birigui, mas sem editar a engenharia lá: Araçatuba continua sem oferecer a edição.
        db.update("insert into user_policy(plant_id,account_id,administrator) values('birigui',?,false)", manager)
        edits(false)
        // Administrador em todas as unidades do grupo: é o administrador do grupo.
        db.update("update user_policy set administrator=true where plant_id='birigui' and account_id=?", manager)
        create("grupo-2").andExpect { status { isOk() } }
        edits(true)
    }

    @Test fun httpErrorsAndReadiness() {
        // Sem o segredo do diretório nos testes, a rota pública só diz "não pronto", sem detalhe.
        mvc.get("/api/ready").andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.ready") { value(false) }
            jsonPath("$.migrations") { doesNotExist() }
        }
        mvc.get("/api/ready/detail").andExpect { status { isUnauthorized() } }
        mvc.get("/api/ready/detail") { with(actor) }.andExpect {
            status { isOk() }
            jsonPath("$.directoryConfigured") { value(false) }
            jsonPath("$.migrations") { isNumber() }
        }
        mvc.get("/api/units/eduk/sectors/corte/team").andExpect { status { isUnauthorized() } }
        mvc.post("/api/units/eduk/catalog/part") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content =
                """{"code":"","name":"teste"}"""
        }.andExpect { status { isBadRequest() } }
        val original = item(Kind.PART)
        mvc.post("/api/units/eduk/catalog/part") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content =
                """{"code":"part","name":"outra"}"""
        }.andExpect { status { isConflict() } }
        assertEquals(original, catalog.get(GroupId("mundo-eduk"), original.id, Kind.PART))
    }
}
