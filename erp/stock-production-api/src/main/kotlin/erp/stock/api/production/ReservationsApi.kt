package erp.stock.api.production

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.LocalDateTime
import java.util.UUID

/** Uma linha da reserva de uma OS, com o nome e a unidade que a recusa usa para dizer o que falta (composição, 5.1). */
data class ReservationLine(val materialId: UUID, val unitId: UUID, val quantity: Quantity, val name: String, val unitCode: String)

/** A baixa de uma OS ([orderId]) com a chave do apontamento ([reportId]). */
data class OrderDebit(val orderId: UUID, val reportId: UUID, val lines: List<ReservationLine>)

/** Uma OS liberada com falta de um material (composição, 5.7): a unidade e o necessário dele na OS. */
data class WaitingReservation(val orderId: UUID, val materialId: UUID, val unitId: UUID, val required: Quantity)

/**
 * Implementado pela Produção (ADR 0002): as OS liberadas e abertas da fábrica que ficaram com falta de algum dos [materials],
 * na ordem de liberação (a mais antiga primeiro), uma linha por material que faltou. Lida na transação de uma entrada de saldo
 * livre, sob a trava da conta do material, para a OS reservar o que chegou (composição, 5.7).
 */
fun interface WaitingOrders {
    fun waiting(plant: PlantId, materials: Collection<UUID>): List<WaitingReservation>
}

/** Reservas de material por OS. Todos os métodos rodam na transação do chamador. */
interface StockReservations {
    /**
     * Reserva todas as [lines] ou recusa dizendo o que falta. Com [partial] ("Liberar mesmo assim", composição, 5.5a), reserva
     * de cada material o menor entre o pedido e o livre e devolve o que reservou; a linha sem saldo não volta. O que as peças
     * do estoque poupam ([spared], Decisão 9 do plano do estoque de peças) entra reservado e devolvido ao mesmo tempo: o total
     * reservado conta o necessário inteiro, e a falta e a cobertura não pedem o que as peças já cobrem. Material sem conta não
     * tem o que lançar.
     */
    fun reserve(
        plant: PlantId,
        orderId: UUID,
        lines: List<ReservationLine>,
        partial: Boolean = false,
        spared: List<ReservationLine> = emptyList(),
    ): List<ReservationLine>

    /**
     * Trava de uma vez as contas dos [materials], na mesma ordem da baixa e da devolução: quem vai baixar uns e devolver outros
     * trava todos antes. O material sem conta na fábrica não tem o que travar.
     */
    fun lock(plant: PlantId, materials: Collection<UUID>)

    /**
     * A baixa de cada apontamento de [debits], um movimento por material. Cada material sai da reserva da OS, depois do
     * saldo livre, e o que passar dos dois deixa o estoque negativo e publica `StockWentNegative` (Economia). O material ativo do
     * [group] que ainda não tem conta na fábrica abre a conta, como na primeira entrada, e fica negativo. Só recusa o material
     * sem conta e fora do cadastro ativo, dizendo o que falta, e nada sai. A perda do encerramento usa o id da OS como
     * chave do apontamento: o encerramento é único por OS e a sua repetição não baixa de novo. Várias OS saem com uma trava e
     * uma leitura: o livre e as entradas internas que uma toma somem para a seguinte.
     */
    fun consume(group: GroupId, plant: PlantId, debits: List<OrderDebit>, actor: Actor, occurredAt: LocalDateTime)

    /**
     * Devolve cada baixa do apontamento [reportId] ainda não devolvida, com um movimento `MovementKind.RETURN` da quantidade
     * inteira. Desfaz exatamente o que aquela baixa tirou: o que saiu da reserva da OS volta à reserva; o que veio do saldo livre
     * (e entrou na reserva só para a baixa) sai da reserva e volta ao livre, com o que tinha passado do livre. Vale por
     * apontamento, mesmo com vários na mesma OS. Publica `MaterialPosted` de cada material devolvido.
     */
    fun restore(plant: PlantId, orderId: UUID, reportId: UUID, actor: Actor, occurredAt: LocalDateTime)

    /**
     * Devolve o que sobrou da reserva de cada material; o material que nunca teve conta na fábrica não tem o que devolver. O
     * que volta ao livre cobre a falta das outras OS liberadas com falta (composição, 5.7).
     */
    fun releaseRemaining(plant: PlantId, order: UUID, materials: List<UUID>)

    /**
     * As OS que receberam peças do estoque reservam menos (Decisão 9 do plano do estoque de peças): cada uma devolve ao livre
     * as suas [lines] (OS → linhas), no máximo o que resta da reserva de cada material, sem mexer no reservado. O que passa do
     * resto (a falta da liberação, a baixa além da reserva) entra reservado e devolvido, como o que as peças poupam na
     * liberação: a falta da OS não volta a pedir o que as peças cobrem. O que volta ao livre cobre a falta das outras OS
     * liberadas com falta (composição, 5.7). O material sem conta na fábrica não tem o que lançar.
     */
    fun reduce(plant: PlantId, lines: Map<UUID, List<ReservationLine>>)

    /**
     * O que já cobre o necessário de cada material de cada OS entre [orders]: o total reservado (inclusive o que foi baixado)
     * mais o que as baixas dela sem devolução tiraram além do livre (o estoque negativo); a OS sem reserva nem baixa fica de
     * fora. A falta que resta de uma OS liberada com falta é o necessário menos esse total (composição, 5.7). Com [initial], a
     * reserva inicial que a tela mostra: sem o que nunca foi reserva da OS, o poupado pelas peças do estoque e a perda baixada
     * no encerramento.
     */
    fun reserved(plant: PlantId, orders: Collection<UUID>, initial: Boolean = false): Map<UUID, Map<UUID, Quantity>>

    /**
     * O que ainda está reservado de cada material de cada OS entre [orders]: o reservado menos o baixado e o que voltou ao
     * livre (as peças do estoque, o encerramento). A OS sem reserva fica de fora.
     */
    fun left(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>>
}
