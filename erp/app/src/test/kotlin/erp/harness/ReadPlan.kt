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
    private val prepared = trace.all("join_preparation").groupBy { it["select_id"].asInt(UNION) }
    private val served = trace.all("join_optimization").groupBy { it["select_id"].asInt(UNION) }
        .mapValues { (select, runs) -> runs.flatMap { served(select, it) }.toSet() }

    /**
     * As tabelas `GROWS` lidas por inteiro: o plano varre a tabela ou o índice (sem `limit`), ou usa da chave só a fábrica, e
     * nenhum índice delas atenderia mais que isso.
     */
    fun growing(): List<String> = reads.filter { it.wide && !(it.byKey && limited(it.select)) && it.alias !in served[it.select].orEmpty() }
        .flatMap { tables(it.select, it.alias) intersect TableOwnershipTest.grows }.distinct().sorted()

    /** O plano mostra o apelido: a tabela dele sai do texto do `select` e das visões juntadas nele, onde ela vem antes do apelido. */
    private fun tables(select: Int, alias: String): Set<String> {
        val named = Regex("""(?:from|join) \(*`?(\w+)`? `?${Regex.escape(alias)}`?(?!\w)""")
        return prepared[select].orEmpty().flatMap { it.all("expanded_query") }
            .flatMap { text -> named.findAll(text.stringValue()).map { it.groupValues[1] } }.toSet() + alias
    }

    private fun limited(select: Int) = prepared[select].orEmpty().flatMap { it.steps("expanded_query") }
        .any { limit.containsMatchIn(it.stringValue()) }

    /**
     * Os apelidos de um `select` que algum índice atende além da fábrica. A igualdade com outra tabela do mesmo `select` só vale
     * se a outra também for atendida: duas tabelas ligadas só entre si são lidas por inteiro.
     */
    private fun served(select: Int, optimized: JsonNode): Set<String> {
        val aliases = optimized.steps("table_dependencies").flatMap { it.values() }.map { it["table"].stringValue() }.toSet()
        val equalities = optimized.steps("ref_optimizer_key_uses").flatMap { it.values() }
            .filter { it["index"] != null && it["field"].stringValue() != PLANT }
            .map { use ->
                val alias = use["table"].stringValue()
                Use(alias, (aliases - alias).filter { mentions(use["equals"].stringValue(), it) }.toSet())
            }
        val ranges = optimized.steps("rows_estimation").flatMap { it.values() }.filter { it["range_analysis"]?.let(::narrows) == true }
            .map { Use(it["table"].stringValue(), emptySet()) }
        val derived = aliases.filter { tables(select, it).none(known::contains) }.toSet()
        return reached(equalities + ranges, derived)
    }

    /** Um uso de índice por [alias], que depende de [needs]: as outras tabelas com que a chave é comparada. */
    private data class Use(val alias: String, val needs: Set<String>)

    private data class Read(val select: Int, val alias: String, val access: String?, val keyParts: List<String>?) {
        val byKey get() = access != "ALL"
        val wide get() = !byKey || access == "index" || keyParts == listOf(PLANT)
    }

    private companion object {
        const val PLANT = "plant_id"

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
                Read(select, alias.stringValue(), node["access_type"]?.stringValue(), parts)
            }
            return listOfNotNull(read) + node.values().flatMap { reads(it, select) }
        }

        fun mentions(expression: String, alias: String) = Regex("""(?<!\w)`?${Regex.escape(alias)}`?\.""").containsMatchIn(expression)

        /** Uma faixa que vai além da fábrica, ou o índice que o banco percorre aos saltos, uma entrada por grupo do `group by`. */
        fun narrows(analysis: JsonNode): Boolean {
            val columns = analysis["potential_range_indexes"]?.values().orEmpty().filter { it["key_parts"] != null }
                .associate { index -> index["index"] to index["key_parts"].values().map { it.stringValue() } }
            val byRange = analysis.all("range_scan_alternatives").flatMap { it.values() }.any { alternative ->
                val prefixes = columns[alternative["index"]].orEmpty().runningReduce { prefix, column -> "$prefix,$column" } - PLANT
                alternative["ranges"].values().any { range -> prefixes.any { "($it)" in range.stringValue() } }
            }
            return byRange || analysis.all("potential_group_range_indexes").flatMap { it.values() }.any { it["usable"] == null }
        }

        tailrec fun reached(uses: List<Use>, before: Set<String>): Set<String> {
            val now = before + uses.filter { before.containsAll(it.needs) }.map { it.alias }
            return if (now == before) now else reached(uses, now)
        }
    }
}
