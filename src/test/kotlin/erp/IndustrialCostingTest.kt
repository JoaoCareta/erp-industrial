package erp

import erp.costs.Costing
import erp.costs.Estimate
import erp.costs.StageCost
import erp.costs.StageRate
import erp.engineering.Catalog
import erp.engineering.ItemInput
import erp.engineering.Kind
import erp.engineering.Sheets
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.purchasing.PurchaseInput
import erp.purchasing.Purchases
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.node.StringNode
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@Transactional
class IndustrialCostingTest @Autowired constructor(
    private val catalog: Catalog, private val sheets: Sheets, private val purchases: Purchases,
    private val costing: Costing
) {
    private val group = "mundo-eduk"
    private val plant = "eduk"
    private val admin = Jwt.withTokenValue("industrial-test").header("alg", "none")
        .issuer(System.getenv("OIDC_ISSUER")).subject("00000000-0000-4000-8000-000000000002").build()

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID =
        catalog.save(group, kind, ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = category, unitId = unit), null).id

    @Test fun quotesFrozenVersionsUsingEffectiveWeightedPurchases() {
        val product = item(Kind.product, "Kit com duas peças")
        val unit = item(Kind.unit, "Placa")
        val material = item(Kind.material, "Placa de MDF", item(Kind.category, "Madeira"), unit)
        val steps = listOf("Corte Laser", "Pintura")
        val house = PieceLine(item(Kind.part, "Casa"), 2, steps, piecesPerPlate = 4,
            minutesPerCut = 6.toBigDecimal(), stageMinutes = mapOf("Pintura" to "0.2".toBigDecimal()))
        val roof = PieceLine(item(Kind.part, "Telhado"), 3, steps, piecesPerPlate = 6,
            minutesPerCut = 8.toBigDecimal(), stageMinutes = mapOf("Pintura" to "0.4".toBigDecimal()))
        fun publish(first: PieceLine, plates: String): Int {
            val sheet = Sheet(listOf(first, roof), listOf(MaterialLine(material, unit, plates.toBigDecimal())))
            val draft = sheets.create(group, product, sheet)
            return sheets.publish(group, product, draft.id, draft.revision, "Engenharia")
        }
        val v1 = publish(house, "0.5")
        val v2 = publish(house.copy(quantity = 4), "2")

        fun buy(date: String, quantity: String, amount: String): UUID {
            val purchase = PurchaseInput(material, unit, StringNode.valueOf(quantity), amount, LocalDate.parse(date), "Madeireira")
            return purchases.record(admin, plant, UUID.randomUUID(), purchase).id
        }
        val newest = buy("2026-11-27", "6", "84.00")
        buy("2026-11-26", "2", "20.00")
        fun quote(version: Int, method: String = "average") = costing.simulate(admin, plant, product, version,
            Estimate(method, listOf(StageRate("Corte Laser", rate = "60"), StageRate("Pintura", rate = "50")),
                external = "0", channel = "Loja", commission = "15", tax = "5", margin = "0"))

        val original = quote(v1)
        assertEquals(listOf(StageCost("Corte Laser", "3.5", "60", "3.50"), StageCost("Pintura", "0.6", "50", "0.50")), original.stages)
        assertEquals("13", original.materials.single().unitCost)
        assertEquals("6.50", original.materialTotal)
        assertEquals("10.50", original.direct)
        assertEquals("13.13", original.price)
        val base=Estimate("average", listOf(StageRate("Corte Laser",rate="60"),StageRate("Pintura",rate="50")),"0")
        val industrial=costing.simulate(admin,plant,product,v1,base)
        assertEquals(original.direct,industrial.direct)
        assertEquals(null,industrial.price)
        assertEquals("",industrial.channel)
        val withFee=base.copy(channel="Loja",commission="15",tax="5",margin="0",fixedFee="4.00")
        assertEquals("18.13",costing.simulate(admin,plant,product,v1,withFee).price)
        for (invalid in listOf(base.copy(commission="0"),base.copy(tax="0"),base.copy(margin="0"),
            base.copy(fixedFee="1.00"),withFee.copy(tax=null),withFee.copy(channel=" "),withFee.copy(channel="a".repeat(121)),
            withFee.copy(fixedFee="0.001"),withFee.copy(margin="80"))) {
            org.junit.jupiter.api.assertThrows<IllegalArgumentException> { costing.simulate(admin,plant,product,v1,invalid) }
        }
        assertEquals("14", quote(v1, "last").materials.single().unitCost)
        assertEquals("31.50", quote(v2).direct)

        purchases.reverse(admin, plant, newest)
        purchases.reverse(admin, plant, newest)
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
