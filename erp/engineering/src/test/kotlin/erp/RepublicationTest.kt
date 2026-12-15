package erp

import erp.engineering.domain.FrozenPart
import erp.engineering.domain.Republication
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/**
 * Composição, 4.5: a ficha da peça republicada deixa desatualizados os produtos cuja última versão congela a anterior, e
 * "Publicar nova versão" só parte da última versão do produto.
 */
@Tag("unit")
class RepublicationTest {
    private fun frozen(name: String, partVersion: Int) = FrozenPart(UUID.randomUUID(), name.take(3), name, 2, partVersion)

    /** Desatualizado é o produto que congela uma versão anterior à publicada da peça; o que congela a atual fica de fora. */
    @Test fun aProductIsOutdatedWhenItFreezesAnEarlierVersionOfThePart() {
        val village = frozen("Vila Natalina 2", 1)
        val house = frozen("Casinha", 2)
        val current = frozen("Chalé avulso", 3)
        assertEquals(listOf(village, house), Republication.outdated(listOf(village, house, current), 3))
        // A tela diz "{nome} · V{versão} usa a ficha V{versão da peça} desta peça".
        assertEquals(listOf("Vil", "Vila Natalina 2", 2, 1), village.let { listOf(it.code, it.name, it.version, it.partVersion) })
        assertEquals(emptyList<FrozenPart>(), Republication.outdated(listOf(village), 1))
    }

    /** Excluída a versão mais nova da peça, a anterior volta a ser a atual, e o produto que congelou a excluída também muda. */
    @Test fun aProductThatFreezesARemovedNewerVersionIsOutdatedToo() {
        val newer = frozen("Casinha", 3)
        assertEquals(listOf(newer), Republication.outdated(listOf(newer, frozen("Chalé avulso", 2)), 2))
    }

    /** A tela velha, que ainda mostra uma versão anterior do produto, recebe 409 em vez de publicar por cima da nova. */
    @Test fun onlyTheLatestVersionOfTheProductIsRepublished() {
        Republication.requireLatest(3, 3)
        val refused = assertThrows<DomainError.Conflict> { Republication.requireLatest(2, 3) }
        assertEquals("A versão 2 não é mais a última do produto; recarregue a ficha", refused.message)
    }
}
