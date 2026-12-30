package erp.production.api

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Shown
import erp.shared.kernel.StepParameter
import erp.shared.kernel.UnitCost
import java.time.Instant
import java.util.Locale
import java.util.UUID

/* Linguagem publicada da Produção: modelos de leitura da OS e as interfaces usadas por Planejamento, Terceirização e Painel. */

enum class OrderStatus(override val key: String) : Keyed {
    DRAFT("draft"),
    RELEASED("released"),
    CLOSED("closed"),
    ;

    override fun toString() = key
}

/**
 * Insumo de uma peça da OS (composição, 7.1), copiado da ficha dela: sai na etapa [step] ("Consumido em"), [perPiece] por peça
 * ou, com rendimento (ADR 0022), [piecesPerPlate] peças por unidade, em ciclos inteiros de [platesPerCut] unidades ou, sem
 * ciclo, na fração exata.
 */
data class PieceInput(
    val materialId: UUID,
    val step: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val perPiece: Quantity? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val piecesPerPlate: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val platesPerCut: Int? = null,
)

/**
 * Peça do roteiro copiada da ficha publicada no momento da criação da OS. [inputs] são os insumos que o apontamento baixa
 * sozinho; a OS antiga, ou a peça do formato antigo, não os tem e segue com o consumo informado pelo operador.
 */
data class OrderPiece(
    val name: String,
    val perKit: Int,
    val steps: List<RouteStep>,
    val partId: UUID? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val inputs: List<PieceInput> = emptyList(),
)

/**
 * Produto acabado da OS de kit de produtos (ADR 0028), copiado da ficha publicada: [perBundle] unidades dele em cada unidade do
 * kit. A separação os tira do estoque de acabados e a conferência do kit os baixa.
 */
data class OrderBundleLine(val productId: UUID, val code: String, val name: String, val perBundle: Int)

/** Intermediário que a OS abastece no estoque, copiado da ficha publicada. */
data class OrderOutput(val materialId: UUID, val materialCode: String, val materialName: String, val unitId: UUID, val unitCode: String)

data class OrderMaterial(
    val materialId: UUID,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perKit: Quantity,
    val required: Quantity,
)

/** O que falta de um material da OS: o que o saldo livre não cobre ou o que a liberação "mesmo assim" não reservou (composição, 5). */
data class MaterialShortage(val materialId: UUID, val name: String, val unitCode: String, val quantity: Quantity)

data class OrderView(
    val id: UUID,
    val number: Long,
    val productId: UUID,
    val productCode: String,
    val productName: String,
    val version: Int,
    val quantity: Int,
    val createdAt: Instant,
    val releasedAt: Instant?,
    val pieces: List<OrderPiece>,
    val materials: List<OrderMaterial>,
    val closedAt: Instant? = null,
    val closureReason: String? = null,
    val output: OrderOutput? = null,
    val status: OrderStatus,
    /** A OS aparece recortada pelos setores da pessoa: sem materiais, encerramento e intermediário. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val partial: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val canSeeInternalCosts: Boolean? = null,
    /** O que ainda falta reservar da OS liberada mesmo assim (composição, 5.5a e 5.7); vazia sem falta. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val shortages: List<MaterialShortage> = emptyList(),
    /** Roteiro do produto, copiado da ficha; apontado no índice original na OS inteira; na visão setorial use a execução. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val productSteps: List<RouteStep> = emptyList(),
    /** Kit de produtos (ADR 0028): os produtos por unidade do kit; vazia na OS que não é de kit. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val bundleLines: List<OrderBundleLine> = emptyList(),
    /** As unidades do lote já conferidas (no produto intermediário, aprovadas e perdidas): só na lista das OS, para quem vê a OS inteira. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val checked: Long? = null,
) {
    fun route(pieceIndex: Int) = routeAt(pieces, productSteps, pieceIndex)
}

/**
 * Roteiro de um índice de peça dos apontamentos: a peça pelo índice e, em `pieces.size`, o roteiro do produto inteiro
 * (vazio é inexistente). Qualquer outro índice não existe.
 */
fun routeAt(pieces: List<OrderPiece>, productSteps: List<RouteStep>, pieceIndex: Int): List<RouteStep>? =
    if (pieceIndex == pieces.size) productSteps.takeIf { it.isNotEmpty() } else pieces.getOrNull(pieceIndex)?.steps

data class Consumption(val materialId: UUID, val quantity: Quantity)

/** Para onde vai o excedente concluído numa etapa: segue no roteiro para a próxima ou entra no estoque de peças daquela etapa. */
enum class ExcessDestination(override val key: String) : Keyed {
    NEXT("next"),
    STOCK("stock"),
    ;

    override fun toString() = key
}

/**
 * Apontamento de etapa; [consumption] é o consumo real de cada material que ele baixou do estoque. [excess] e [excessLost] são
 * as peças além do lote, concluídas e perdidas, e [excessTo] o destino do excedente concluído (nulo na última etapa: estoque).
 * [planned] é o que a baixa automática levava de cada material quando ele foi apontado; fica fora da resposta.
 */
data class StageReport(
    val requestId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val consumption: List<Consumption>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val actor: String?,
    val occurredAt: Instant,
    val lost: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val reversed: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val excess: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val excessLost: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val excessTo: ExcessDestination? = null,
    /** O início medido (nulo quando o tempo foi informado), os minutos trabalhados (os da correção, quando há) e a origem deles. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val startedAt: Instant? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val workedMinutes: Long? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val workedTyped: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val workedFixed: Boolean = false,
    @get:JsonIgnore val planned: List<Consumption> = emptyList(),
)

/** Campo rotulado de um cartão do Kanban ou da prévia do administrador. */
data class PreviewField(val label: Shown.Label, val value: Shown)

/** O que a baixa automática leva de um material se o disponível inteiro da etapa for apontado (Economia, apontamento no Kanban). */
data class PlannedMaterial(val materialId: UUID, val name: String, val unitCode: String, val quantity: Quantity)

data class StageProgress(
    val stepIndex: Int,
    val name: String,
    val available: Quantity,
    val completed: Quantity,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val fields: List<PreviewField> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val canReport: Boolean? = null,
    /** Falso na etapa visível cujo apontamento a pessoa não estorna (Estornar apontamento fora do setor dela). */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val canReverse: Boolean? = null,
    val lost: Quantity = Quantity.ZERO,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val sectorId: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val parameters: List<StepParameter> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val planned: List<PlannedMaterial> = emptyList(),
    /** O excedente disponível na etapa, fora do lote ([available]); nunca vira kit. */
    val excess: Quantity = Quantity.ZERO,
    /** As peças do estoque que a OS recebeu nesta etapa; já estão em [available]. */
    val fromStock: Quantity = Quantity.ZERO,
    /** As peças do lote que o estoque já entregou adiante desta etapa: não passam por ela e já saíram de [available]. */
    val coveredByStock: Quantity = Quantity.ZERO,
    /** As peças do lote que estão com terceiros nesta etapa (dia na fábrica, R1-07); já saíram de [available]. */
    val withPartner: Quantity = Quantity.ZERO,
    /** Os inícios abertos na etapa, do mais antigo: o cartão diz "Em andamento desde" o primeiro. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val starts: List<StageStartView> = emptyList(),
)

/** Um início aberto como a tela o vê: [person] só com `board.data.people`; [id] só no da própria conta, que o cancela. */
data class StageStartView(
    val since: Instant,
    val mine: Boolean,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val id: UUID?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val person: String?,
)

/**
 * Trecho do roteiro na execução; [product] marca o roteiro do produto, que vem por último, com `pieceIndex` igual ao número
 * de peças da OS inteira, também na visão setorial.
 */
data class PieceProgress(
    val pieceIndex: Int,
    val name: String,
    val total: Quantity,
    val steps: List<StageProgress>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val includesLastStep: Boolean? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val product: Boolean = false,
)

/**
 * O material da OS na execução: [consumed] é a baixa [automatic] dos apontamentos mais os ajustes do operador
 * ([adjusted], a perda positiva e a sobra negativa; na OS antiga, o consumo informado), em separado (composição, 7.4).
 */
data class MaterialProgress(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val initial: Quantity,
    val consumed: Quantity,
    val remaining: Quantity,
    /** Ausente na OS antiga, sem baixa automática: ali o ajuste é o consumo informado e não há sobra a descontar. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val automatic: Quantity? = null,
    val adjusted: Quantity = consumed,
    /** A falta que resta do material na OS liberada com falta, enquanto ela espera; ausente nas outras. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val shortage: Quantity? = null,
)

data class Execution(
    val orderId: UUID,
    val number: Long,
    val productName: String,
    val quantity: Int,
    val version: Int,
    val pieces: List<PieceProgress>,
    val materials: List<MaterialProgress>,
    val reports: List<StageReport>,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val partial: Boolean = false,
    @get:JsonIgnore val productId: UUID,
    /** OS de produto intermediário: no meio do roteiro o excedente só segue; pronto, entra pela conferência. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val intermediateProduct: Boolean = false,
)

data class StageCard(
    val orderId: UUID,
    val orderNumber: Long,
    val pieceIndex: Int,
    val pieceName: String,
    val stepIndex: Int?,
    val quantity: Quantity,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val product: Boolean = false,
    /** Setor gravado na etapa do cartão; a mesma coluna junta etapas de setores diferentes. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val sectorId: String? = null,
    /** O excedente disponível na etapa do cartão, além do lote ([quantity]); o cartão final não tem. */
    val excess: Quantity = Quantity.ZERO,
)

/** Coluna do Kanban: a etapa pelo nome, separada entre peças e roteiro do produto ([product]); `stage` nulo é a coluna final. */
data class StageTotal(
    val stage: String?,
    val cards: List<StageCard>,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val product: Boolean = false,
) {
    val cardCount get() = cards.size

    /** O total de várias OS pode exceder 64 bits: a soma é decimal exata, e o contrato a leva em texto, como no Kanban. */
    val quantity get() = cards.fold(Quantity.ZERO) { sum, card -> sum + card.quantity }
}

/**
 * O saldo da conferência, contado pela Produção (`ReceiptPolicy.balance`); [estimateMissing]: falta a estimativa que a conferência
 * do intermediário exige (A2-20).
 */
data class FinishedBalance(val received: Int, val remaining: Int, val stock: Quantity, val lost: Int, val estimateMissing: Boolean)

/**
 * A OS na separação do Planejamento: as peças que ela guarda, por peça cadastrada ([held]: as prontas do estoque, A2-26, e as que
 * ela concluiu), que a separação usa primeiro, e os kits que a 1ª etapa do roteiro do produto ainda recebe da separação
 * ([room], R2-02); sem ele, o lote.
 */
data class SeparableOrder(val held: Map<UUID, Long>, val room: Int)

/** Consultas e bloqueio das OS da fábrica. `lock` roda na transação do chamador e precede os bloqueios de estoque. */
interface ProductionOrders {
    /** OS liberadas e ainda abertas, da mais nova para a mais antiga. */
    fun released(plant: PlantId): List<OrderView>

    /** OS liberadas e abertas de [product] na [version] que ainda entregam kits, da mais nova para a mais antiga. */
    fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<OrderView>

    /** Número na unidade de cada OS pedida; uma OS de outra fábrica fica fora do mapa. */
    fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long>

    fun get(plant: PlantId, id: UUID): OrderView

    /** As OS pedidas numa leitura só; uma OS de outra fábrica fica fora do mapa. */
    fun views(plant: PlantId, ids: Set<UUID>): Map<UUID, OrderView>

    fun lock(plant: PlantId, id: UUID): OrderView

    /** Os kits já conferidos de cada OS, depois das recontagens aplicadas, numa leitura só; a OS sem conferência fica com zero. */
    fun receivedKits(plant: PlantId, ids: Collection<UUID>): Map<UUID, Int>

    /**
     * As OS que a separação do Planejamento lê ([SeparableOrder]); a que falta no mapa não guarda peça nem tem kit no roteiro do
     * produto.
     */
    fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder>

    /**
     * As peças do lote que esperam na etapa [stepIndex] da peça [pieceIndex] da OS [id], já sem as que estão com terceiros nela:
     * o que a remessa por etapa ainda pode mandar (dia na fábrica, R1-07). A etapa fora do roteiro da peça é recusada.
     * Sem etapa, os kits que ainda podem ir a um terceiro: os que a 1ª etapa do roteiro do produto não tomou nem foram a ele.
     */
    fun waitingAt(plant: PlantId, id: UUID, pieceIndex: Int, stepIndex: Int?): Long
}

/** As peças de uma OS de produto montadas numa conferência: as unidades conferidas × as peças por kit, no instante dela. */
data class AssembledParts(val partId: UUID, val at: Instant, val quantity: Long)

/** As peças montadas nas conferências do intervalo (start, end]; a OS de kit de produtos e a peça sem cadastro não entram. */
fun interface PartAssemblies {
    fun between(plant: PlantId, start: Instant, end: Instant): List<AssembledParts>
}

/** A separação do Planejamento na OS com roteiro do produto: os kits separados entram na 1ª etapa dele (A2-31). */
interface SeparationRoute {
    /**
     * Os [kits] separados, com as prontas que tiram das que a OS guarda ([held], por peça), cabem na 1ª etapa do produto, no que
     * falta ao lote da OS; sem roteiro do produto, sempre. Devolve os kits que a 1ª etapa já tomou, que a separação grava (R2-07).
     */
    fun requireSeparable(plant: PlantId, id: UUID, kits: Int, held: Map<UUID, Int>): Int

    /** A 1ª etapa do produto ainda tem parados os kits que a [separation] não entregou; sem roteiro do produto, sempre. */
    fun requireCancellable(plant: PlantId, id: UUID, separation: UUID)
}

/** Conferência de kits acabados, compartilhada com as entregas de terceiros. */
interface KitReceiving {
    fun balance(plant: PlantId, order: OrderView): FinishedBalance

    /** Na transação do chamador. Recebe kits entregues por terceiros dentro do saldo da OS. */
    fun receiveExternal(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String): FinishedBalance

    /** Na transação do chamador, com a perda já gravada no lote: os kits separados que se perderam no terceiro saem da separação. */
    fun loseExternal(plant: PlantId, order: UUID, lost: Int)

    /**
     * Na transação do chamador, antes de ele gravar a devolução [delivery]: as peças [returned] da etapa que o terceiro fez podem
     * completar kits da OS, e a caixa deles sai do estoque. Nulo é a devolução sem peça de etapa: nada a fazer.
     */
    fun returnPieces(group: GroupId, plant: PlantId, order: UUID, returned: PartnerStep?, delivery: UUID, actor: Actor)

    /** Na transação do chamador, com a OS travada: a volta ou a reposição muda as peças da OS, também da encerrada (ADR 0045). */
    fun <T> revising(plant: PlantId, order: UUID, change: () -> T): T
}

/**
 * O setor de uma etapa: o `sectorId` gravado nela, quando é de um setor da fábrica; senão (etapa antiga ou setor apagado),
 * o nome casa somente com o identificador ou o nome único de um setor da mesma fábrica.
 */
class StageSectors(sectors: List<Pair<String, String>>) {
    private val ids = sectors.map { it.first }.toSet()
    private val matches = sectors.flatMap { (id, name) -> listOf(id to id, name to id) }
        .groupBy({ it.first.trim().lowercase(Locale.ROOT) }, { it.second })
        .mapValues { (_, ids) -> ids.distinct().singleOrNull() }

    fun resolve(stage: String, sectorId: String? = null): String? =
        sectorId?.takeIf { it in ids } ?: matches[stage.trim().lowercase(Locale.ROOT)]

    /** A etapa tem setor resolvido e ele passa em [allowed]. */
    fun allows(stage: String, sectorId: String?, allowed: (String) -> Boolean): Boolean = resolve(stage, sectorId)?.let(allowed) == true
}

/** Situa etapas e apontamentos nos setores da fábrica, para leituras recortadas por setor. */
interface StageLocator {
    fun sectors(plant: PlantId): StageSectors

    /** Etapa de cada apontamento (nome e setor), pela OS e pela chave do apontamento. */
    fun reportStages(plant: PlantId, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, StageRef>
}

/** Etapa de um apontamento: o nome e o setor gravado nela; o setor é nulo na OS antiga, que só guardava o nome. */
data class StageRef(val name: String, val sectorId: String?)

/** Colunas do Kanban por etapa. */
fun interface StageTotals {
    fun rows(plant: PlantId): List<StageTotal>
}

/**
 * A etapa [stepIndex] da peça [pieceIndex] feita por terceiros (dia na fábrica, R1-07): as peças [sent] da fila dela (lotes e
 * complementos), as [returned], que contam como concluídas nela, as [lost] lá, que contam como perda dela, e o [service]
 * reconhecido dos lotes (preço unitário × devolvidas, como o lote o mostra), que entra no custo apurado do intermediário.
 */
data class PartnerStep(val pieceIndex: Int, val stepIndex: Int, val sent: Long, val returned: Long, val lost: Long, val service: Money)

/** Implementado pela Terceirização: kits da OS ainda com terceiros, kits que eles já devolveram prontos e etapas que eles fazem. */
interface ExternalKitBacklog {
    fun outstandingKits(plant: PlantId, order: UUID): Long

    /**
     * Os kits devolvidos prontos por terceiros, que entram na conferência sem passar pelo roteiro interno, de cada uma das
     * [orders] numa leitura; a OS sem devolução fica fora do mapa.
     */
    fun returnedKits(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long>

    /**
     * As etapas feitas por terceiros em cada uma das [orders] (R1-07), numa leitura; a OS sem remessa fica fora do mapa. A remessa
     * por kit (lotes e complementos) vem na peça -1: os kits mandados levam as peças prontas da OS, como os conferidos (R1-07,
     * decisão de 11/12/2026; T2-09).
     */
    fun partnerSteps(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<PartnerStep>>
}

/** Campo protegido de uma tela de produção; a permissão de cada um depende da tela (`orders.data.*` ou `board.data.*`). */
enum class ProtectedField(override val key: String) : Keyed {
    COSTS("costs"),
    PRICES("prices"),
    MARGIN("margin"),
    PEOPLE("people"),
    ;

    override fun toString() = key
}

/** Valor financeiro de um cartão do Kanban, visível a quem tem o [field] no setor da etapa. */
data class BoardAmount(val field: ProtectedField, val label: Shown.Label, val value: Shown)

/** Implementado por Custos: estimativas unitárias registradas e preços publicados por canal, sem presumir um canal de venda. */
fun interface BoardFinances {
    /** [orders] associa cada OS ao seu produto; devolve os valores por OS. */
    fun values(plant: PlantId, orders: Map<UUID, UUID>): Map<UUID, List<BoardAmount>>
}

/**
 * Implementado por Custos: o custo médio de cada material como a simulação o usa (compras na média ou preço digitado; o produto intermediário
 * com ficha publicada, pelo custo calculado dela); sem custo, fora do mapa.
 */
fun interface MaterialCosts {
    fun average(group: GroupId, plant: PlantId, materials: Set<UUID>): Map<UUID, UnitCost>
}

/** Implementado por Custos: o R$/hora gravado de cada etapa da fábrica, pelo nome; a etapa sem taxa fica fora do mapa. */
fun interface StageHourlyRates {
    fun rates(plant: PlantId): Map<String, Money>
}

/** Implementado por Custos: a estimativa e o custo final das OS de intermediário. */
interface InternalCostGate {
    fun requireEstimate(plant: PlantId, order: UUID)

    /** A OS já tem a estimativa que a conferência exige (dia na fábrica, A2-20: a tela avisa antes de recusar). */
    fun hasEstimate(plant: PlantId, order: UUID): Boolean

    fun finalize(plant: PlantId, order: UUID, total: Money)

    /** O custo total que o encerramento gravou; nulo antes dele e na OS sem estimativa. */
    fun finalTotal(plant: PlantId, order: UUID): Money?
}
