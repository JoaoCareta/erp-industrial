package erp.harness

import erp.TableOwnershipTest
import tools.jackson.databind.JsonNode

/**
 * As leituras de um `select`, pelo plano (`EXPLAIN FORMAT=JSON`) e pelo rastro do otimizador (`optimizer_trace`) da mesma
 * execução.
 *
 * O plano diz o que o banco leria agora. Só ele não basta: com as poucas linhas de um teste, ler a fábrica inteira custa o mesmo
 * que usar o índice certo, e o banco escolhe um ou outro. O rastro diz o que não depende do tamanho: as faixas e as igualdades
 * que cada índice atende na condição do comando.
 */
class ReadPlan(plan: JsonNode, trace: JsonNode) {
    private val reads = reads(plan, UNION)
    private val texts = trace.all("expanded_query").map { it.stringValue() }
    private val prepared = trace.all("join_preparation").groupBy { it["select_id"].asInt(UNION) }
    private val served = trace.all("join_optimization").groupBy { it["select_id"].asInt(UNION) }
        .mapValues { (select, runs) -> runs.flatMap { served(select, it) }.toSet() }

    /**
     * As tabelas `GROWS` lidas por inteiro: o plano varre a tabela ou o índice (sem `limit`), ou usa da chave só a fábrica e o
     * grupo, e nenhum índice delas atenderia mais que isso. A leitura larga de um apelido que o rastro não liga a uma tabela
     * também entra: calada, ela esconderia uma dessas.
     */
    fun growing(): List<String> = reads.filter { it.wide && !it.derived }.flatMap { read ->
        val tables = tables(read)
        when {
            tables.isEmpty() -> listOf("apelido sem tabela (${read.alias})")
            (read.byKey && limited(read.select)) || read.alias in served[read.select].orEmpty() -> emptyList()
            else -> tables intersect TableOwnershipTest.grows
        }
    }.distinct().sorted()

    /**
     * O plano mostra o apelido: a tabela dele vem logo antes, no texto do próprio `select`. O da visão juntada fica à parte, e só
     * então a busca é nos outros: o mesmo apelido em dois `select` pode ser de tabelas diferentes.
     */
    private fun tables(read: Read): Set<String> {
        val named = Regex("""(?:from|join) \(*`?(\w+)`? `?${Regex.escape(read.alias)}`?(?!\w)""")
        fun List<String>.tables() = (flatMap { text -> named.findAll(text).map { it.groupValues[1] } } + read.alias).toSet() intersect known
        return own(read.select).tables().ifEmpty { texts.tables() }
    }

    /** O texto do próprio [select], sem o das visões e subconsultas dele. */
    private fun own(select: Int) = prepared[select].orEmpty().flatMap { it.steps("expanded_query") }.map { it.stringValue() }

    private fun limited(select: Int) = own(select).any { limit.containsMatchIn(it) }

    /**
     * Os apelidos de um `select` que algum índice atende além da fábrica e do grupo. A igualdade com outra tabela do mesmo `select`
     * só vale se a outra também for atendida: duas tabelas ligadas só entre si são lidas por inteiro.
     */
    private fun served(select: Int, optimized: JsonNode): Set<String> {
        val aliases = optimized.steps("table_dependencies").flatMap { it.values() }.map { it["table"].stringValue() }.toSet()
        val equalities = optimized.steps("ref_optimizer_key_uses").flatMap { it.values() }
            .filter { it["index"] != null && it["field"].stringValue() !in SCOPE }
            .map { use ->
                val alias = use["table"].stringValue()
                Use(alias, (aliases - alias).filter { mentions(use["equals"].stringValue(), it) }.toSet())
            }
        val ranges = optimized.steps("rows_estimation").flatMap { it.values() }.filter { it["range_analysis"]?.let(::narrows) == true }
            .map { Use(it["table"].stringValue(), emptySet()) }
        return reached(equalities + ranges, reads.filter { it.select == select && it.derived }.map { it.alias }.toSet())
    }

    /** Um uso de índice por [alias], que depende de [needs]: as outras tabelas com que a chave é comparada. */
    private data class Use(val alias: String, val needs: Set<String>)

    /** [derived]: o plano a mostra como o resultado de outro `select` (`<derived2>`) ou de uma função (`json_table`). */
    private data class Read(val select: Int, val alias: String, val access: String?, val keyParts: List<String>?, val derived: Boolean) {
        val byKey get() = access != "ALL"
        val wide get() = !byKey || access == "index" || (keyParts != null && SCOPE.containsAll(keyParts))
    }

    private companion object {
        /** As colunas que só dizem de quem é a linha: a leitura por elas é a história inteira da fábrica ou do grupo. */
        val SCOPE = setOf("plant_id", "group_id")

        /** A junção de um `union`: o banco a numera como `fake`, e ela não lê tabela. */
        const val UNION = 0
        val known = TableOwnershipTest.grows + TableOwnershipTest.bounded
        val limit = Regex(""" limit \S+$""")

        /** Todos os [name] de uma árvore, em qualquer profundidade. */
        fun JsonNode.all(name: String): List<JsonNode> = listOfNotNull(get(name)) + values().flatMap { it.all(name) }

        /** Os [name] que são passos deste bloco do rastro, sem os dos blocos de dentro. */
        fun JsonNode.steps(name: String): List<JsonNode> = get("steps").values().mapNotNull { it[name] }

        fun reads(node: JsonNode, outer: Int): List<Read> {
            val select = node["select_id"]?.asInt(UNION) ?: outer
            val read = node["table_name"]?.let { alias ->
                val parts = node["used_key_parts"]?.values()?.map { it.stringValue() }
                val name = alias.stringValue()
                val derived = name.startsWith("<") || node["table_function"] != null
                Read(select, name, node["access_type"]?.stringValue(), parts, derived)
            }
            return listOfNotNull(read) + node.values().flatMap { reads(it, select) }
        }

        fun mentions(expression: String, alias: String) = Regex("""(?<!\w)`?${Regex.escape(alias)}`?\.""").containsMatchIn(expression)

        /** Uma faixa que vai além da fábrica e do grupo, ou o índice percorrido aos saltos, uma entrada por grupo do `group by`. */
        fun narrows(analysis: JsonNode): Boolean {
            val columns = analysis["potential_range_indexes"]?.values().orEmpty().filter { it["key_parts"] != null }
                .associate { index -> index["index"] to index["key_parts"].values().map { it.stringValue() } }
            val byRange = analysis.all("range_scan_alternatives").flatMap { it.values() }.any { alternative ->
                val key = columns[alternative["index"]].orEmpty()
                val prefixes = key.indices.map { key.take(it + 1) }.filterNot(SCOPE::containsAll).map { it.joinToString(",", "(", ")") }
                alternative["ranges"].values().any { range -> prefixes.any { it in range.stringValue() } }
            }
            return byRange || analysis.all("potential_group_range_indexes").flatMap { it.values() }.any { it["usable"] == null }
        }

        tailrec fun reached(uses: List<Use>, before: Set<String>): Set<String> {
            val now = before + uses.filter { before.containsAll(it.needs) }.map { it.alias }
            return if (now == before) now else reached(uses, now)
        }
    }
}
