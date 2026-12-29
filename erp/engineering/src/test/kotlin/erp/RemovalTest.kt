package erp

import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.Removal
import erp.shared.kernel.DomainError
import erp.shared.kernel.conflict
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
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
            "Esta é a única versão da ficha de SUB-10, usada em outras fichas ou em versões guardadas para as OS. Publique outra antes de excluir esta",
            refused.message,
        )
        Removal.requireSparable(part, listOf(2)) { false }
    }

    /** Com outra versão para ficar no lugar, nem é preciso procurar quem cita a ficha. */
    @Test fun oneOfTwoVersionsCanGoEvenWhenTheSheetIsUsed() {
        Removal.requireSparable(part, listOf(1, 2)) { error("não deveria procurar") }
    }

    /** Só a exclusão da versão mais nova traz a anterior de volta; a do meio não muda a que vale. */
    @Test fun thePreviousVersionReturnsOnlyWhenTheNewestLeaves() {
        assertEquals(2, Removal.returning(4, listOf(1, 2, 4)))
        assertNull(Removal.returning(2, listOf(1, 2, 4)))
        assertNull(Removal.returning(1, listOf(1)))
    }

    /**
     * ADR 0027: a ficha guardada do produto intermediário que voltou a matéria-prima não muda, e nenhuma versão dela sai; assim, ao voltar a
     * produto intermediário, ele não fecha ciclo com as fichas publicadas enquanto isso.
     */
    @Test fun onlyAnItemThatHasSheetsNowLosesAVersion() {
        fun material(intermediateProduct: Boolean) =
            Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput("PP-1", "Placa", isIntermediateProduct = intermediateProduct))
        for (owner in listOf(part, material(true), part.copy(kind = Kind.PRODUCT))) assertSame(owner, Removal.owner(owner))
        val refused = assertThrows<DomainError.NotFound> { Removal.owner(material(false)) }
        assertEquals("Cadastro ausente: produto intermediário", refused.message)
    }

    @Test fun theReturningProductSheetSaysWhyItCouldNotBePublishedToday() {
        Removal.requirePublishable(2, 1) {}
        val refused = assertThrows<DomainError.Conflict> {
            Removal.requirePublishable(2, 1) { conflict("A ficha forma um ciclo com outra ficha publicada") }
        }
        assertEquals(
            "Sem a V2 volta a valer a V1, que hoje não poderia ser publicada. A ficha forma um ciclo com outra ficha publicada. " +
                "Publique outra versão antes de excluir a V2",
            refused.message,
        )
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
