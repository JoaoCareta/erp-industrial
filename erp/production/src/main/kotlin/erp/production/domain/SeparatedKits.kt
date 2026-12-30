package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.Separation
import java.util.UUID

/**
 * A separação do Planejamento na OS com roteiro do produto (A2-31): os kits separados entram na 1ª etapa dele
 * ([RoutingProgress.balances]), passam pelo roteiro como os da OS e só chegam à conferência embalados. Sem roteiro do produto, a
 * separação monta o kit e ele vai direto à conferência ([ReceiptPolicy.unchecked]). A separação grava o que a OS tinha quando foi
 * feita (R2-07): as peças que tirou das que ela guardava ([Separation.held]) e os kits que a 1ª etapa já tinha tomado
 * ([Separation.assembledBefore]); a OS lê as separações dela em [OrderInWork.separations].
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
     * As peças [index] que a OS guardava e as separações tiraram dela (R2-07): as da ativa, e as dos kits que saíram da
     * cancelada. As prontas do estoque entre elas não fecham kits da OS, e nenhuma fica guardada para ela. A [part] é a peça
     * cadastrada da linha, que a OS antiga não gravou.
     */
    fun held(work: OrderInWork, index: Int, part: UUID? = work.order.pieces[index].partId): Long {
        val piece = work.order.pieces[index]
        return work.separations.sumOf {
            val held = (it.held[part] ?: 0).toLong()
            if (it.cancelled) minOf(held, it.consumed.toLong() * piece.perKit) else held
        }
    }

    /**
     * Os [kits] novos, com as prontas [held] que tiram da OS, cabem na 1ª etapa do produto: no lote, além do que as peças da OS
     * fecham e as separações dela já trouxeram. Devolve os kits que já saíram da fila da 1ª etapa ([AssemblyQueue.before]); sem
     * roteiro do produto, zero.
     */
    fun requireSeparable(work: OrderInWork, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>): Int {
        val order = work.order
        if (order.productSteps.isEmpty()) return 0
        val taken = AssemblyQueue.before(work, reports)
        val room = room(work, reports, kits, held, taken)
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
     * Os kits que a separação ainda leva à OS (R2-02): o maior número que cabe na 1ª etapa do produto, com as prontas que a
     * OS guarda ([held]) tiradas primeiro, como faz a separação; sem roteiro do produto, o lote. O kit perdido no roteiro e o que
     * a 1ª etapa tomou não voltam a caber, mesmo com a conferência corrigida para menos.
     */
    fun room(work: OrderInWork, reports: List<StageReport>, held: Map<UUID, Long>): Int {
        val order = work.order
        if (order.productSteps.isEmpty()) return order.quantity
        val taken = AssemblyQueue.before(work, reports)

        // Cada kit a mais tira da OS no máximo as prontas de um kit, que fechariam no máximo 1 kit: cabe até um ponto, e depois não.
        fun fits(kits: Int) = kits <= room(work, reports, kits, fromHeld(order, kits, held), taken)
        var (low, high) = 0 to order.quantity
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /**
     * O lugar na 1ª etapa do produto com os [kits] novos, que tiram [held] da OS: o lote menos o que as peças da OS fecham, as
     * separações dela e os kits que o terceiro montou com as peças dele e já devolveu ou perdeu.
     */
    private fun room(work: OrderInWork, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>, taken: Int): Long {
        val after = work.with(Separation(UUID(0, 0), kits, 0, false, taken, held))
        val settled = maxOf(0, AssemblyQueue.unbacked(work, reports) - work.partner.awayKits)
        return maxOf(0, work.order.quantity - RoutingProgress.kits(after, reports) - of(work.separations) - settled)
    }

    /** As prontas que a separação de [kits] tira da OS: das que ela guarda ([held]), até as dos kits, por peça. */
    private fun fromHeld(order: ProductionOrder, kits: Int, held: Map<UUID, Long>): Map<UUID, Int> = order.pieces
        .mapNotNull { piece -> piece.partId?.let { it to minOf(held.getOrDefault(it, 0L), kits.toLong() * piece.perKit).toInt() } }.toMap()

    /**
     * Cancelar a separação [id] da OS tira da 1ª etapa do produto os kits que ela ainda não entregou: nem a etapa nem o
     * terceiro podem ter tomado kit dela (R2-07), e os outros precisam estar parados.
     */
    fun requireCancellable(work: OrderInWork, reports: List<StageReport>, id: UUID) {
        val order = work.order
        if (order.productSteps.isEmpty()) return
        val out = used(work.separations, AssemblyQueue.out(work, reports)).getOrDefault(id, 0L)
        ensureNoConflict(out == 0L || used(work.separations, AssemblyQueue.reported(order, reports)).getOrDefault(id, 0L) > 0) {
            "As unidades desta separação já foram ao terceiro: ela sai com a devolução ou a perda delas"
        }
        val cancelled = work.separations.find { it.id == id }?.let { work.with(it.copy(cancelled = true)) } ?: work
        val after = RoutingProgress.balances(cancelled, reports)[order.pieces.size].first()
        ensureNoConflict(out == 0L && after.available >= 0) {
            "A etapa ${order.productSteps.first().name} já usou unidades desta separação: estorne os apontamentos dela antes de cancelar"
        }
    }

    /**
     * Dos [kits] de uma conferência (ou do acréscimo da recontagem), os que podem ser das separações da OS: sem roteiro do
     * produto, todos; com ele, só os kits separados que a 1ª etapa ou o terceiro já tomou e nenhuma conferência nem perda levou
     * (R2-07).
     */
    fun checkable(work: OrderInWork, reports: List<StageReport>, kits: Int): Int =
        if (work.order.productSteps.isEmpty()) kits else minOf(kits.toLong(), open(work, reports)).toInt()

    /** Os kits separados abertos da OS, somados ([open]). */
    private fun open(work: OrderInWork, reports: List<StageReport>) = open(work.separations, AssemblyQueue.out(work, reports)).values.sum()

    /**
     * Os kits de cada separação ativa que saíram da fila da 1ª etapa do produto, dos [taken], e que nenhuma conferência nem perda
     * levou (R2-07, decisão de 11/12/2026): as peças deles já são usadas na montagem, e a OS não encerra com eles ([requireClosable]).
     */
    fun open(separations: List<Separation>, taken: Long): Map<UUID, Long> {
        val used = used(separations, taken)
        return separations.filterNot { it.cancelled }.associate { it.id to maxOf(0, used.getOrDefault(it.id, 0L) - it.consumed) }
    }

    /** O encerramento espera cada kit separado que a 1ª etapa do produto tomou: conferido ou com a perda apontada (R2-07). */
    fun requireClosable(work: OrderInWork, reports: List<StageReport>) {
        val open = if (work.order.productSteps.isEmpty()) 0 else open(work, reports)
        ensureNoConflict(open == 0L) {
            when (open) {
                1L -> "Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda"
                else -> "Há $open unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda"
            }
        }
    }

    /**
     * Os kits perdidos no roteiro do produto ou no terceiro que cada separação ativa da OS dá por consumidos (R2-03,
     * decisão de 11/12/2026), só onde mudam: dos perdidos, os que os kits da própria OS que saíram da fila da 1ª etapa e nenhuma
     * conferência levou não cobrem, tirados dos separados abertos na ordem das separações. As conferências da própria OS são as
     * [received] menos as que levaram kits das separações e as dos que o terceiro montou com as peças dele
     * ([AssemblyQueue.unbacked]). A conferência leva primeiro os separados ([checkable]); a perda, os da OS. Sem roteiro,
     * nada. Os kits da OS que a 1ª etapa toma depois de uma perda não a cobrem (terceiro dia, T2-17): o perdido quando só o
     * separado estava no roteiro continua da separação, também depois de a OS montar outros kits ([uncovered]), e o do
     * terceiro que ela já deu por consumido também. A perda depois do roteiro (A1) conta como uma perda na última etapa dele
     * ([ReceiptPolicy.lostKits]).
     */
    fun lost(work: OrderInWork, reports: List<StageReport>, received: Int): Map<UUID, Int> {
        if (work.order.productSteps.isEmpty()) return emptyMap()
        val active = work.separations.filterNot { it.cancelled }
        val out = AssemblyQueue.out(work, reports)
        val used = used(work.separations, out)
        val before = reports.indices.maxOfOrNull { uncovered(work, reports.subList(it, reports.size)) } ?: 0L
        val kept = minOf(ReceiptPolicy.partnerLost(work), active.sumOf { it.lost.toLong() })
        val uncovered = ReceiptPolicy.lostKits(work, reports) - unchecked(work, reports, received, out - used.values.sum())
        var left = maxOf(0, uncovered, maxOf(before, kept))
        return active.associate {
            val kits = minOf(left, maxOf(0, used.getOrDefault(it.id, 0L) - (it.consumed - it.lost)))
            left -= kits
            it.id to kits.toInt()
        }.filter { (id, kits) -> active.any { it.id == id && it.lost != kits } }
    }

    /** Dos [own] kits da própria OS que saíram da fila da 1ª etapa, os que as peças dela fecharam e nenhuma conferência levou. */
    private fun unchecked(work: OrderInWork, reports: List<StageReport>, received: Int, own: Long): Long {
        val unbacked = AssemblyQueue.unbacked(work, reports)
        val checked = received - work.separations.sumOf { it.consumed.toLong() - it.lost }
        return own - unbacked - if (unbacked > 0) maxOf(0, checked - unbacked) else checked
    }
}

/**
 * Dos kits perdidos no roteiro do produto até o fim dos [reports] (do mais recente), os que os kits da própria OS que a 1ª
 * etapa tinha tomado até ali não cobrem (T2-17). [SeparatedKits.lost] vê o fim de cada apontamento: a OS tem poucos.
 */
private fun uncovered(work: OrderInWork, reports: List<StageReport>): Long {
    val taken = AssemblyQueue.taken(work, reports)
    return ReceiptPolicy.routeLost(work.order, reports) - (taken - SeparatedKits.used(work.separations, taken).values.sum())
}
