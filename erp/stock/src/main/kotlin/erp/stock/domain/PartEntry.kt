package erp.stock.domain

import com.fasterxml.jackson.annotation.JsonInclude
import erp.shared.kernel.Money
import java.time.Instant
import java.util.UUID

/** Linha do histórico de peças: o servidor diz se o movimento já foi estornado, sem a tela precisar do histórico inteiro. */
data class PartEntry(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val physical: Int,
    val reserved: Int,
    val reason: String,
    val origin: UUID?,
    val reversed: Boolean,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val stage: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val unitCost: Money? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val orderId: UUID? = null,
    /** O número da OS do movimento de sistema, para a tela dizer qual OS recebeu ou mandou as peças ([PartDetail.numbered]). */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val orderNumber: Long? = null,
    /** O estorno ainda cabe ([reversibleWith]): a tela só oferece "Estornar movimento" com ele. */
    val reversible: Boolean = false,
    /** Quando foi lançado, em UTC (A2-28). */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val createdAt: Instant? = null,
    /** Quem lançou, só para quem vê `stock.data.people` ([PartDetail.people]); o movimento de sistema sem conta fica sem nome. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val actorName: String? = null,
    /** No estorno, o tipo do movimento que ele desfaz (A2-28). */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val originKind: PartMoveKind? = null,
) {
    /**
     * Manual, não estorno nem estornado e, na pronta, sem levar peças que a reserva automática já deu a uma OS: [ready] é o total
     * da pronta da peça ([takesGivenParts], a mesma regra do [PartLedger]).
     */
    fun reversibleWith(ready: PartStageTotal?): Boolean {
        val given = takesGivenParts(stage, -physical, ready?.allocated ?: 0, ready?.physical ?: 0)
        return kind.manual && kind != PartMoveKind.REVERSAL && !reversed && !given
    }
}

/**
 * Na pronta, a reserva automática não tira o físico: ele ainda conta as peças dadas às OS ([given]), reservadas enquanto a OS
 * está aberta (A2-26) e livres depois do encerramento. O estorno que tira [physical] da pronta leva só o que os movimentos de
 * pronta ([moved]) trouxeram menos o já dado; além disso, leva peças já reservadas para uma OS. Fora da pronta ([stage]) e sem
 * reserva automática vale só o livre.
 */
fun takesGivenParts(stage: String?, physical: Int, given: Long, moved: Long): Boolean =
    stage == null && given != 0L && physical < 0 && given - physical > moved
