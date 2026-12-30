package erp.engineering.domain

import com.fasterxml.jackson.annotation.JsonInclude
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.notFound
import erp.shared.kernel.requireUnchanged
import java.util.UUID

/** Tipos de cadastro. Os nomes em minúsculas são o valor gravado e o segmento da rota. */
enum class Kind(override val key: String, val label: String) : Keyed {
    CATEGORY("category", "categoria"),
    UNIT("unit", "unidade"),
    MATERIAL("material", "material"),
    PRODUCT("product", "produto"),
    PART("part", "peça"),
    ;

    override fun toString() = key

    /** Somente matérias-primas têm classificação de produto intermediário: nos demais cadastros, a coluna gravada não vale. */
    fun intermediateProduct(stored: Boolean): Boolean? = stored.takeIf { this == MATERIAL }

    /** Somente produtos são marcados como kit (ADR 0028): nos demais cadastros, a coluna gravada não vale. */
    fun bundle(stored: Boolean): Boolean? = stored.takeIf { this == PRODUCT }

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<Kind>(text)) { "Tipo de cadastro desconhecido" }
    }
}

data class ItemInput(
    val code: String,
    val name: String,
    val dimension: String = "",
    val active: Boolean = true,
    val categoryId: UUID? = null,
    val unitId: UUID? = null,
    /** Somente matérias-primas têm classificação; nulo nos demais cadastros e, numa edição, mantém a classificação gravada. */
    val isIntermediateProduct: Boolean? = null,
    /**
     * Produto marcado como kit (ADR 0028); nulo nos demais cadastros e, numa edição, mantém a marca gravada. Fora do corpo
     * quando nulo, para as versões publicadas antes do kit continuarem iguais.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val isBundle: Boolean? = null,
)

/**
 * Cadastro do grupo. Uma ficha publicada guarda uma cópia deste registro. A [revision] avança a cada alteração (ADR 0043) e só
 * vem no cadastro lido para mostrar ou editar: a cópia da ficha não a leva, e o corpo das versões não muda.
 */
data class Item(
    val id: UUID,
    val kind: Kind,
    val value: ItemInput,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val revision: Int? = null,
) {
    /** Só cadastros ativos entram em fichas novas e em lançamentos novos. */
    fun usable(): Item = also { ensure(value.active) { "Cadastro inativo: ${value.code}" } }
}

/**
 * Regras de um cadastro: código e descrição obrigatórios e com teto, dimensão para unidades,
 * vínculo com categoria e unidade ativas e classificação de produto intermediário somente para matérias-primas.
 * A unicidade do código ignora caixa e acento (coluna `code_key`).
 */
object CatalogRules {
    const val CODE_MAX = 40
    const val DIMENSION_MAX = 80

    /** Fotos pertencem só aos itens de estoque: materiais e produtos. */
    fun requirePhotoAllowed(kind: Kind) =
        ensure(kind == Kind.MATERIAL || kind == Kind.PRODUCT) { "Fotos são exclusivas de materiais e produtos" }

    /** O cadastro [id] do tipo [kind] entre os já lidos ([found]); o que falta, ou é de outro tipo, está ausente. */
    fun pick(found: Map<UUID, Item>, id: UUID, kind: Kind): Item = found[id]?.takeIf { it.kind == kind } ?: missing(kind)

    fun missing(kind: Kind): Nothing = notFound("Cadastro ausente: ${kind.label}")

    fun validate(kind: Kind, input: ItemInput, references: (UUID, Kind) -> Item) {
        val clean = normalized(input)
        ensure(clean.code.length in 1..CODE_MAX && clean.name.length in 1..Limits.NAME) {
            "Informe código de até $CODE_MAX caracteres e descrição de até ${Limits.NAME}"
        }
        ensure(clean.dimension.length <= DIMENSION_MAX) { "Informe a dimensão com até $DIMENSION_MAX caracteres" }
        ensure(kind == Kind.MATERIAL || input.isIntermediateProduct != true) {
            "Somente materiais podem ser classificados como produtos intermediários"
        }
        ensure(kind == Kind.PRODUCT || input.isBundle != true) { "Somente produtos podem ser kits" }
        if (kind == Kind.UNIT) ensure(clean.dimension.isNotEmpty()) { "Informe a dimensão" }
        if (kind == Kind.MATERIAL) {
            references(ensureNotNull(input.categoryId) { "Informe a categoria" }, Kind.CATEGORY).usable()
            references(ensureNotNull(input.unitId) { "Informe a unidade" }, Kind.UNIT).usable()
        } else {
            ensure(input.categoryId == null && input.unitId == null) { "Vínculos exclusivos de matéria-prima" }
        }
    }

    /**
     * Excluir é definitivo e vale só para cadastro que nada usa. Um item citado numa ficha (rascunho ou versão
     * publicada) fica, e quem quer tirá-lo de uso o desativa: as fichas continuam apontando para ele.
     */
    fun requireRemovable(item: Item, inSheets: Boolean) = ensureNoConflict(!inSheets) {
        "${item.value.code} está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo"
    }

    /** Como [requireRemovable] para os demais registros (estoque, compra, ordem, venda, outro cadastro), que o banco barra. */
    fun requireDeleted(item: Item, deleted: Boolean) =
        ensureNoConflict(deleted) { "${item.value.code} já foi usado em outros registros. Desative o cadastro em vez de excluí-lo" }

    /** O código é único no grupo, sem caixa, acento nem invisíveis; o banco barra a repetição e a recusa nasce aqui. */
    fun requireUniqueCode(written: Boolean) = ensureNoConflict(written) { "Código já cadastrado" }

    /** A edição parte da [revision] que a tela mostrava; o cadastro novo ([current] nulo) não tem com o que comparar (ADR 0043). */
    fun requireCurrent(current: Item?, revision: Int?) {
        if (current != null) requireUnchanged(current.revision, revision)
    }

    /** A edição repete o que já está gravado em [current]; a marca que não veio é a que ele tem (ADR 0043). */
    fun unchanged(current: Item, input: ItemInput) = marked(normalized(input), current.value) == marked(current.value, current.value)

    /** A foto enviada, já codificada de novo, é a gravada; nulas, o item não tinha foto e continua sem. */
    fun samePhoto(stored: PhotoContent?, sent: PhotoContent?) = stored?.bytes.contentEquals(sent?.bytes)

    private fun marked(input: ItemInput, stored: ItemInput) = input.copy(
        isIntermediateProduct = (input.isIntermediateProduct ?: stored.isIntermediateProduct) == true,
        isBundle = (input.isBundle ?: stored.isBundle) == true,
    )

    /**
     * Material usado não troca de unidade: o saldo ([stocked]), a quantidade da ficha publicada e o preço ([used]) estão gravados
     * nela. O cadastro novo e os demais tipos não têm essa trava.
     */
    fun requireUnitKept(kind: Kind, current: Item?, input: ItemInput, stocked: (UUID) -> Boolean, used: (UUID) -> Boolean) {
        if (current == null || kind != Kind.MATERIAL || current.value.unitId == input.unitId) return
        ensureNoConflict(!stocked(current.id)) {
            "Este material já tem estoque lançado nesta unidade. Para usar outra unidade, cadastre um material novo"
        }
        ensureNoConflict(!used(current.id)) {
            "Este material já está em ficha publicada ou tem preço nesta unidade. Para usar outra unidade, cadastre um material novo"
        }
    }

    /** Produto com ficha já publicada não troca entre produto e kit: as versões e as OS dele seguem o que ele era. */
    fun requireBundleKept(kind: Kind, current: Item?, input: ItemInput, published: (UUID) -> Boolean) {
        val wanted = input.isBundle ?: return
        if (current == null || kind != Kind.PRODUCT || wanted == (current.value.isBundle == true)) return
        ensureNoConflict(!published(current.id)) {
            "Este produto já tem ficha publicada: para trocar entre produto e kit, cadastre outro item"
        }
    }

    fun normalized(input: ItemInput) =
        input.copy(code = Text.clean(input.code), name = Text.clean(input.name), dimension = Text.clean(input.dimension))
}

/** Rascunho editável de uma ficha. A revisão impede que duas edições concorrentes se sobreponham. */
data class Draft(val id: UUID, val revision: Int, val sheet: Sheet) {
    fun edit(expectedRevision: Int, published: Boolean, next: Sheet): Draft {
        requireChangeable(expectedRevision, published)
        return Draft(id, revision + 1, next)
    }

    /** Editar ou excluir pede a revisão que a pessoa viu e um rascunho ainda não publicado (a publicação o referencia). */
    fun requireChangeable(expectedRevision: Int, published: Boolean) = requireChangeable(revision, expectedRevision, published)

    fun requireRevision(expected: Int) = requireRevision(revision, expected)
}

/** Rascunho da ficha de um produto intermediário ou de uma peça ([sheet]), com a mesma revisão do rascunho da ficha do produto. */
data class ItemDraft<S>(val id: UUID, val revision: Int, val sheet: S) {
    fun edit(expectedRevision: Int, published: Boolean, next: S): ItemDraft<S> {
        requireChangeable(expectedRevision, published)
        return ItemDraft(id, revision + 1, next)
    }

    /** Editar ou excluir pede o mesmo que no rascunho do produto ([Draft.requireChangeable]). */
    fun requireChangeable(expectedRevision: Int, published: Boolean) = requireChangeable(revision, expectedRevision, published)

    fun requireRevision(expected: Int) = requireRevision(revision, expected)
}

private fun requireChangeable(revision: Int, expected: Int, published: Boolean) {
    if (revision != expected || published) conflict("O rascunho foi alterado ou já publicado")
}

private fun requireRevision(revision: Int, expected: Int) {
    if (revision != expected) conflict("O rascunho foi alterado")
}
