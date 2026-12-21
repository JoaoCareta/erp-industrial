package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.stock.api.AssemblyEffect
import erp.stock.api.KitBalance
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/**
 * Kit de produtos (ADR 0028): a separação do kit tira os produtos do disponível na hora e do físico só na conferência; a perda
 * na etapa do kit devolve os produtos da unidade perdida, e o que a separação cancelada não usou volta ao disponível.
 */
@Tag("unit")
class BundleStockTest {
    private val bandana = UUID(0, 1)
    private val shuriken = UUID(0, 2)
    private val first = Separation(UUID(1, 1), 30, consumed = 12, cancelled = false, lost = 2)
    private val second = Separation(UUID(1, 2), 5, consumed = 1, cancelled = true)
    private val components = listOf(
        BundleComponent(first.id, bandana, 1),
        BundleComponent(first.id, shuriken, 2),
        BundleComponent(second.id, shuriken, 2),
    )

    /** 30 separadas, 10 conferidas e 2 perdidas: 18 aguardam; a cancelada só conta o que a conferência levou. */
    @Test fun aBundleSeparationHoldsItsProductsUntilTheCheck() {
        val effects = Bundles.effects(listOf(first, second), components)
        assertEquals(AssemblyEffect(used = 10, reserved = 18), effects[bandana])
        assertEquals(AssemblyEffect(used = 22, reserved = 36), effects[shuriken])
        assertEquals(emptyMap<UUID, AssemblyEffect>(), Bundles.effects(listOf(first), emptyList()))
    }

    /** A perda dá os produtos por livres: nem separados nem usados. */
    @Test fun aLostBundleGivesItsProductsBack() {
        val before = Bundles.effects(listOf(first.copy(consumed = 10, lost = 0)), components)
        val after = Bundles.effects(listOf(first), components)
        assertEquals(
            listOf(BundleShift(bandana, released = 2, restored = 0, separated = 0, used = 0)),
            Bundles.shifts(before, after).filter { it.product == bandana },
        )
    }

    /** Conferir solta da separação e usa; recontar para menos devolve à separação; nada muda, nada se grava. */
    @Test fun shiftsReleaseBeforeTheyTake() {
        val open = Bundles.effects(listOf(first.copy(consumed = 0, lost = 0)), components)
        val checked = Bundles.effects(listOf(first.copy(consumed = 4, lost = 0)), components)
        assertEquals(
            listOf(BundleShift(bandana, 4, 0, 0, 4), BundleShift(shuriken, 8, 0, 0, 8)),
            Bundles.shifts(open, checked),
        )
        assertEquals(listOf(BundleShift(bandana, 0, 4, 4, 0), BundleShift(shuriken, 0, 8, 8, 0)), Bundles.shifts(checked, open))
        assertEquals(emptyList<BundleShift>(), Bundles.shifts(open, open))
        assertEquals(listOf(BundleShift(bandana, 0, 0, 30, 0)), Bundles.shifts(emptyMap(), mapOf(bandana to AssemblyEffect(0, 30))))
        assertEquals(
            "Saldo de acabados insuficiente para o kit",
            assertThrows<DomainError.Conflict> { FinishedDebit.bundled(false) }.message,
        )
        FinishedDebit.bundled(true)
    }

    /** O separado sai do disponível e do livre de reserva; o usado sai também do físico. */
    @Test fun theBundleSideLeavesTheAvailable() {
        val balance = KitBalance(opening = 20, produced = 0, sold = 0, reserved = 4, disputed = 1, bundleSeparated = 3, bundleUsed = 2)
        assertEquals(18, balance.physical)
        assertEquals(10, balance.available)
        assertEquals(11, balance.unreserved)
    }

    /** O inventário inicial não desce abaixo do que a separação do kit já tirou do disponível. */
    @Test fun theOpeningCorrectionKeepsWhatABundleHolds() {
        val current = KitBalance(opening = 20, produced = 0, sold = 0, bundleSeparated = 6, bundleUsed = 4)
        FinishedOpening.requireCorrectable(current, 10)
        assertThrows<DomainError.Conflict> { FinishedOpening.requireCorrectable(current, 9) }
    }
}
