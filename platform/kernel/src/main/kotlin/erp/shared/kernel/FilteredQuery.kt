package erp.shared.kernel

/**
 * Consulta com filtros opcionais e paginação por chave: cada filtro só entra quando tem valor, com os argumentos na ordem
 * do texto, e [page] fecha com a ordem e o limite.
 */
class FilteredQuery(select: String, vararg first: Any) {
    private val sql = StringBuilder(select)
    private val args = first.toMutableList()

    /** ` and [condition]` com o [value], quando há valor. */
    fun and(condition: String, value: Any?): FilteredQuery = andAll(condition, value?.let { listOf(it) })

    /** ` and [condition]` com os [values], quando há valores. */
    fun andAll(condition: String, values: List<Any>?): FilteredQuery = apply {
        if (values == null) return@apply
        sql.append(" and ").append(condition)
        args.addAll(values)
    }

    /**
     * As linhas que vêm depois da página anterior numa ordem toda decrescente: [columns] são as colunas da ordem, separadas por
     * vírgula, e [position] é a última linha lida (nula na primeira página). O MariaDB não usa índice para comparar a tupla; o limite
     * repetido na primeira coluna não muda as linhas e deixa a leitura começar nela.
     */
    fun before(columns: String, position: List<Any>?): FilteredQuery = andAll(
        "${columns.substringBefore(',')}<=? and ($columns)<(${position.orEmpty().joinToString(",") { "?" }})",
        position?.let { it.take(1) + it },
    )

    /** O texto e os argumentos, com ` order by [order] limit ?` e o [limit] por último. */
    fun page(order: String, limit: Int): Pair<String, Array<Any>> = "$sql order by $order limit ?" to (args + limit).toTypedArray()
}
