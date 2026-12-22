package erp.production.domain

import erp.production.api.OrderStatus
import erp.shared.kernel.Search
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed

/** Filtros da lista de OS; nulos não filtram. [search] acha o número da OS ou parte do nome ou do código do produto. */
data class OrderFilter(val status: OrderStatus?, val search: String?) {
    /** O número da OS que a busca diz, com ou sem o rótulo e os zeros ("OS-0007", "os 7", "7"); nulo quando ela é só texto. */
    val number: Long? get() = search?.let(ORDER_NUMBER::matchEntire)?.let { it.groupValues[1].toLongOrNull() }

    companion object {
        private val ORDER_NUMBER = Regex("""(?:OS[-\s]*)?(\d+)""", RegexOption.IGNORE_CASE)

        fun of(status: String?, search: String?) = OrderFilter(
            status?.let { text -> ensureNotNull(keyed<OrderStatus>(text)) { "Situação da OS inválida" } },
            Search.of(search),
        )
    }
}
