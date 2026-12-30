package erp.stock.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.stock.domain.MovementKind
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * Contar o estoque é do administrador (ADR 0054): o inventário inicial, o antigo ajuste para mais de peças e o estorno deles. O estorno
 * se decide pela origem na mesma conta, que o extrato nunca muda; sem ela, quem recusa é o lançamento. O inventário de material
 * e o de produto acabado têm rota própria, que já exige o administrador, como o ajuste do estoque (ADR 0055).
 */
@Service
class StockCounting(private val authorizer: Authorizer, private val accounts: MaterialAccounts, private val movements: PieceMovements) {
    fun authorizeReversal(access: PlantAccess, material: UUID, source: UUID) {
        val entries = accounts.keyed(access.plant, material, setOf(source))
        if (entries.any { it.requestId == source && it.kind == MovementKind.OPENING }) requireAdministrator(access)
    }

    fun authorize(access: PlantAccess, move: PartMove) {
        val undone = setOfNotNull(move.origin.takeIf { move.kind == PartMoveKind.REVERSAL })
        val kinds = movements.keyed(access.plant, undone).filter { it.partId == move.partId }.map { it.kind } + move.kind
        if (kinds.any { it.counting }) requireAdministrator(access)
    }

    private fun requireAdministrator(access: PlantAccess) {
        authorizer.require(access.actor, Permission.ADMIN_OPEN, access.plant)
    }
}
