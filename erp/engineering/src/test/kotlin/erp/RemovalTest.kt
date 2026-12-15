package erp

import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.Removal
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Excluir versão da ficha (ADR 0020): o que prende a versão e o que a OS nova recebe. */
@Tag("unit")
class RemovalTest {
    private val part = Item(UUID.randomUUID(), Kind.PART, ItemInput("SUB-10", "Suporte"))

    @Test fun theOnlyVersionUsedInOtherSheetsStays() {
        val refused = assertThrows<DomainError.Conflict> { Removal.requireSparable(part, listOf(2)) { true } }
        assertEquals(
            "Esta é a única versão da ficha de SUB-10, usada em outras fichas. Publique outra antes de excluir esta",
            refused.message,
        )
        Removal.requireSparable(part, listOf(2)) { false }
    }

    /** Com outra versão para ficar no lugar, nem é preciso procurar quem cita a ficha. */
    @Test fun oneOfTwoVersionsCanGoEvenWhenTheSheetIsUsed() {
        Removal.requireSparable(part, listOf(1, 2)) { error("não deveria procurar") }
    }

    @Test fun aNewOrderRefusesARemovedVersion() {
        Removal.requireCurrent(2, removed = false)
        val refused = assertThrows<DomainError.Conflict> { Removal.requireCurrent(2, removed = true) }
        assertEquals("A V2 desta ficha foi excluída. Escolha outra versão", refused.message)
    }

    @Test fun theAuditSaysWhetherTheVersionWasKeptForTheOrders() {
        assertEquals("SUB-10 · Suporte · V2", Removal.detail(part, 2, erased = true))
        assertEquals("SUB-10 · Suporte · V2 (guardada para as OS)", Removal.detail(part, 2, erased = false))
    }
}
