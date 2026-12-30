package erp.shared.kernel

/**
 * Uma página de lista, com no máximo [SIZE] itens, na ordem da lista. [next] pede a página seguinte e é nulo na última.
 * O cursor guarda as chaves de ordenação da última linha lida, separadas por `~`. Ele não tem significado para o cliente.
 */
data class Page<T>(val items: List<T>, val next: String?) {
    fun <R> map(transform: (List<T>) -> List<R>) = Page(transform(items), next)

    companion object {
        const val SIZE = 100

        /**
         * [rows] vem do banco com até [SIZE] + 1 linhas. A linha a mais só diz que existe outra página.
         * O cursor sai da última linha lida, mesmo quando um filtro posterior esconde algumas linhas.
         */
        fun <R> of(rows: List<R>, key: (R) -> List<Any>): Page<R> {
            val shown = rows.take(SIZE)
            return Page(shown, if (rows.size > SIZE) key(shown.last()).joinToString("~") else null)
        }

        /** Como [of], para linhas lidas junto com uma coluna só de ordenação, que entra no cursor e não sai na página. */
        fun <T, K> ofKeyed(rows: List<Pair<T, K>>, key: (T, K) -> List<Any>): Page<T> =
            of(rows) { (item, extra) -> key(item, extra) }.map { page -> page.map { it.first } }
    }
}

/** Lê o cursor de uma [Page] já com os tipos de cada campo. Cursor malformado → 400. */
fun <T> pageCursor(text: String?, size: Int, read: (List<String>) -> T): T? {
    if (text == null) return null
    val parts = text.split('~')
    ensure(parts.size == size) { "Página inválida" }
    return runCatching { read(parts) }.getOrElse { throw DomainError.Invalid("Página inválida") }
}

/** Texto de busca de uma lista: limpo, até [MAX] caracteres, ou nulo quando vazio. */
object Search {
    const val MAX = 100

    fun of(raw: String?): String? {
        val text = raw?.let(Text::clean)?.takeIf { it.isNotEmpty() } ?: return null
        ensure(text.length <= MAX) { "Busque com até $MAX caracteres" }
        return text
    }

    /** Padrão `like` que acha [text] em qualquer posição, com `%`, `_` e `\` tratados como texto. */
    fun contains(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    /**
     * Condição que acha o padrão de [contains] em [column] sem diferenciar caixa nem acento ("sao jorge" acha "Ferragens São
     * Jorge"), como os nomes de produto, setor e perfil já são comparados. As colunas são binárias.
     */
    fun like(column: String) = "$column collate utf8mb4_unicode_ci like ?"
}

/**
 * Valores por lista num `in (...)` com parâmetros; não tem relação com o tamanho da página. A lista de pares leva a metade, e a de
 * trios, um terço: com 1000 valores o MariaDB troca a lista por uma subconsulta e pode ler a tabela inteira.
 */
const val IN_CHUNK = 500
