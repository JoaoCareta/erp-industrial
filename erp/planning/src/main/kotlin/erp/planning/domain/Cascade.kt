package erp.planning.domain

import erp.shared.kernel.Limits
import erp.shared.kernel.Quantity
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/**
 * Um item da cascata da quinzena: o que uma unidade dele leva de cada insumo ([inputs]), o livre de hoje, o que já está em
 * produção e o previsto da venda própria (só produto e kit). [whole] sobe a sugestão ao inteiro (a OS só aceita inteiro); a
 * matéria-prima sobe a duas casas.
 */
internal data class Node(
    val id: UUID,
    val inputs: Map<UUID, Quantity> = emptyMap(),
    val free: Quantity = Quantity.ZERO,
    val inProduction: Quantity = Quantity.ZERO,
    val forecast: Quantity = Quantity.ZERO,
    val whole: Boolean,
)

/** O pedido de um item (o previsto mais o que os consumidores pedem, por consumidor em [sources]) e a sugestão. */
internal data class Need(val id: UUID, val demand: Quantity, val sources: Map<UUID, Quantity>, val suggestion: Quantity)

/**
 * Desce a sugestão de cada item aos insumos, cada consumidor antes dos seus insumos (ordem topológica). Sugestão =
 * max(0, pedido − livre − em produção), arredondada para cima. O insumo que não é nó fica de fora; a Engenharia recusa o ciclo.
 */
internal fun cascade(nodes: Collection<Node>): Map<UUID, Need> {
    val byId = nodes.associateBy { it.id }
    val consumers = HashMap<UUID, Int>()
    nodes.forEach { node -> node.inputs.keys.filter(byId::containsKey).forEach { consumers.merge(it, 1, Int::plus) } }
    val ready = ArrayDeque(nodes.filter { it.id !in consumers })
    val asked = HashMap<UUID, MutableMap<UUID, BigDecimal>>()
    val needs = LinkedHashMap<UUID, Need>()
    while (ready.isNotEmpty()) {
        val node = ready.removeFirst()
        val sources = asked[node.id].orEmpty()
        val demand = sources.values.fold(node.forecast.value, BigDecimal::add)
        val suggestion = node.round((demand - node.free.value - node.inProduction.value).max(BigDecimal.ZERO))
        needs[node.id] = Need(node.id, Quantity.of(demand), sources.mapValues { Quantity.of(it.value) }, Quantity.of(suggestion))
        node.inputs.filterKeys(byId::containsKey).forEach { (input, perUnit) ->
            if (suggestion.signum() > 0) asked.getOrPut(input, ::HashMap)[node.id] = suggestion * perUnit.value
            if (consumers.merge(input, -1, Int::plus) == 0) ready.add(byId.getValue(input))
        }
    }
    check(needs.size == byId.size) { "Ficha em ciclo" }
    return needs
}

private fun Node.round(value: BigDecimal): BigDecimal = value.setScale(if (whole) 0 else Limits.TYPED_SCALE, RoundingMode.CEILING)
