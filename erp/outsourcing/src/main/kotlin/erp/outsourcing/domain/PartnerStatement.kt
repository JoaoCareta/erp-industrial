package erp.outsourcing.domain

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.Text
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.time.LocalDate

/** O dia do lote que o período conta: o da liberação para pagamento ou o do envio ao terceiro. */
enum class PeriodOf(override val key: String) : Keyed {
    RELEASE("release"),
    DISPATCH("dispatch"),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<PeriodOf>(text)) { "Escolha o período pela liberação ou pelo envio" }
    }
}

/** Período do resumo por terceiro. As duas datas são opcionais: sem uma delas, o período não tem aquele limite. */
data class LotPeriod(val by: PeriodOf, val from: LocalDate, val until: LocalDate) {
    companion object {
        fun of(by: String, from: LocalDate?, until: LocalDate?): LotPeriod {
            BusinessDate.ordered(from, until)
            return LotPeriod(PeriodOf.parse(by), from ?: BusinessDate.FIRST, until ?: BusinessDate.LAST_QUERY)
        }
    }
}

/** Um nome de terceiro como foi digitado e o número do último lote com essa grafia. */
data class Spelling(val name: String, val latestLot: Long)

/**
 * Os terceiros já usados nas remessas. O terceiro é o nome digitado: os que só diferem em maiúscula, acento ou espaço nas
 * pontas são o mesmo, mostrado com a grafia do lote mais recente.
 */
class Partners(spellings: List<Spelling>) {
    private val same = spellings.sortedByDescending { it.latestLot }.groupBy({ Text.key(it.name) }, { it.name })

    /** Um nome por terceiro, na ordem alfabética. */
    val names: List<String> = same.values.map { it.first() }.sortedWith(Text.ALPHABETICAL)

    fun shown(name: String): String = spellings(name).first()

    /** Todas as grafias do terceiro, da mais recente para a mais antiga; sem remessa com esse nome, só ele. */
    fun spellings(partner: String): List<String> = same[Text.key(partner)] ?: listOf(partner)
}

/** O que foi e voltou numa unidade de contrato: [lots] a [lost] no período, com os complementos em [sent]; [open] é de hoje. */
data class UnitMovement(val lots: Long, val sent: Long, val returned: Long, val lost: Long, val open: Long) {
    operator fun plus(other: UnitMovement) =
        UnitMovement(lots + other.lots, sent + other.sent, returned + other.returned, lost + other.lost, open + other.open)
}

/** O movimento de uma grafia numa unidade de contrato; [payable] soma só os lotes do período já liberados. */
data class PartnerMovement(val partner: String, val unit: ContractUnit, val openLots: Long, val moved: UnitMovement, val payable: Money)

/** Peças e kits ficam sempre separados; a unidade sem lote no período nem em aberto vem nula. Sem ver preços, [payable] é nulo. */
data class PartnerTotals(val lots: Long, val openLots: Long, val pieces: UnitMovement?, val kits: UnitMovement?, val payable: Money?) {
    companion object {
        fun of(movements: List<PartnerMovement>) = PartnerTotals(
            lots = movements.sumOf { it.moved.lots },
            openLots = movements.sumOf { it.openLots },
            pieces = movements.of(ContractUnit.PIECE),
            kits = movements.of(ContractUnit.KIT),
            payable = movements.fold(Money.ZERO) { sum, movement -> sum + movement.payable },
        )

        private fun List<PartnerMovement>.of(unit: ContractUnit) =
            filter { it.unit == unit }.map { it.moved }.reduceOrNull(UnitMovement::plus)
    }
}

data class PartnerRow(val partner: String, val totals: PartnerTotals)

/** Resumo por terceiro: uma linha por terceiro com lote no período ou com serviço em aberto hoje, e o total de todos. */
data class PartnerStatement(val partners: List<PartnerRow>, val total: PartnerTotals) {
    fun withoutPrices() = PartnerStatement(
        partners.map { it.copy(totals = it.totals.copy(payable = null)) },
        total.copy(payable = null),
    )

    companion object {
        fun of(partners: Partners, movements: List<PartnerMovement>) = PartnerStatement(
            movements.groupBy { partners.shown(it.partner) }
                .map { (partner, own) -> PartnerRow(partner, PartnerTotals.of(own)) }
                .sortedWith(compareBy(Text.ALPHABETICAL) { it.partner }),
            PartnerTotals.of(movements),
        )
    }
}
