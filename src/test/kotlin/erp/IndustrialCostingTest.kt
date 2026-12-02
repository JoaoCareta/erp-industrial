package erp

import erp.costs.application.CostingService
import erp.costs.domain.Estimate
import erp.costs.domain.StageCost
import erp.costs.domain.StageRate
import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.purchasing.application.PurchaseService
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@Transactional
class IndustrialCostingTest @Autowired constructor(
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val purchases: PurchaseService,
    private val costing: CostingService,
) {
    private val group = "mundo-eduk"
    private val plant = "eduk"
    private val admin = Actor("local", "00000000-0000-4000-8000-000000000002")

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = category, unitId = unit),
        null,
    ).id

    @Test fun quotesFrozenVersionsUsingEffectiveWeightedPurchases() {
        val product = item(Kind.product, "Kit com duas peças")
        val unit = item(Kind.unit, "Placa")
        val material = item(Kind.material, "Placa de MDF", item(Kind.category, "Madeira"), unit)
        val steps = listOf("Corte Laser", "Pintura")
        val house = PieceLine(
            item(Kind.part, "Casa"),
            2,
            steps,
            piecesPerPlate = 4,
            minutesPerCut = 6.toBigDecimal(),
            stageMinutes = mapOf("Pintura" to "0.2".toBigDecimal()),
        )
        val roof = PieceLine(
            item(Kind.part, "Telhado"),
            3,
            steps,
            piecesPerPlate = 6,
            minutesPerCut = 8.toBigDecimal(),
            stageMinutes = mapOf("Pintura" to "0.4".toBigDecimal()),
        )
        fun publish(first: PieceLine, plates: String): Int {
            val sheet = Sheet(listOf(first, roof), listOf(MaterialLine(material, unit, plates.toBigDecimal())))
            val draft = sheets.create(GroupId(group), product, sheet)
            return sheets.publish(GroupId(group), product, draft.id, draft.revision, "Engenharia")
        }
        val v1 = publish(house, "0.5")
        val v2 = publish(house.copy(quantity = 4), "2")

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
            return purchases.record(GroupId(group), plant, order, admin).id
        }
        val newest = buy("2026-11-27", "6", "84.00")
        buy("2026-11-26", "2", "20.00")
        fun quote(version: Int, method: String = "average") = costing.simulate(
            GroupId(group),
            plant,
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
        )

        val original = quote(v1)
        assertEquals(listOf(StageCost("Corte Laser", "3.5", "60", "3.50"), StageCost("Pintura", "0.6", "50", "0.50")), original.stages)
        assertEquals("13", original.materials.single().unitCost)
        assertEquals("6.50", original.materialTotal)
        assertEquals("10.50", original.direct)
        assertEquals("13.13", original.price)
        assertEquals("14", quote(v1, "last").materials.single().unitCost)
        assertEquals("31.50", quote(v2).direct)

        purchases.reverse(GroupId(group), plant, newest, admin)
        purchases.reverse(GroupId(group), plant, newest, admin)
        for (method in listOf("average", "last")) {
            val corrected = quote(v1, method)
            assertEquals("10", corrected.materials.single().unitCost)
            assertEquals("5.00", corrected.materialTotal)
            assertEquals("4.00", corrected.labor)
            assertEquals("9.00", corrected.direct)
            assertEquals("11.25", corrected.price)
        }
    }
}
