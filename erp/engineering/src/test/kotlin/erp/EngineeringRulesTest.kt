package erp

import erp.access.api.AccountName
import erp.access.api.PlantSector
import erp.engineering.adapters.ImageIoPhotoCodec
import erp.engineering.adapters.SheetJson
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.application.CompositionReads
import erp.engineering.application.MaterialUse
import erp.engineering.application.PublicationAuthor
import erp.engineering.application.display
import erp.engineering.domain.BundleLine
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.OutputMaterial
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Routing
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Limits
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Shown
import erp.shared.kernel.StepParameter
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO

/** Cadastro, rascunho e cópia publicada da ficha, sem banco. */
@Tag("unit")
class EngineeringRulesTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val unit = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "1x1"))
    private val material = Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput("MDF", "MDF 3mm", categoryId = category.id, unitId = unit.id))
    private val cut = Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput("MDF-C", "MDF cortado", categoryId = category.id, unitId = unit.id))
    private val glue = Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput("COLA", "Cola", categoryId = category.id, unitId = unit.id))
    private val part = Item(UUID.randomUUID(), Kind.PART, ItemInput("CAS", "Casinha"))
    private val product = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("VN1", "Vila"))
    private val items = listOf(category, unit, material, cut, glue, part, product).associateBy { it.id }

    private fun lookup(id: UUID, kind: Kind) = items.getValue(id).also { assertEquals(kind, it.kind) }

    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .addModule(SheetJson().sheets()).keyedEnums().build()

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    /** Cadastro em ficha ou em outro registro não é excluído; a mensagem orienta a desativar. */
    @Test fun onlyUnusedItemsAreRemoved() {
        CatalogRules.requireRemovable(material, inSheets = false)
        CatalogRules.requireDeleted(material, deleted = true)
        val inSheet = assertThrows<DomainError.Conflict> { CatalogRules.requireRemovable(material, inSheets = true) }
        assertEquals(
            "MDF está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo",
            inSheet.message,
        )
        val used = assertThrows<DomainError.Conflict> { CatalogRules.requireDeleted(material, deleted = false) }
        assertEquals("MDF já foi usado em outros registros. Desative o cadastro em vez de excluí-lo", used.message)
    }

    /** Volta ao 10/10, 9.4: o banco só diz que o código repetiu; a recusa nasce na regra do catálogo. */
    @Test fun aRepeatedCodeIsAConflict() {
        CatalogRules.requireUniqueCode(written = true)
        assertEquals("Código já cadastrado", assertThrows<DomainError.Conflict> { CatalogRules.requireUniqueCode(written = false) }.message)
    }

    /** Volta ao 10/10, 4.10: só a matéria-prima tem classificação de produto intermediário; a coluna dos demais é ignorada. */
    @Test fun onlyAMaterialCarriesTheIntermediateProductFlag() {
        assertEquals(true, Kind.MATERIAL.intermediateProduct(true))
        assertEquals(false, Kind.MATERIAL.intermediateProduct(false))
        assertEquals(
            listOf(null, null, null, null),
            listOf(Kind.CATEGORY, Kind.UNIT, Kind.PRODUCT, Kind.PART).map {
                it.intermediateProduct(true)
            },
        )
    }

    /** A ficha publicada e o preço guardam números na unidade do material: só o material que já existe, e só ao trocar de unidade. */
    private fun keepsItsUnit(use: (UUID) -> Boolean) {
        val other = material.value.copy(unitId = UUID.randomUUID())
        CatalogRules.requireUnitKept(Kind.MATERIAL, null, other, { false }, use)
        CatalogRules.requireUnitKept(Kind.PRODUCT, product, product.value.copy(unitId = unit.id), { false }, use)
        CatalogRules.requireUnitKept(Kind.MATERIAL, material, material.value.copy(name = "Tinta fosca"), { false }, use)
        CatalogRules.requireUnitKept(Kind.MATERIAL, material, other, { false }, { false })
        val refused = assertThrows<DomainError.Conflict> {
            CatalogRules.requireUnitKept(Kind.MATERIAL, material, other, { false }, use)
        }
        assertEquals(
            "Este material já está em ficha publicada ou tem preço nesta unidade. Para usar outra unidade, cadastre um material novo",
            refused.message,
        )
    }

    @Test fun aMaterialInAPublishedSheetKeepsItsUnit() {
        val sheets = setOf(material.id)
        keepsItsUnit { it in sheets }
    }

    @Test fun aMaterialWithAPriceKeepsItsUnit() {
        val prices = mapOf(material.id to "7.90")
        keepsItsUnit { it in prices }
    }

    /** Cada fonte sozinha basta: a conta de estoque para o motivo do estoque; a ficha publicada ou o preço para o outro. */
    @Test fun theUseOfAMaterialComesFromStockSheetsAndPrices() {
        val group = GroupId("eduk")
        fun use(stock: Boolean = false, sheet: Boolean = false, price: Boolean = false): List<Boolean> {
            val sheets = object : CompositionReads {
                override fun frozen(group: GroupId, part: UUID): Nothing = error("não lê as peças congeladas")
                override fun citing(group: GroupId, parts: Collection<UUID>): Nothing = error("não lê as versões")
                override fun published(group: GroupId, item: UUID) = sheet && item == material.id
            }
            val use = MaterialUse({ stock && it == material.id }, sheets, { price && it == material.id })
            assertFalse(use.stocked(glue.id) || use.used(group, glue.id))
            return listOf(use.stocked(material.id), use.used(group, material.id))
        }
        assertEquals(listOf(false, false), use())
        assertEquals(listOf(true, false), use(stock = true))
        assertEquals(listOf(false, true), use(sheet = true))
        assertEquals(listOf(false, true), use(price = true))
    }

    /** Volta ao 10/10, 4.6: material com estoque lançado não troca de unidade; os novos e os demais cadastros não têm a trava. */
    @Test fun aStockedMaterialKeepsItsUnit() {
        val other = material.value.copy(unitId = UUID.randomUUID())
        val asked = mutableListOf<UUID>()
        val stocked = { id: UUID -> true.also { asked += id } }
        CatalogRules.requireUnitKept(Kind.MATERIAL, null, other, stocked, stocked)
        CatalogRules.requireUnitKept(Kind.PRODUCT, product, product.value.copy(unitId = unit.id), stocked, stocked)
        CatalogRules.requireUnitKept(Kind.MATERIAL, material, material.value, stocked, stocked)
        assertEquals(emptyList<UUID>(), asked)
        CatalogRules.requireUnitKept(Kind.MATERIAL, material, other, { false }, { false })
        val changed = assertThrows<DomainError.Conflict> {
            CatalogRules.requireUnitKept(Kind.MATERIAL, material, other, stocked) { error("com estoque, não pergunta o resto") }
        }
        assertEquals(
            "Este material já tem estoque lançado nesta unidade. Para usar outra unidade, cadastre um material novo",
            changed.message,
        )
        assertEquals(listOf(material.id), asked)
    }

    /** ADR 0043: a edição parte da revisão gravada; o cadastro novo não tem com o que comparar. */
    @Test fun anItemIsEditedFromItsCurrentRevision() {
        val current = product.copy(revision = 2)
        CatalogRules.requireCurrent(null, null)
        CatalogRules.requireCurrent(current, 2)
        for (stale in listOf(1, null)) assertThrows<DomainError.Conflict> { CatalogRules.requireCurrent(current, stale) }
    }

    /** ADR 0043: repetir o que já está gravado, com espaço a mais ou sem as marcas que a edição mantém, não é outra edição. */
    @Test fun anEditThatKeepsEverythingIsARepetition() {
        val material = ItemInput("PL", "Placa", categoryId = UUID(0, 1), unitId = UUID(0, 2), isIntermediateProduct = true)
        for (item in listOf(Item(UUID(0, 3), Kind.MATERIAL, material), product.copy(value = product.value.copy(isBundle = true)))) {
            val value = item.value
            val spaced = value.copy(code = " ${value.code}", name = "${value.name} ")
            val unmarked = value.copy(isIntermediateProduct = null, isBundle = null)
            for (same in listOf(value, spaced, unmarked)) assertTrue(CatalogRules.unchanged(item, same), "$same")
            val changes = listOf(
                value.copy(code = "X"),
                value.copy(name = "X"),
                value.copy(dimension = "X"),
                value.copy(active = false),
                value.copy(categoryId = UUID(0, 9)),
                value.copy(unitId = UUID(0, 9)),
                value.copy(isIntermediateProduct = value.isIntermediateProduct != true),
                value.copy(isBundle = value.isBundle != true),
            )
            for (change in changes) assertFalse(CatalogRules.unchanged(item, change), "$change")
        }
        assertTrue(CatalogRules.unchanged(product, product.value.copy(isBundle = false)))
    }

    /** ADR 0043: a foto repetida é a que tem a imagem gravada; pôr, trocar ou tirar é outra edição. */
    @Test fun aRepeatedPhotoHasTheStoredImage() {
        val photo = PhotoContent.stored("image/png", byteArrayOf(1, 2))
        assertTrue(CatalogRules.samePhoto(photo, PhotoContent.stored("image/png", byteArrayOf(1, 2))))
        assertTrue(CatalogRules.samePhoto(null, null))
        for ((stored, sent) in listOf(photo to PhotoContent.stored("image/png", byteArrayOf(1, 3)), photo to null, null to photo)) {
            assertFalse(CatalogRules.samePhoto(stored, sent))
        }
    }

    /** Kit de produtos: só o produto é marcado como kit; nos demais cadastros, a coluna gravada não vale. */
    @Test fun onlyProductsAreBundles() {
        CatalogRules.validate(Kind.PRODUCT, product.value.copy(isBundle = true), ::lookup)
        CatalogRules.validate(Kind.PART, ItemInput("P", "Peça", isBundle = false), ::lookup)
        val part = invalid { CatalogRules.validate(Kind.PART, ItemInput("P", "Peça", isBundle = true), ::lookup) }
        assertEquals("Somente produtos podem ser kits", part.message)
        assertEquals(listOf(true, false), listOf(true, false).map { Kind.PRODUCT.bundle(it) })
        assertEquals(listOf(null, null, null, null), listOf(Kind.CATEGORY, Kind.UNIT, Kind.MATERIAL, Kind.PART).map { it.bundle(true) })
    }

    /** Kit de produtos: depois da primeira publicação, o produto não vira kit nem o kit vira produto; sem a marca, nada muda. */
    @Test fun aPublishedProductKeepsWhatItIs() {
        val bundle = product.value.copy(isBundle = true)
        val asked = mutableListOf<UUID>()
        val published = { id: UUID -> true.also { asked += id } }
        CatalogRules.requireBundleKept(Kind.PRODUCT, null, bundle, published)
        CatalogRules.requireBundleKept(Kind.PRODUCT, product, product.value.copy(name = "Vila nova"), published)
        CatalogRules.requireBundleKept(Kind.PRODUCT, product, product.value.copy(isBundle = null), published)
        CatalogRules.requireBundleKept(Kind.MATERIAL, material, material.value, published)
        assertEquals(emptyList<UUID>(), asked)
        CatalogRules.requireBundleKept(Kind.PRODUCT, product, bundle) { false }
        val changed = assertThrows<DomainError.Conflict> { CatalogRules.requireBundleKept(Kind.PRODUCT, product, bundle, published) }
        assertEquals("Este produto já tem ficha publicada: para trocar entre produto e kit, cadastre outro item", changed.message)
        val kit = product.copy(value = bundle)
        assertThrows<DomainError.Conflict> {
            CatalogRules.requireBundleKept(Kind.PRODUCT, kit, product.value.copy(isBundle = false), published)
        }
        assertEquals(listOf(product.id, product.id), asked)
    }

    /** Kit de produtos (ADR 0028): a cópia publicada guarda os produtos do kit, ativos, que não são kit nem vão a um intermediário. */
    @Test fun aBundleCopiesItsProducts() {
        val kit = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("KIT", "Kit Ninja", isBundle = true))
        val bandana = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("BAN", "Bandana", isBundle = false))
        val found = items + listOf(kit, bandana).associateBy { it.id }
        val find = { id: UUID, kind: Kind -> CatalogRules.pick(found, id, kind) }
        val sheet = Sheet(
            emptyList(),
            listOf(MaterialLine(material.id, unit.id, "1".toBigDecimal())),
            productSteps = listOf(RouteStep("Embalagem")),
            bundleLines = listOf(BundleLine(bandana.id, 1), BundleLine(product.id, 2)),
        )
        val snapshot = PublicationSnapshot.of(kit, sheet, find)
        assertEquals(listOf(bandana, product), snapshot.bundled)
        assertEquals(emptyList<Item>(), PublicationSnapshot.of(product, Sheet(listOf(PieceLine(part.id, 1)), emptyList()), find).bundled)
        val nested = sheet.copy(bundleLines = listOf(BundleLine(kit.id, 1)))
        assertEquals("Produto 1: um kit não entra em outro kit", invalid { PublicationSnapshot.of(kit, nested, find) }.message)
        assertEquals("Só a ficha do kit leva produtos", invalid { PublicationSnapshot.of(product, sheet, find) }.message)
        val inactive = bandana.copy(value = bandana.value.copy(active = false))
        val idle = invalid { PublicationSnapshot.of(kit, sheet) { id, kind -> if (id == bandana.id) inactive else find(id, kind) } }
        assertEquals("Cadastro inativo: BAN", idle.message)
        assertThrows<DomainError.NotFound> { PublicationSnapshot.of(kit, sheet.copy(bundleLines = listOf(BundleLine(part.id, 1))), find) }
        snapshot.requireFinished(emptySet())
        val intermediate = assertThrows<DomainError.Conflict> { snapshot.requireFinished(setOf(product.id)) }
        assertEquals("Vila vai para um intermediário, não para o estoque de acabados", intermediate.message)
    }

    /** Achado 3 do manual (decisão de 22/12/2026): o produto sem ficha publicada recusa a publicação do kit, pelo nome dele. */
    @Test fun aBundleIsPublishedOnlyWithTheSheetOfEachProduct() {
        val kit = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("KIT", "Kit Ninja", isBundle = true))
        val bandana = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("BAN", "Bandana"))
        val snapshot =
            PublicationSnapshot(kit, Sheet(emptyList(), emptyList()), emptyList(), emptyList(), bundled = listOf(product, bandana))
        val missing = assertThrows<DomainError.Conflict> { snapshot.requireProductSheets(setOf(product.id)) }
        assertEquals("Publique a ficha do produto Bandana antes de publicar o kit", missing.message)
        snapshot.requireProductSheets(setOf(product.id, bandana.id))
    }

    /** Volta ao 10/10, 4.6: o roteiro oferece, pelo nome, só os setores marcados como etapa da produção. */
    @Test fun theRouteOffersTheProductionStepSectors() {
        val sectors = listOf(PlantSector("s2", "Pintura"), PlantSector("s1", "Corte"), PlantSector("s3", "Expedição", false))
        assertEquals(listOf("Corte", "Pintura"), Routing.sectorSteps(sectors).map { it.name })
    }

    /** Etapa nova vale com o setor de produção da fábrica; a antiga, só se o nome casa com um único setor. */
    @Test fun aStepIsKnownByItsSectorOrByTheNameOfASingleSector() {
        val sectors = listOf(
            PlantSector("pintura", "Pintura"),
            PlantSector("adm", "Financeiro", false),
            PlantSector("a", "Dupla"),
            PlantSector("b", "dupla"),
        )
        val known = Routing.knownSector(sectors)
        assertTrue(known(RouteStep("Qualquer", "pintura")))
        assertFalse(known(RouteStep("Qualquer", "adm")))
        assertTrue(known(RouteStep("Pintura", "inexistente")))
        assertFalse(known(RouteStep("Furação", "inexistente")))
        assertTrue(known(RouteStep(" PINTURA ")))
        assertFalse(known(RouteStep("Furação")))
        assertFalse(known(RouteStep("Dupla")))
    }

    /** Volta ao 10/10, 7.3: a ordem alfabética das etapas é a do português, sem separar acento nem maiúscula. */
    @Test fun routeStepsFollowThePortugueseAlphabet() {
        val sectors = listOf("corte", "Brasagem", "Ácido", "Zincagem").mapIndexed { index, name -> PlantSector("s$index", name) }
        assertEquals(listOf("Ácido", "Brasagem", "corte", "Zincagem"), Routing.sectorSteps(sectors).map { it.name })
    }

    /** Volta ao 10/10, 3.13: a ficha diz que cadastros cita, e a busca entre os já lidos confere o tipo como o banco conferia. */
    @Test fun aSheetNamesItsReferencesAndThePickChecksTheKind() {
        val sheet = Sheet(
            listOf(PieceLine(part.id, 1, listOf(RouteStep("Corte")))),
            listOf(MaterialLine(material.id, unit.id, "2".toBigDecimal())),
            StockOutput(cut.id, unit.id),
        )
        assertEquals(setOf(part.id, material.id, unit.id, cut.id), sheet.references())
        assertSame(material, CatalogRules.pick(items, material.id, Kind.MATERIAL))
        val otherKind = assertThrows<DomainError.NotFound> { CatalogRules.pick(items, material.id, Kind.PART) }
        assertEquals("Cadastro ausente: peça", otherKind.message)
        assertThrows<DomainError.NotFound> { CatalogRules.pick(items, UUID.randomUUID(), Kind.UNIT) }
    }

    @Test fun catalogRulesDependOnTheKind() {
        assertEquals(Kind.PART, Kind.parse("part"))
        invalid { Kind.parse("PART") }
        CatalogRules.validate(Kind.MATERIAL, material.value, ::lookup)
        CatalogRules.validate(Kind.UNIT, unit.value, ::lookup)
        CatalogRules.validate(Kind.PRODUCT, product.value, ::lookup)
        CatalogRules.validate(Kind.MATERIAL, material.value.copy(isIntermediateProduct = true), ::lookup)
        invalid { CatalogRules.validate(Kind.PART, ItemInput(" ", "Peça"), ::lookup) }
        invalid { CatalogRules.validate(Kind.PART, ItemInput("P", " "), ::lookup) }
        invalid { CatalogRules.validate(Kind.PART, ItemInput("P", "Peça", isIntermediateProduct = true), ::lookup) }
        invalid { CatalogRules.validate(Kind.UNIT, ItemInput("UN", "Unidade"), ::lookup) }
        invalid { CatalogRules.validate(Kind.MATERIAL, material.value.copy(categoryId = null), ::lookup) }
        invalid { CatalogRules.validate(Kind.MATERIAL, material.value.copy(unitId = null), ::lookup) }
        invalid { CatalogRules.validate(Kind.PART, ItemInput("P", "Peça", unitId = unit.id), ::lookup) }
        invalid { CatalogRules.validate(Kind.PART, ItemInput("P", "Peça", categoryId = category.id), ::lookup) }
        val inactiveCategory = category.copy(value = category.value.copy(active = false))
        invalid { CatalogRules.validate(Kind.MATERIAL, material.value) { _, _ -> inactiveCategory } }
        assertEquals(ItemInput("P", "Peça"), CatalogRules.normalized(ItemInput(" P ", " Pe\u200Bça ")))
        CatalogRules.validate(Kind.PART, ItemInput("C".repeat(CatalogRules.CODE_MAX), "N".repeat(Limits.NAME)), ::lookup)
        invalid { CatalogRules.validate(Kind.PART, ItemInput("C".repeat(CatalogRules.CODE_MAX + 1), "Peça"), ::lookup) }
        invalid { CatalogRules.validate(Kind.PART, ItemInput("P", "N".repeat(10_000)), ::lookup) }
        invalid { CatalogRules.validate(Kind.UNIT, ItemInput("UN", "Unidade", "D".repeat(CatalogRules.DIMENSION_MAX + 1)), ::lookup) }
        CatalogRules.validate(Kind.PART, ItemInput("P", "N"), ::lookup)
        CatalogRules.validate(Kind.UNIT, ItemInput("UN", "Unidade", "D".repeat(CatalogRules.DIMENSION_MAX)), ::lookup)
        assertEquals("part", Kind.PART.toString())
        invalid { CatalogRules.validate(Kind.PART, ItemInput("\u200B", "Peça"), ::lookup) }
        CatalogRules.requirePhotoAllowed(Kind.MATERIAL)
        CatalogRules.requirePhotoAllowed(Kind.PRODUCT)
        invalid { CatalogRules.requirePhotoAllowed(Kind.PART) }
    }

    @Test fun draftEditsAdvanceTheRevisionUntilPublished() {
        val sheet = Sheet(listOf(PieceLine(part.id, 2, listOf(RouteStep("Corte")))), emptyList())
        val draft = Draft(UUID.randomUUID(), 3, sheet)
        val next = sheet.copy(pieces = listOf(PieceLine(part.id, 3, listOf(RouteStep("Corte")))))
        assertEquals(Draft(draft.id, 4, next), draft.edit(3, published = false, next))
        assertEquals(4, draft.edit(3, published = false, next).revision)
        assertThrows<DomainError.Conflict> { draft.edit(2, false, next) }
        assertThrows<DomainError.Conflict> { draft.edit(3, true, next) }
        draft.requireRevision(3)
        assertThrows<DomainError.Conflict> { draft.requireRevision(4) }
    }

    /** C11: excluir o rascunho exige a revisão atual e rascunho não publicado, como a edição. */
    @Test fun onlyTheCurrentUnpublishedDraftIsRemoved() {
        val draft = Draft(UUID.randomUUID(), 3, Sheet(listOf(PieceLine(part.id, 2, listOf(RouteStep("Corte")))), emptyList()))
        draft.requireChangeable(3, published = false)
        val stale = assertThrows<DomainError.Conflict> { draft.requireChangeable(2, published = false) }
        assertEquals("O rascunho foi alterado ou já publicado", stale.message)
        assertThrows<DomainError.Conflict> { draft.requireChangeable(3, published = true) }
    }

    @Test fun snapshotCopiesActiveRegistrationsAndSumsStageMinutes() {
        val pieces = listOf(
            PieceLine(
                part.id,
                2,
                listOf(RouteStep("Corte"), RouteStep("Pintura")),
                stageMinutes = mapOf(
                    "Corte" to "1.5".toBigDecimal(),
                    "Pintura" to "2".toBigDecimal(),
                ),
            ),
        )
        val sheet = Sheet(pieces, listOf(MaterialLine(material.id, unit.id, "0.5".toBigDecimal())), StockOutput(cut.id, unit.id))
        val snapshot = PublicationSnapshot.of(product, sheet, ::lookup)
        assertSame(product, snapshot.product)
        assertEquals(listOf(part), snapshot.parts)
        assertEquals(Triple(material, unit, category), snapshot.materials.single().let { Triple(it.material, it.unit, it.category) })
        assertEquals(OutputMaterial(cut.id, "MDF-C", "MDF cortado", unit.id, "PL"), snapshot.output)
        assertEquals(listOf("MDF-C", "MDF cortado", "PL"), snapshot.output?.let { listOf(it.materialCode, it.materialName, it.unitCode) })
        assertEquals(0, "1.5".toBigDecimal().compareTo(snapshot.stageMinutes().getValue("Corte")))
        assertEquals(0, "2".toBigDecimal().compareTo(snapshot.stageMinutes().getValue("Pintura")))
        assertEquals(null, PublicationSnapshot.of(product, sheet.copy(output = null), ::lookup).output)

        val otherUnit = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("KG", "Quilo", dimension = "kg"))
        val withOther = items + (otherUnit.id to otherUnit)
        val wrongUnit = sheet.copy(materials = listOf(MaterialLine(material.id, otherUnit.id, "0.5".toBigDecimal())))
        invalid { PublicationSnapshot.of(product, wrongUnit) { id, _ -> withOther.getValue(id) } }
        val secondWrong = sheet.copy(materials = sheet.materials + MaterialLine(glue.id, otherUnit.id, "1".toBigDecimal()))
        val second = invalid { PublicationSnapshot.of(product, secondWrong) { id, _ -> withOther.getValue(id) } }
        assertEquals("Material 2: confira a unidade", second.message)

        // Duas peças na mesma etapa somam os minutos por kit.
        val roof = Item(UUID.randomUUID(), Kind.PART, ItemInput("TEL", "Telhado"))
        val withRoof = items + (roof.id to roof)
        val shared = sheet.copy(
            pieces =
            pieces + PieceLine(roof.id, 1, listOf(RouteStep("Corte")), stageMinutes = mapOf("Corte" to "2".toBigDecimal())),
        )
        val summed = PublicationSnapshot.of(product, shared) { id, _ -> withRoof.getValue(id) }.stageMinutes()
        assertEquals(0, "3.5".toBigDecimal().compareTo(summed.getValue("Corte")))
        val nothing = sheet.copy(materials = listOf(MaterialLine(material.id, unit.id, "0".toBigDecimal())))
        invalid { PublicationSnapshot.of(product, nothing, ::lookup) }
        invalid {
            PublicationSnapshot.of(product, sheet.copy(output = StockOutput(cut.id, otherUnit.id))) { id, _ -> withOther.getValue(id) }
        }
        invalid { PublicationSnapshot.of(product.copy(value = product.value.copy(active = false)), sheet, ::lookup) }
        invalid { PublicationSnapshot.of(product, sheet.copy(pieces = emptyList()), ::lookup) }
    }

    @Test fun draftTravelsWithEveryPieceAndItsRoute() {
        val id = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val piece = PieceLine(
            id,
            2,
            listOf(RouteStep("Corte"), RouteStep("Pintura")),
            mapOf("Pintura" to "2".toBigDecimal()),
        )
        assertEquals(
            """{"id":"$id","revision":3,"sheet":{"pieces":[{"partId":"$id","quantity":2,"steps":""" +
                """[{"name":"Corte","sectorId":null,"parameters":[]},""" +
                """{"name":"Pintura","sectorId":null,"parameters":[]}],"stageMinutes":{"Pintura":2}}],""" +
                """"materials":[],"output":null,"productSteps":[]}}""",
            json.writeValueAsString(Draft(id, 3, Sheet(listOf(piece), emptyList()))),
        )
    }

    /** Etapa 2: a cópia publicada soma os materiais das etapas e conta o tempo do roteiro do produto. */
    @Test fun snapshotSumsStepMaterialsAndProductStepMinutes() {
        val paint =
            StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = material.id, unitId = unit.id, quantity = "0.25".toBigDecimal())
        val time = StepParameter(ParameterKind.TIME, "Tempo", minutes = "4".toBigDecimal())
        val sheet = Sheet(
            listOf(PieceLine(part.id, 1, listOf(RouteStep("Pintura", parameters = listOf(paint))))),
            listOf(MaterialLine(material.id, unit.id, "0.5".toBigDecimal())),
            productSteps = listOf(RouteStep("Embalagem", parameters = listOf(time))),
        )
        val snapshot = PublicationSnapshot.of(product, sheet, ::lookup)
        assertEquals(listOf(material), snapshot.materials.map { it.material })
        assertEquals(0, "0.75".toBigDecimal().compareTo(sheet.materialTotals().single().quantity))
        assertEquals(0, "4".toBigDecimal().compareTo(snapshot.stageMinutes().getValue("Embalagem")))
        val otherUnit = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("KG", "Quilo", dimension = "kg"))
        val wrong = sheet.copy(productSteps = listOf(RouteStep("Embalagem", parameters = listOf(paint.copy(unitId = otherUnit.id)))))
        invalid { PublicationSnapshot.of(product, wrong) { id, _ -> (items + (otherUnit.id to otherUnit)).getValue(id) } }
    }

    /** A ficha publicada sem material de saída lista cada etapa uma vez, na ordem das peças. */
    @Test fun publishedSheetListsStepsOnceInRouteOrder() {
        val pieces = listOf(
            PublishedPiece("Casinha", 1, listOf(RouteStep("Corte"), RouteStep("Pintura"))),
            PublishedPiece("Telhado", 2, listOf(RouteStep("Corte"), RouteStep("Montagem"))),
        )
        val sheet =
            ProductionSheet(
                PublishedProduct(product.id, "VN1", "Vila", 1),
                pieces,
                emptyList(),
                emptyMap(),
                productSteps = listOf(RouteStep("Pintura"), RouteStep("Embalagem")),
            )
        assertEquals(null, sheet.output)
        assertEquals(listOf("Corte", "Pintura", "Montagem", "Embalagem"), sheet.steps())
    }

    @Test fun staleDraftRevisionConflicts() {
        val draft = Draft(UUID.randomUUID(), 2, Sheet(emptyList(), emptyList()))
        draft.requireRevision(2)
        assertThrows<DomainError.Conflict> { draft.requireRevision(1) }
    }

    @Test fun photosAbove4MegapixelsAreRefused() {
        val image = BufferedImage(2048, 2049, BufferedImage.TYPE_BYTE_BINARY)
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val error = assertThrows<DomainError.Invalid> {
            PhotoContent.decode("data:image/png;base64," + Base64.getEncoder().encodeToString(png), ImageIoPhotoCodec())
        }
        assertEquals("A foto deve ter até 4 megapixels", error.message)
    }

    /** Volta ao 10/10, 6.5: o autor sai como `Shown.Account`; o sufixo da conta removida é escrito pelo adaptador web. */
    @Test fun aRemovedAuthorKeepsTheRecordedName() {
        val author = PublicationAuthor("sujeito", "emissor", null)
        assertEquals(Shown.Account("sujeito", removed = false), author.display(null))
        assertEquals(Shown.Account("sujeito", removed = false), author.display(AccountName("Ana", removed = false)))
        assertEquals(Shown.Account("Ana", removed = true), author.display(AccountName("Ana", removed = true)))
        assertEquals(Shown.Account("Bia", removed = true), author.copy(snapshot = "Bia").display(AccountName("Ana", removed = true)))
        assertEquals(Shown.Account("Bia", removed = false), author.copy(snapshot = "Bia").display(null))
    }
}
