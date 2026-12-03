package erp.engineering.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Keyed
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.util.UUID

/** Tipos de cadastro. Os nomes em minúsculas são o valor gravado e o segmento da rota. */
enum class Kind(override val key: String) : Keyed {
    CATEGORY("category"),
    UNIT("unit"),
    MATERIAL("material"),
    PRODUCT("product"),
    PART("part"),
    ;

    override fun toString() = key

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
    val isSubproduct: Boolean? = null,
)

/** Cadastro do grupo. Uma ficha publicada guarda uma cópia deste registro. */
data class Item(val id: UUID, val kind: Kind, val value: ItemInput) {
    /** Só cadastros ativos entram em fichas novas e em lançamentos novos. */
    fun usable(): Item = also { ensure(value.active) { "Cadastro inativo: ${value.code}" } }
}

/**
 * Regras de um cadastro: código e descrição obrigatórios, dimensão para unidades,
 * vínculo com categoria e unidade ativas e classificação de subproduto somente para matérias-primas.
 */
object CatalogRules {
    /** Fotos pertencem só aos itens de estoque: materiais e produtos. */
    fun requirePhotoAllowed(kind: Kind) =
        ensure(kind == Kind.MATERIAL || kind == Kind.PRODUCT) { "Fotos são exclusivas de materiais e produtos" }

    fun validate(kind: Kind, input: ItemInput, references: (UUID, Kind) -> Item) {
        ensure(input.code.isNotBlank() && input.name.isNotBlank()) { "Informe código e descrição" }
        ensure(kind == Kind.MATERIAL || input.isSubproduct != true) { "Somente materiais podem ser classificados como subprodutos" }
        if (kind == Kind.UNIT) ensure(input.dimension.isNotBlank()) { "Informe a dimensão" }
        if (kind == Kind.MATERIAL) {
            references(ensureNotNull(input.categoryId) { "Informe a categoria" }, Kind.CATEGORY).usable()
            references(ensureNotNull(input.unitId) { "Informe a unidade" }, Kind.UNIT).usable()
        } else {
            ensure(input.categoryId == null && input.unitId == null) { "Vínculos exclusivos de matéria-prima" }
        }
    }

    fun normalized(input: ItemInput) = input.copy(code = input.code.trim(), name = input.name.trim())
}

/** Rascunho editável de uma ficha. A revisão impede que duas edições concorrentes se sobreponham. */
data class Draft(val id: UUID, val revision: Int, val sheet: Sheet) {
    fun edit(expectedRevision: Int, published: Boolean, next: Sheet): Draft {
        if (revision != expectedRevision || published) throw DomainError.Conflict("O rascunho foi alterado ou já publicado")
        return Draft(id, revision + 1, next)
    }

    fun requireRevision(expected: Int) {
        if (revision != expected) conflict("O rascunho foi alterado")
    }
}
