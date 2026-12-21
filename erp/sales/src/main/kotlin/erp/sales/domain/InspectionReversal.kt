package erp.sales.domain

import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.notFound
import java.time.LocalDate
import java.util.UUID

/** Uma inspeção física da remessa; [reversedOn] é a data do estorno dela, quando houver. */
data class Inspection(
    val id: UUID,
    val date: LocalDate,
    val good: Int,
    val damaged: Int,
    val reason: String,
    val reversedOn: LocalDate? = null,
)

/** O estorno gravado de uma inspeção, com a chave do pedido que o gravou. */
data class StoredReversal(val key: UUID, val reversal: InspectionReversal)

/**
 * Estorno da inspeção lançada errada (Dia na fábrica, A1-36): tira do estoque de acabados os kits aproveitáveis que ela
 * devolveu e libera os kits estornados da remessa para uma nova inspeção. Uma vez por inspeção, só de inclusão.
 */
data class InspectionReversal(val date: LocalDate, val reason: String) {
    init {
        ensure(reason.length in 1..Limits.NOTE) { "Informe o motivo" }
    }

    /** Falso na repetição da mesma chave; [available] é o disponível de acabados do produto. */
    fun reverses(inspection: Inspection, key: UUID, stored: StoredReversal?, available: Long): Boolean {
        if (stored != null) {
            ensureNoConflict(stored.key == key) { "Esta inspeção já foi estornada" }
            ensureNoConflict(stored.reversal == this) { "Chave já utilizada em outro lançamento" }
            return false
        }
        ensureNoConflict(date >= inspection.date) { "A data do estorno não pode ser anterior à data da inspeção" }
        ensureNoConflict(inspection.good <= available) {
            "O estorno tira ${counted(inspection.good, "unidade aproveitável", "unidades aproveitáveis")} do estoque de acabados; " +
                "disponível: ${kits(available)}"
        }
        return true
    }

    companion object {
        fun of(date: LocalDate, reason: String) = InspectionReversal(date, Text.clean(reason))

        /** A baixa do inspecionado é condicional no banco; sob a trava da venda ela não falha, e a recusa protege a corrida. */
        fun recorded(debited: Boolean) = ensureNoConflict(debited) { "A inspeção já saiu do inspecionado da venda" }
    }
}

/** A inspeção [id] desta remessa; outra chave é ausente. */
fun List<Inspection>.inspection(id: UUID): Inspection = find { it.id == id } ?: notFound("Inspeção ausente nesta expedição")
