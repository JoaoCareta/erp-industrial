package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.Separation
import java.util.UUID

/**
 * A separação do Planejamento na OS com roteiro do produto (A2-31): os kits separados entram na 1ª etapa dele
 * ([RoutingProgress.balances]), passam pelo roteiro como os da OS e só chegam à conferência embalados. Sem roteiro do produto, a
 * separação monta o kit e ele vai direto à conferência ([ReceiptPolicy.unchecked]). A separação grava o que a OS tinha quando foi
 * feita (R2-07): as prontas que tirou dela ([Separation.held]) e os kits que a 1ª etapa já tinha tomado
 * ([Separation.assembledBefore]); a OS lê as separações dela em [ProductionOrder.separations].
 */
object SeparatedKits {
    /** Os kits das [separations]: a ativa inteira, a cancelada no que saiu dela (conferido ou perdido no roteiro, R2-03). */
    fun of(separations: List<Separation>): Long = separations.sumOf { kits(it) }

    private fun kits(separation: Separation) = (if (separation.cancelled) separation.consumed else separation.quantity).toLong()

    /**
     * Os kits de cada uma das [separations] que já saíram da fila da 1ª etapa do roteiro do produto, dos [taken] que saíram dela,
     * tomados pela etapa ou mandados ao terceiro (R2-07): saem primeiro os kits separados que esperam nela, mas só depois de a
     * separação existir, na ordem das separações.
     */
    fun used(separations: List<Separation>, taken: Long): Map<UUID, Long> {
        var end = 0L
        return separations.filter { kits(it) > 0 }.associate { separation ->
            val start = maxOf(separation.assembledBefore.toLong(), end)
            end = start + kits(separation)
            separation.id to (taken - start).coerceIn(0, kits(separation))
        }
    }

    /**
     * As prontas da peça [index] da OS que as [separations] tiraram dela (R2-07): as da ativa, e as dos kits que saíram da
     * cancelada. Elas não fecham kits da OS nem ficam guardadas para ela; a OS antiga sem a peça gravada não tem.
     */
    fun held(order: ProductionOrder, separations: List<Separation>, index: Int): Long {
        val piece = order.pieces[index]
        val part = piece.partId ?: return 0
        return separations.sumOf {
            val held = (it.held[part] ?: 0).toLong()
            if (it.cancelled) minOf(held, it.consumed.toLong() * piece.perKit) else held
        }
    }

    /**
     * Os kits que a 1ª etapa do roteiro do produto tomou: os concluídos ou perdidos nela pelos [reports] (R2-03) e os que o
     * terceiro recebeu para fazê-la; sem o roteiro, zero.
     */
    fun taken(order: ProductionOrder, reports: List<StageReport>): Long =
        reported(order, reports) + PartnerWork.firstStep(order).sumOf { it.sent }

    /** Os kits que a fábrica apontou na 1ª etapa do roteiro do produto. */
    private fun reported(order: ProductionOrder, reports: List<StageReport>) =
        reports.filter { !it.reversed && it.pieceIndex == order.pieces.size && it.stepIndex == 0 }.sumOf { it.quantity.toLong() + it.lost }

    /** Os kits que saíram da fila da 1ª etapa: os que ela tomou ([taken]) e os mandados ao terceiro na remessa por kit. */
    private fun out(order: ProductionOrder, reports: List<StageReport>) = taken(order, reports) + order.sentKits

    /**
     * Dos kits mandados ao terceiro, os que saíram da fila da 1ª etapa do produto: até os separados que esperavam nela, das
     * [separated] unidades que ela recebeu, mais os [kits] que as peças da OS fecharam. Os outros foram antes de haver peça
     * pronta: o terceiro monta com as dele, e os que a OS fechar depois saem por eles.
     */
    internal fun sent(order: ProductionOrder, reports: List<StageReport>, kits: Long, separated: Long): Long {
        if (order.sentKits == 0L) return 0
        val waiting = used(order.separations, out(order, reports)).values.sum() - taken(order, reports)
        return minOf(order.sentKits, waiting.coerceIn(0, separated) + kits)
    }

    /** Os kits que foram ao terceiro sem sair da fila da 1ª etapa do produto ([sent]). */
    private fun unbacked(order: ProductionOrder, reports: List<StageReport>): Long {
        val kits = RoutingProgress.kits(order, reports)
        return order.sentKits - sent(order, reports, kits, minOf(of(order.separations), maxOf(0, order.quantity - kits)))
    }

    /** A 1ª etapa do roteiro do produto ([steps]) com os kits [entering] das separações que ainda esperam nela ("N do estoque"). */
    internal fun waiting(order: ProductionOrder, reports: List<StageReport>, entering: Long, steps: List<StepBalance>): List<StepBalance> {
        val first = steps.first()
        val waiting = entering - used(order.separations, out(order, reports)).values.sum()
        return listOf(first.copy(fromStock = waiting.coerceIn(0, maxOf(0, first.available)))) + steps.drop(1)
    }

    /**
     * Os [kits] novos, com as prontas [held] que tiram da OS, cabem na 1ª etapa do produto: no lote, além do que as peças da OS
     * fecham e as separações dela já trouxeram. Devolve os kits que já saíram da fila da 1ª etapa ([before]); sem roteiro do
     * produto, zero.
     */
    fun requireSeparable(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>): Int {
        if (order.productSteps.isEmpty()) return 0
        val taken = before(order, reports)
        val room = room(order, reports, kits, held, taken)
        ensureNoConflict(room >= kits) {
            val step = "A etapa ${order.productSteps.first().name}"
            when (room) {
                0L -> "$step já tem as unidades do lote inteiro desta OS"
                1L -> "$step só recebe mais 1 unidade nesta OS"
                else -> "$step só recebe mais $room unidades nesta OS"
            }
        }
        return taken
    }

    /**
     * Os kits que a separação ainda leva à [order] (R2-02): o maior número que cabe na 1ª etapa do produto, com as prontas que a
     * OS guarda ([held]) tiradas primeiro, como faz a separação; sem roteiro do produto, o lote. O kit perdido no roteiro e o que
     * a 1ª etapa tomou não voltam a caber, mesmo com a conferência corrigida para menos.
     */
    fun room(order: ProductionOrder, reports: List<StageReport>, held: Map<UUID, Long>): Int {
        if (order.productSteps.isEmpty()) return order.quantity
        val taken = before(order, reports)

        // Cada kit a mais tira da OS no máximo as prontas de um kit, que fechariam no máximo 1 kit: cabe até um ponto, e depois não.
        fun fits(kits: Int) = kits <= room(order, reports, kits, fromHeld(order, kits, held), taken)
        var (low, high) = 0 to order.quantity
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /**
     * Os kits que já saíram da fila da 1ª etapa quando a separação é feita. Os que ainda estão com o terceiro sem peças da OS
     * ([unbacked]) ficam de fora: a separação nova sai por eles.
     */
    private fun before(order: ProductionOrder, reports: List<StageReport>): Int =
        (out(order, reports) - minOf(unbacked(order, reports), order.awayKits)).toInt()

    /**
     * O lugar na 1ª etapa do produto com os [kits] novos, que tiram [held] da OS: o lote menos o que as peças da OS fecham, as
     * separações dela e os kits que o terceiro montou com as peças dele e já devolveu ou perdeu.
     */
    private fun room(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>, taken: Int): Long {
        val after = order.withSeparations(order.separations + Separation(UUID(0, 0), kits, 0, false, taken, held))
        val settled = maxOf(0, unbacked(order, reports) - order.awayKits)
        return maxOf(0, order.quantity - RoutingProgress.kits(after, reports) - of(order.separations) - settled)
    }

    /** As prontas que a separação de [kits] tira da OS: das que ela guarda ([held]), até as dos kits, por peça. */
    private fun fromHeld(order: ProductionOrder, kits: Int, held: Map<UUID, Long>): Map<UUID, Int> = order.pieces
        .mapNotNull { piece -> piece.partId?.let { it to minOf(held.getOrDefault(it, 0L), kits.toLong() * piece.perKit).toInt() } }.toMap()

    /**
     * Cancelar a separação [id] da [order] tira da 1ª etapa do produto os kits que ela ainda não entregou: nem a etapa nem o
     * terceiro podem ter tomado kit dela (R2-07), e os outros precisam estar parados.
     */
    fun requireCancellable(order: ProductionOrder, reports: List<StageReport>, id: UUID) {
        if (order.productSteps.isEmpty()) return
        val out = used(order.separations, out(order, reports)).getOrDefault(id, 0L)
        ensureNoConflict(out == 0L || used(order.separations, reported(order, reports)).getOrDefault(id, 0L) > 0) {
            "As unidades desta separação já foram ao terceiro: ela sai com a devolução ou a perda delas"
        }
        val cancelled = order.withSeparations(order.separations.map { if (it.id == id) it.copy(cancelled = true) else it })
        val after = RoutingProgress.balances(cancelled, reports)[order.pieces.size].first()
        ensureNoConflict(out == 0L && after.available >= 0) {
            "A etapa ${order.productSteps.first().name} já usou unidades desta separação: estorne os apontamentos dela antes de cancelar"
        }
    }

    /**
     * Dos [kits] de uma conferência (ou do acréscimo da recontagem), os que podem ser das separações da [order]: sem roteiro do
     * produto, todos; com ele, só os kits separados que a 1ª etapa ou o terceiro já tomou e nenhuma conferência nem perda levou
     * (R2-07).
     */
    fun checkable(order: ProductionOrder, reports: List<StageReport>, kits: Int): Int =
        if (order.productSteps.isEmpty()) kits else minOf(kits.toLong(), open(order, reports)).toInt()

    /** Os kits separados abertos da [order], somados ([open]). */
    private fun open(order: ProductionOrder, reports: List<StageReport>) = open(order.separations, out(order, reports)).values.sum()

    /**
     * Os kits de cada separação ativa que saíram da fila da 1ª etapa do produto, dos [taken], e que nenhuma conferência nem perda
     * levou (R2-07, decisão de 11/12/2026): as peças deles já são usadas na montagem, e a OS não encerra com eles ([requireClosable]).
     */
    fun open(separations: List<Separation>, taken: Long): Map<UUID, Long> {
        val used = used(separations, taken)
        return separations.filterNot { it.cancelled }.associate { it.id to maxOf(0, used.getOrDefault(it.id, 0L) - it.consumed) }
    }

    /** O encerramento espera cada kit separado que a 1ª etapa do produto tomou: conferido ou com a perda apontada (R2-07). */
    fun requireClosable(order: ProductionOrder, reports: List<StageReport>) {
        val open = if (order.productSteps.isEmpty()) 0 else open(order, reports)
        ensureNoConflict(open == 0L) {
            when (open) {
                1L -> "Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda"
                else -> "Há $open unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda"
            }
        }
    }

    /**
     * Os kits perdidos no roteiro do produto ou no terceiro que cada separação ativa da [order] dá por consumidos (R2-03,
     * decisão de 11/12/2026), só onde mudam: dos perdidos, os que os kits da própria OS que saíram da fila da 1ª etapa e nenhuma
     * conferência levou não cobrem, tirados dos separados abertos na ordem das separações. As conferências da própria OS são as
     * [received] menos as que levaram kits das separações e as dos que o terceiro montou com as peças dele ([unbacked]). A
     * conferência leva primeiro os separados ([checkable]); a perda, os da OS. Sem roteiro, nada. Os kits da OS que a 1ª etapa
     * toma depois de uma perda não a cobrem (terceiro dia, T2-17): o perdido quando só o separado estava no roteiro continua da
     * separação, também depois de a OS montar outros kits ([uncovered]), e o do terceiro que ela já deu por consumido também. A
     * perda depois do roteiro (A1) conta como uma perda na última etapa dele ([ReceiptPolicy.lostKits]).
     */
    fun lost(order: ProductionOrder, reports: List<StageReport>, received: Int): Map<UUID, Int> {
        if (order.productSteps.isEmpty()) return emptyMap()
        val active = order.separations.filterNot { it.cancelled }
        val out = out(order, reports)
        val used = used(order.separations, out)
        val before = reports.indices.maxOfOrNull { uncovered(order, reports.subList(it, reports.size)) } ?: 0L
        val kept = minOf(ReceiptPolicy.partnerLost(order), active.sumOf { it.lost.toLong() })
        val uncovered = ReceiptPolicy.lostKits(order, reports) - unchecked(order, reports, received, out - used.values.sum())
        var left = maxOf(0, uncovered, maxOf(before, kept))
        return active.associate {
            val kits = minOf(left, maxOf(0, used.getOrDefault(it.id, 0L) - (it.consumed - it.lost)))
            left -= kits
            it.id to kits.toInt()
        }.filter { (id, kits) -> active.any { it.id == id && it.lost != kits } }
    }

    /** Dos [own] kits da própria OS que saíram da fila da 1ª etapa, os que as peças dela fecharam e nenhuma conferência levou. */
    private fun unchecked(order: ProductionOrder, reports: List<StageReport>, received: Int, own: Long): Long {
        val unbacked = unbacked(order, reports)
        val checked = received - order.separations.sumOf { it.consumed.toLong() - it.lost }
        return own - unbacked - if (unbacked > 0) maxOf(0, checked - unbacked) else checked
    }
}

/**
 * Dos kits perdidos no roteiro do produto até o fim dos [reports] (do mais recente), os que os kits da própria OS que a 1ª
 * etapa tinha tomado até ali não cobrem (T2-17). [SeparatedKits.lost] vê o fim de cada apontamento: a OS tem poucos.
 */
private fun uncovered(order: ProductionOrder, reports: List<StageReport>): Long {
    val taken = SeparatedKits.taken(order, reports)
    return ReceiptPolicy.routeLost(order, reports) - (taken - SeparatedKits.used(order.separations, taken).values.sum())
}
