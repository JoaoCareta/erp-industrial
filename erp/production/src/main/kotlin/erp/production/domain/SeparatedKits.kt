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
     * Os kits de cada uma das [separations] que a 1ª etapa do roteiro do produto já tomou, dos [taken] por ela (R2-07): ela toma
     * primeiro os kits separados que esperam nela, mas só os que tomou depois de a separação existir, na ordem das separações.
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

    /** A 1ª etapa do roteiro do produto ([steps]) com os kits [entering] das separações que ainda esperam nela ("N do estoque"). */
    internal fun waiting(order: ProductionOrder, entering: Long, steps: List<StepBalance>): List<StepBalance> {
        val first = steps.first()
        val waiting = entering - used(order.separations, taken(first)).values.sum()
        return listOf(first.copy(fromStock = waiting.coerceIn(0, maxOf(0, first.available)))) + steps.drop(1)
    }

    /**
     * Os [kits] novos, com as prontas [held] que tiram da OS, cabem na 1ª etapa do produto: no lote, além do que as peças da OS
     * fecham e as separações dela já trouxeram. Devolve os kits que a 1ª etapa já tomou; sem roteiro do produto, zero.
     */
    fun requireSeparable(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>): Int {
        val taken = entry(order, reports)?.let(::taken)?.toInt() ?: return 0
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
        val taken = entry(order, reports)?.let(::taken)?.toInt() ?: return order.quantity

        // Cada kit a mais tira da OS no máximo as prontas de um kit, que fechariam no máximo 1 kit: cabe até um ponto, e depois não.
        fun fits(kits: Int) = kits <= room(order, reports, kits, fromHeld(order, kits, held), taken)
        var (low, high) = 0 to order.quantity
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /** O lugar na 1ª etapa do produto com os [kits] novos, que tiram [held] da OS: o lote menos o que as peças da OS fecham. */
    private fun room(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>, taken: Int): Long {
        val after = order.withSeparations(order.separations + Separation(UUID(0, 0), kits, 0, false, taken, held))
        return maxOf(0, order.quantity - RoutingProgress.kits(after, reports) - of(order.separations))
    }

    /** As prontas que a separação de [kits] tira da OS: das que ela guarda ([held]), até as dos kits, por peça. */
    private fun fromHeld(order: ProductionOrder, kits: Int, held: Map<UUID, Long>): Map<UUID, Int> = order.pieces
        .mapNotNull { piece -> piece.partId?.let { it to minOf(held.getOrDefault(it, 0L), kits.toLong() * piece.perKit).toInt() } }.toMap()

    /**
     * Cancelar a separação [id] da [order] tira da 1ª etapa do produto os kits que ela ainda não entregou: a etapa não pode ter
     * tomado nenhum kit dela (R2-07) e precisa ter os outros parados.
     */
    fun requireCancellable(order: ProductionOrder, reports: List<StageReport>, id: UUID) {
        val entry = entry(order, reports) ?: return
        val cancelled = order.withSeparations(order.separations.map { if (it.id == id) it.copy(cancelled = true) else it })
        val after = RoutingProgress.balances(cancelled, reports)[order.pieces.size].first()
        ensureNoConflict(used(order.separations, taken(entry)).getOrDefault(id, 0L) == 0L && after.available >= 0) {
            "A etapa ${order.productSteps.first().name} já usou unidades desta separação: estorne os apontamentos dela antes de cancelar"
        }
    }

    /**
     * Dos [kits] de uma conferência (ou do acréscimo da recontagem), os que podem ser das separações da [order]: sem roteiro do
     * produto, todos; com ele, só os kits separados que a 1ª etapa já tomou e nenhuma conferência nem perda levou (R2-07).
     */
    fun checkable(order: ProductionOrder, reports: List<StageReport>, kits: Int): Int {
        val entry = entry(order, reports) ?: return kits
        return minOf(kits.toLong(), open(order.separations, taken(entry)).values.sum()).toInt()
    }

    /**
     * Os kits de cada separação ativa que a 1ª etapa do produto tomou dos [taken] e que nenhuma conferência nem perda levou
     * (R2-07, decisão de 11/12/2026): as peças deles já são usadas na montagem, e a OS não encerra com eles ([requireClosable]).
     */
    fun open(separations: List<Separation>, taken: Long): Map<UUID, Long> {
        val used = used(separations, taken)
        return separations.filterNot { it.cancelled }.associate { it.id to maxOf(0, used.getOrDefault(it.id, 0L) - it.consumed) }
    }

    /** O encerramento espera cada kit separado que a 1ª etapa do produto tomou: conferido ou com a perda apontada (R2-07). */
    fun requireClosable(order: ProductionOrder, reports: List<StageReport>) {
        val open = entry(order, reports)?.let { open(order.separations, taken(it)).values.sum() } ?: 0
        ensureNoConflict(open == 0L) {
            when (open) {
                1L -> "Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda"
                else -> "Há $open unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda"
            }
        }
    }

    /**
     * Os kits perdidos no roteiro do produto que cada separação ativa da [order] dá por consumidos (R2-03, decisão de
     * 11/12/2026), só onde mudam: dos perdidos nele, os que os kits da própria OS que a 1ª etapa tomou e nenhuma conferência
     * interna levou não cobrem, tirados dos separados abertos na ordem das separações. As conferências internas da própria OS
     * são as [received] menos as dos kits que o terceiro devolveu ([returned]) e as que levaram kits das separações. A
     * conferência leva primeiro os separados ([checkable]); a perda, os da OS. Sem roteiro, nada. Os kits da OS que a 1ª etapa
     * toma depois de uma perda não a cobrem (terceiro dia, T2-17): o perdido quando só o separado estava no roteiro continua da
     * separação, também depois de a OS montar outros kits ([uncovered]). A perda depois do roteiro (A1) conta como uma perda na
     * última etapa dele ([ReceiptPolicy.lostKits]).
     */
    fun lost(order: ProductionOrder, reports: List<StageReport>, received: Int, returned: Long): Map<UUID, Int> {
        val taken = entry(order, reports)?.let(::taken) ?: return emptyMap()
        val used = used(order.separations, taken)
        val checked = received - returned - order.separations.sumOf { it.consumed.toLong() - it.lost }
        val before = reports.indices.maxOfOrNull { uncovered(order, reports.subList(it, reports.size)) } ?: 0L
        var left = maxOf(0, ReceiptPolicy.lostKits(order, reports) - (taken - used.values.sum() - checked), before)
        return order.separations.filterNot { it.cancelled }.associate {
            val kits = minOf(left, maxOf(0, used.getOrDefault(it.id, 0L) - (it.consumed - it.lost)))
            left -= kits
            it.id to kits.toInt()
        }.filter { (id, kits) -> order.separations.any { it.id == id && it.lost != kits } }
    }

    /** A 1ª etapa do roteiro do produto; nula sem ele. */
    private fun entry(order: ProductionOrder, reports: List<StageReport>) =
        RoutingProgress.balances(order, reports).getOrNull(order.pieces.size)?.firstOrNull()
}

/** Os kits que a 1ª etapa do produto ([step]) tomou: os concluídos e os perdidos nela (R2-03). */
private fun taken(step: StepBalance) = step.done + step.lost

/**
 * Dos kits perdidos no roteiro do produto até o fim dos [reports] (do mais recente), os que os kits da própria OS que a 1ª
 * etapa tinha tomado até ali não cobrem (T2-17). [SeparatedKits.lost] vê o fim de cada apontamento: a OS tem poucos.
 */
private fun uncovered(order: ProductionOrder, reports: List<StageReport>): Long {
    val taken = taken(RoutingProgress.balances(order, reports).last().first())
    return ReceiptPolicy.routeLost(order, reports) - (taken - SeparatedKits.used(order.separations, taken).values.sum())
}
