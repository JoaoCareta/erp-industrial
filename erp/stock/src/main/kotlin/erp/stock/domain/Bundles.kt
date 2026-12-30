package erp.stock.domain

import erp.stock.api.Separation
import java.util.UUID

/** O que as separações montaram ([used]) e ainda reservam ([reserved]) de uma peça ou de um produto. */
data class AssemblyEffect(val used: Long, val reserved: Long)

/** Produto de uma separação de kit (ADR 0028): [perBundle] unidades dele em cada unidade do kit. */
data class BundleComponent(val separation: UUID, val product: UUID, val perBundle: Int)

/**
 * O que uma mudança nas separações de kit faz no saldo de acabados de [product]: o que sai do separado ([released]) e do usado
 * ([restored]) e o que entra no separado ([separated]) e no usado ([used]), sempre sem sinal.
 */
data class BundleShift(val product: UUID, val released: Long, val restored: Long, val separated: Long, val used: Long)

/**
 * Os produtos que as separações de kit seguram (ADR 0028). O separado sai do disponível de acabados na hora; o usado, que a
 * conferência levou, sai também do físico. A unidade perdida na etapa do kit entra no consumido da separação, mas não usou os
 * produtos: eles voltam ao disponível.
 */
object Bundles {
    /** Por produto: o usado ([AssemblyEffect.used]), das conferidas, e o separado ([AssemblyEffect.reserved]), das que aguardam. */
    fun effects(separations: List<Separation>, components: List<BundleComponent>): Map<UUID, AssemblyEffect> {
        val byId = separations.associateBy { it.id }
        return components.groupBy { it.product }.mapValues { (_, lines) ->
            val held = lines.mapNotNull { line -> byId[line.separation]?.let { it to line.perBundle.toLong() } }
            AssemblyEffect(
                held.sumOf { (separation, per) -> per * (separation.consumed - separation.lost) },
                held.sumOf { (separation, per) -> per * separation.outstanding() },
            )
        }.filterValues { held -> held.used != 0L || held.reserved != 0L }
    }

    /** O que muda de [before] para [after], por produto em ordem estável (a das travas da conta); o que não mudou fica de fora. */
    fun shifts(before: Map<UUID, AssemblyEffect>, after: Map<UUID, AssemblyEffect>): List<BundleShift> =
        (before.keys + after.keys).sorted().mapNotNull { product ->
            val was = before[product] ?: AssemblyEffect(0, 0)
            val now = after[product] ?: AssemblyEffect(0, 0)
            val separated = now.reserved - was.reserved
            val used = now.used - was.used
            BundleShift(product, (-separated).coerceAtLeast(0), (-used).coerceAtLeast(0), separated.coerceAtLeast(0), used.coerceAtLeast(0))
                .takeIf { separated != 0L || used != 0L }
        }
}
