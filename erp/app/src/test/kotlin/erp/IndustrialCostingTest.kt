package erp

import erp.costs.application.CostingService
import erp.costs.domain.CostFields
import erp.costs.domain.Estimate
import erp.costs.domain.StageCost
import erp.costs.domain.StageRate
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.production.api.MaterialCosts
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.purchasing.application.MaterialPriceService
import erp.purchasing.application.PurchaseService
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@Transactional
class IndustrialCostingTest @Autowired constructor(
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val purchases: PurchaseService,
    private val prices: PurchasePrices,
    private val costing: CostingService,
    private val materialCosts: MaterialCosts,
    private val typedPrices: MaterialPriceService,
    private val db: JdbcTemplate,
) {
    private val group = "mundo-eduk"
    private val plant = "eduk"
    private val admin = Actor("local", "00000000-0000-4000-8000-000000000002")

    private fun reais(text: String) = Money.of(text.toBigDecimal())

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = category, unitId = unit),
        null,
    ).id

    @Test fun quotesFrozenVersionsUsingEffectiveWeightedPurchases() {
        val product = item(Kind.PRODUCT, "Kit com duas peças")
        val unit = item(Kind.UNIT, "Placa")
        val material = item(Kind.MATERIAL, "Placa de MDF", item(Kind.CATEGORY, "Madeira"), unit)
        val steps = listOf(RouteStep("Corte Laser"), RouteStep("Pintura"))
        val (wall, top) = item(Kind.PART, "Casa") to item(Kind.PART, "Telhado")
        // Versões do formato antigo: 4 casas por placa a 6 min por corte e 6 telhados por placa a 8 min.
        fun house(quantity: Int) = LegacyCut(piecesPerPlate = 4, minutesPerCut = 6.toBigDecimal())
            .line(PieceLine(wall, quantity, steps, mapOf("Pintura" to "0.2".toBigDecimal())))
        val roof = LegacyCut(piecesPerPlate = 6, minutesPerCut = 8.toBigDecimal())
            .line(PieceLine(top, 3, steps, mapOf("Pintura" to "0.4".toBigDecimal())))
        fun publish(first: PieceLine, plates: String): Int {
            val sheet = Sheet(listOf(first, roof), listOf(MaterialLine(material, unit, plates.toBigDecimal())))
            val draft = sheets.create(GroupId(group), product, sheet)
            return sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        }
        val v1 = publish(house(2), "0.5")
        val v2 = publish(house(4), "2")

        fun buy(date: String, quantity: String, amount: String): UUID {
            val order = PurchaseOrder.of(
                UUID.randomUUID(),
                material,
                unit,
                quantity.toBigDecimal(),
                amount,
                LocalDate.parse(date),
                "Madeireira",
            )
            return purchases.record(GroupId(group), PlantId(plant), order, admin).id
        }
        val newest = buy("2026-11-27", "6", "84.00")
        buy("2026-11-26", "2", "20.00")
        fun quote(version: Int, method: String = "average") = costing.simulate(
            GroupId(group),
            PlantId(plant),
            product,
            version,
            Estimate(
                method,
                listOf(StageRate("Corte Laser", rate = "60"), StageRate("Pintura", rate = "50")),
                external = "0",
                channel = "Loja",
                commission = "15",
                tax = "5",
                margin = "0",
            ),
            CostFields.ALL,
        )

        val original = quote(v1)
        assertEquals(
            listOf(StageCost("Corte Laser", "3.5", "60", reais("3.50")), StageCost("Pintura", "0.6", "50", reais("0.50"))),
            original.stages,
        )
        assertEquals(reais("13.00"), original.materials.single().unitCost)
        assertEquals(reais("6.50"), original.materialTotal)
        assertEquals(reais("10.50"), original.direct)
        assertEquals(reais("13.13"), original.price)
        fun simulate(input: Estimate, fields: CostFields = CostFields.ALL) =
            costing.simulate(GroupId(group), PlantId(plant), product, v1, input, fields)
        val base = Estimate("average", listOf(StageRate("Corte Laser", rate = "60"), StageRate("Pintura", rate = "50")), "0")
        val industrial = simulate(base)
        assertEquals(original.direct, industrial.direct)
        assertEquals(null, industrial.price)
        assertEquals("", industrial.channel)
        val withFee = base.copy(channel = "Loja", commission = "15", tax = "5", margin = "0", fixedFee = "4.00")
        assertEquals(reais("18.13"), simulate(withFee).price)
        val hidden = simulate(withFee, CostFields(costs = false, prices = true, margin = true))
        assertEquals(listOf(null), hidden.materials.map { it.amount })
        assertEquals(listOf(null, null), hidden.stages.map { it.amount })
        assertEquals(listOf(null, null, null, null), listOf(hidden.labor, hidden.direct, hidden.external, hidden.price))
        assertEquals(null, simulate(withFee, CostFields(costs = true, prices = true, margin = false)).price)
        for (invalid in listOf(
            base.copy(commission = "0"), base.copy(tax = "0"), base.copy(margin = "0"), base.copy(fixedFee = "1.00"),
            withFee.copy(tax = null), withFee.copy(channel = " "), withFee.copy(channel = "a".repeat(121)),
            withFee.copy(fixedFee = "0.001"), withFee.copy(margin = "80"),
        )) {
            assertThrows<DomainError.Invalid> { simulate(invalid) }
        }
        assertEquals(reais("14.00"), quote(v1, "last").materials.single().unitCost)
        assertEquals(reais("31.50"), quote(v2).direct)

        purchases.reverse(GroupId(group), PlantId(plant), newest, admin)
        purchases.reverse(GroupId(group), PlantId(plant), newest, admin)
        for (method in listOf("average", "last")) {
            val corrected = quote(v1, method)
            assertEquals(reais("10.00"), corrected.materials.single().unitCost)
            assertEquals(reais("5.00"), corrected.materialTotal)
            assertEquals(reais("4.00"), corrected.labor)
            assertEquals(reais("9.00"), corrected.direct)
            assertEquals(reais("11.25"), corrected.price)
        }
    }

    /** Etapas 3: o custo soma o tempo dos parâmetros, a etapa do produto e a tinta somada das etapas. */
    @Test fun costCountsStepTimesProductStepsAndStepMaterials() {
        val unit = item(Kind.UNIT, "Litro")
        val paint = item(Kind.MATERIAL, "Tinta", item(Kind.CATEGORY, "Química"), unit)
        val product = item(Kind.PRODUCT, "Casinha")
        val time = { minutes: String -> StepParameter(ParameterKind.TIME, "Tempo", minutes = minutes.toBigDecimal()) }
        val ink = StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = paint, unitId = unit, quantity = "0.1".toBigDecimal())
        val sheet = Sheet(
            listOf(PieceLine(item(Kind.PART, "Casa"), 1, listOf(RouteStep("Pintura", "pintura", listOf(time("2"), ink))))),
            emptyList(),
            productSteps = listOf(RouteStep("Embalagem", "expedicao", listOf(time("3")))),
        )
        val draft = sheets.create(GroupId(group), product, sheet)
        val version = sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        purchases.record(
            GroupId(group),
            PlantId(plant),
            PurchaseOrder.of(UUID.randomUUID(), paint, unit, "2".toBigDecimal(), "20.00", LocalDate.parse("2026-11-26"), "Tintas"),
            admin,
        )
        val estimate = Estimate("average", listOf(StageRate("Pintura", rate = "60"), StageRate("Embalagem", rate = "60")), "0")
        val quote = costing.simulate(GroupId(group), PlantId(plant), product, version, estimate, CostFields.ALL)
        assertEquals(listOf(reais("2.00"), reais("3.00")), quote.stages.map { it.amount })
        assertEquals(reais("1.00"), quote.materialTotal)
        assertEquals(reais("6.00"), quote.direct)
    }

    /** Volta ao 10/10, 3.10: a última compra de cada material vem do banco; a estornada cede o lugar à anterior do mesmo material. */
    @Test fun lastCostIsTheNewestStandingPurchaseOfEachMaterial() {
        val unit = item(Kind.UNIT, "Peça")
        val category = item(Kind.CATEGORY, "Ferragem")
        val materials = (1..3).map { item(Kind.MATERIAL, "Parafuso $it", category, unit) }
        fun buy(material: UUID, date: String, amount: String) = purchases.record(
            GroupId(group),
            PlantId(plant),
            PurchaseOrder.of(UUID.randomUUID(), material, unit, "2".toBigDecimal(), amount, LocalDate.parse(date), "Ferragista"),
            admin,
        ).id
        buy(materials[0], "2026-11-20", "10.00")
        buy(materials[0], "2026-11-25", "12.00")
        buy(materials[1], "2026-11-20", "20.00")
        purchases.reverse(GroupId(group), PlantId(plant), buy(materials[1], "2026-11-25", "30.00"), admin)
        val costs = prices.unitCosts(GroupId(group), PlantId(plant), PriceMethod.LAST, materials.toSet())
        assertEquals(mapOf(materials[0] to "6", materials[1] to "10"), costs.mapValues { it.value.inUnit(unit).toString() })
    }

    /** A Produção grava o custo médio do material no apontamento: o mesmo da simulação (compras na média ou preço digitado). */
    @Test fun averageCostForProductionMatchesTheSimulation() {
        val unit = item(Kind.UNIT, "Peça")
        val category = item(Kind.CATEGORY, "Ferragem")
        val (bought, typed, none) = (1..3).map { item(Kind.MATERIAL, "Rebite $it", category, unit) }
        fun buy(quantity: String, amount: String) = purchases.record(
            GroupId(group),
            PlantId(plant),
            PurchaseOrder.of(UUID.randomUUID(), bought, unit, quantity.toBigDecimal(), amount, LocalDate.parse("2026-11-20"), "Ferragista"),
            admin,
        )
        buy("10", "20.00")
        buy("30", "120.00")
        typedPrices.setPrice(GroupId(group), PlantId(plant), typed, unit, "1.50", admin)
        assertThrows<DomainError.NotFound> {
            typedPrices.setPrice(GroupId(group), PlantId(plant), UUID.randomUUID(), unit, "1.50", admin)
        }
        val average = materialCosts.average(GroupId(group), PlantId(plant), setOf(bought, typed, none))
        assertEquals(mapOf(bought to "3.5", typed to "1.5"), average.mapValues { it.value.toString() })
        val simulated = prices.unitCosts(GroupId(group), PlantId(plant), PriceMethod.AVERAGE, setOf(bought, typed, none))
        assertEquals(simulated.mapValues { it.value.inUnit(unit) }, average)
    }
}
