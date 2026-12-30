package erp.engineering.application

import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID

/**
 * Salvar o rascunho do produto trava o catálogo do grupo antes de qualquer leitura, como excluir um cadastro (ADR 0010): o que a
 * ficha cita não sai entre a conferência e a gravação. O `CommandRacesTest` guarda o que fica no banco; aqui se prova a ordem.
 */
@Tag("unit")
class SheetLocksTest {
    private val group = GroupId("grupo")
    private val product = item(Kind.PRODUCT)
    private val wheel = item(Kind.PART)
    private val sheet = Sheet(listOf(PieceLine(wheel.id, 1, listOf(RouteStep("Corte")))), emptyList())
    private val draft = Draft(UUID.randomUUID(), 1, sheet)
    private val calls = mutableListOf<String>()
    private val answers = mapOf(
        "find" to product,
        "cited" to listOf(product, wheel),
        "draft" to draft,
        "publishedProducts" to emptyList<PublishedProductRow>(),
    )

    private fun item(kind: Kind) = Item(UUID.randomUUID(), kind, ItemInput("codigo", "Nome", ""))

    /** Uma porta que anota cada chamada, também a que ninguém previu; o nome vem sem o sufixo dos tipos `value class`. */
    private inline fun <reified T : Any> port(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            val name = method.name.substringBefore('-')
            calls += name
            answers[name]
        } as T

    private val sheets = port<SheetRepository>()
    private val catalog = CatalogService(
        port(),
        ItemPhotos(port(), port()),
        MaterialUse(port(), port(), port()),
        sheets,
        port(),
        port(),
        port(),
    )
    private val service = SheetService(sheets, catalog, port(), SheetComposition(port()), port(), port(), port())

    @Test fun aNewDraftLocksTheCatalogBeforeReading() {
        service.create(group, product.id, sheet)
        assertEquals("lockCatalog" to "insertDraft", calls.first() to calls.last(), "$calls")
    }

    @Test fun anEditedDraftLocksTheCatalogBeforeReading() {
        service.edit(group, product.id, draft.id, draft.revision, sheet)
        assertEquals("lockCatalog" to "updateDraft", calls.first() to calls.last(), "$calls")
    }
}
