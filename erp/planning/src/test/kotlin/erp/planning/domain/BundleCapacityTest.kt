package erp.planning.domain

import erp.stock.api.KitBalance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/** Kit de produtos (ADR 0028): a capacidade do kit vem do disponível de acabados de cada produto. */
@Tag("unit")
class BundleCapacityTest {
    private val bandana = UUID(0, 1)
    private val shuriken = UUID(0, 2)

    @Test fun aBundleCapacityComesFromTheAvailableOfEachProduct() {
        val balances = finishedBalances(
            mapOf(
                bandana to KitBalance(opening = 70, produced = 0, sold = 0, reserved = 4, bundleSeparated = 5),
                shuriken to KitBalance(opening = 100, produced = 0, sold = 0),
            ),
        )
        assertEquals(70L, balances.getValue(bandana).physical)
        assertEquals(61L, balances.getValue(bandana).free)
        val result = capacity(listOf(KitPart(bandana, "Bandana", 2), KitPart(shuriken, "Shuriken", 1)), balances)
        assertEquals(30L, result.kits)
        assertEquals(listOf(30L, 100L), result.parts.map { it.kits })
    }

    /** O ajuste abaixo do reservado (ADR 0055) deixa o livre negativo: ele aparece como é, e não se monta kit nenhum. */
    @Test fun aNegativeBalanceMakesNoBundle() {
        val balances = finishedBalances(mapOf(bandana to KitBalance(opening = 5, produced = 0, sold = 0, reserved = 8)))
        val result = capacity(listOf(KitPart(bandana, "Bandana", 2)), balances)
        assertEquals(listOf(-3L to 0L), result.parts.map { it.free to it.kits })
        assertEquals(0L, result.kits)
    }
}
