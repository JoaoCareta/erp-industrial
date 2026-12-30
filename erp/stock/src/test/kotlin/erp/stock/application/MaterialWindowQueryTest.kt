package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.Balance
import erp.stock.api.MaterialStock
import erp.stock.api.StockAlert
import erp.stock.api.StockMaterial
import erp.stock.api.planning.ItemUse
import erp.stock.api.planning.MaterialBalance
import erp.stock.domain.MaterialTotals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Volta ao 10/10, 9.4: a janela de um material lê o cadastro e a conta só dele, nunca a lista da fábrica. */
@Tag("unit")
class MaterialWindowQueryTest {
    private val group = GroupId("grupo")
    private val plant = PlantId("fabrica")
    private val paper = StockMaterial(UUID.randomUUID(), "PAP", "Papel", UUID.randomUUID(), "kg", true)

    private val stock = object : MaterialStock {
        override fun list(group: GroupId, plant: PlantId): List<StockMaterial> = error("a janela de um material listou a fábrica")

        override fun listed(group: GroupId, plant: PlantId, material: UUID) = paper.takeIf { it.id == material }

        override fun balance(group: GroupId, plant: PlantId, material: UUID, cursor: String?, releasesAfter: String?): Balance =
            error("fora do caso")

        override fun receive(
            group: GroupId,
            plant: PlantId,
            material: UUID,
            request: UUID,
            actor: Actor,
            quantity: Quantity,
            unit: UUID,
        ): Balance = error("fora do caso")

        override fun reverse(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, source: UUID): Balance =
            error("fora do caso")

        override fun reversedMovements(plant: PlantId, among: Collection<UUID>): Set<UUID> = error("fora do caso")
    }

    private val windows = object : MaterialWindows {
        override fun totals(plant: PlantId, start: Instant, end: Instant, material: UUID?) =
            mapOf(paper.id to LedgerTotals(BigDecimal("5"), BigDecimal("1")))

        override fun reservedByMaterial(plant: PlantId, material: UUID?) = mapOf(paper.id to BigDecimal("2"))

        override fun free(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal> = error("fora do caso")

        override fun units(plant: PlantId, materials: Collection<UUID>): Map<UUID, UUID> = error("fora do caso")

        override fun current(plant: PlantId): Map<UUID, MaterialTotals> = error("fora do caso")

        override fun negative(plant: PlantId): List<StockAlert> = error("fora do caso")

        override fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse> =
            listOf(ItemUse(paper.id, start, Quantity.of(BigDecimal.ONE)))
    }

    @Test fun aWindowOfOneMaterialReadsOnlyThatMaterial() {
        fun window(material: UUID) = MaterialWindowQuery(stock, windows).between(group, plant, Instant.EPOCH, Instant.EPOCH, material)
        fun q(text: String) = Quantity.of(BigDecimal(text))
        assertEquals(listOf(MaterialBalance(paper.id, "Papel", "kg", q("5"), q("2"), q("3"), q("1"))), window(paper.id))
        assertEquals(emptyList<MaterialBalance>(), window(UUID.randomUUID()))
    }

    @Test fun usesComeFromTheLedger() {
        val uses = MaterialWindowQuery(stock, windows).uses(plant, Instant.EPOCH, Instant.EPOCH)
        assertEquals(listOf(ItemUse(paper.id, Instant.EPOCH, Quantity.of(BigDecimal.ONE))), uses)
    }
}
