package erp.stock.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.engineering.api.MaterialReference
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockedMaterials
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import erp.shared.kernel.pageCursor
import erp.shared.kernel.plain
import erp.stock.api.Balance
import erp.stock.api.MaterialBalance
import erp.stock.api.MaterialBalances
import erp.stock.api.MaterialPosted
import erp.stock.api.MaterialStock
import erp.stock.api.MaterialWindow
import erp.stock.api.MovementKind
import erp.stock.api.OpeningCostChanged
import erp.stock.api.OpeningCosts
import erp.stock.api.StockMaterial
import erp.stock.domain.MaterialLedger
import erp.stock.domain.OpeningCost
import erp.stock.domain.Posting
import erp.stock.domain.StockAccount
import erp.stock.domain.listedAccounts
import erp.stock.domain.requireFreeKey
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

private fun MaterialReference.account() = StockAccount(id, code, name, unitId, unitCode)

private fun StockAccount.reference() = MaterialReference(materialId, code, name, unitId, unitCode)

/** Os materiais ativos do cadastro e as contas da fábrica, com o nome e o código vigentes, em ordem de código. */
private fun materials(catalogued: List<MaterialReference>, opened: List<StockAccount>): List<StockMaterial> {
    val active = catalogued.associate { it.id to it.account() }
    val historical = opened.associateBy { it.materialId }
    return listedAccounts(active, historical).map { material ->
        StockMaterial(
            material.materialId,
            material.code,
            material.name,
            material.unitId,
            material.unitCode,
            active[material.materialId]?.unitId == material.unitId,
        )
    }.sortedWith(compareBy({ it.code }, { it.id }))
}

/** A unidade de uma conta aberta fica fixa; o Cadastro recusa trocá-la (auditoria 2.15). */
@Service
class OpenedMaterialAccounts(private val accounts: MaterialAccounts) : StockedMaterials {
    override fun stocked(material: UUID) = accounts.opened(material)
}

/** Abertura, entradas e estornos de matéria-prima, com o extrato devolvido após cada lançamento. */
@Service
class MaterialLedgerService(
    private val catalog: StockCatalog,
    private val accounts: MaterialAccounts,
    private val costs: OpeningCostRepository,
    private val lots: InternalLots,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) : MaterialStock,
    OpeningCosts {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun list(group: GroupId, plant: PlantId): List<StockMaterial> = materials(catalog.list(group), accounts.all(plant))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun listed(group: GroupId, plant: PlantId, material: UUID): StockMaterial? =
        materials(listOfNotNull(catalog.find(group, material)), listOfNotNull(accounts.find(plant, material))).singleOrNull()

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun balance(group: GroupId, plant: PlantId, material: UUID, cursor: String?): Balance {
        val account = accounts.find(plant, material) ?: catalog.find(group, material)?.account() ?: missing()
        return statement(plant, account, pageCursor(cursor, 1) { it[0].toLong() })
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun open(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, quantity: BigDecimal, unit: UUID) =
        post(group, plant, material, Posting.Incoming(request, MovementKind.OPENING, Quantity.of(quantity), unit), actor)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receive(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, quantity: BigDecimal, unit: UUID) =
        post(group, plant, material, Posting.Incoming(request, MovementKind.RECEIPT, Quantity.of(quantity), unit), actor)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun reverse(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, source: UUID): Balance =
        post(group, plant, material, Posting.Reversal(request, source), actor)

    override fun reversedMovements(plant: PlantId, among: Collection<UUID>): Set<UUID> = accounts.reversedSources(plant, among)

    override fun unitCosts(plant: PlantId, materials: Set<UUID>) = costs.stored(plant, materials)

    /**
     * Grava o custo do inventário inicial sob o bloqueio da conta, que nasce no primeiro lançamento: sem ele não há estoque a
     * valorizar. Sem conta, o material fora do cadastro do grupo é ausente (404), não um inventário por registrar.
     * Repetir o custo gravado não grava, não audita e não publica.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun setOpeningCost(group: GroupId, plant: PlantId, material: UUID, text: String, actor: Actor) {
        OpeningCost.requireOpened(accounts.lock(plant, material)) { catalog.find(group, material) != null }
        val current = costs.stored(plant, listOf(material))[material]
        val cost = OpeningCost.change(current, text) ?: return
        costs.store(plant, material, cost.amount)
        audit.record(
            actor,
            AuditedOperation.STOCK_OPENING_COST_CHANGE,
            "$plant/$material",
            OpeningCost.audited(current, cost),
        )
        events.publishEvent(OpeningCostChanged(plant, material))
    }

    /**
     * O bloqueio da conta serializa os lançamentos do material. A chave da requisição tem escopo de fábrica e a comparação
     * da repetição acontece sob o mesmo bloqueio. Outra transação pode ter aberto a conta com outro cadastro: vale o gravado.
     */
    private fun post(group: GroupId, plant: PlantId, material: UUID, posting: Posting, actor: Actor): Balance {
        val active = catalog.lockForReceipt(group, material)
        val account = opened(plant, material, active)
        requireFreeKey(accounts.requestUsedByOtherMaterial(plant, posting.request, material))
        val delta = ledger(plant, account, posting).post(posting, active?.unitId) ?: return statement(plant, account)
        accounts.append(
            NewMovement(plant, material, posting.request, kindOf(posting), delta.value, actor, (posting as? Posting.Reversal)?.source),
        )
        // Só o estorno que de fato gravou entra na auditoria, sob o bloqueio da conta e antes de publicar o fato.
        if (posting is Posting.Reversal) {
            audit.record(
                actor,
                AuditedOperation.STOCK_REVERSAL,
                "$plant/$material/${posting.source}",
                "Estorno do movimento ${posting.source}",
            )
        }
        events.publishEvent(MaterialPosted(plant, material))
        return statement(plant, account)
    }

    /** O cadastro ativo trava o recebimento; sem ele, vale a conta já gravada na fábrica. */
    private fun opened(plant: PlantId, material: UUID, active: MaterialReference?) =
        accounts.open(plant, active ?: accounts.find(plant, material)?.reference() ?: missing())

    private fun kindOf(posting: Posting) = when (posting) {
        is Posting.Incoming -> posting.kind
        is Posting.Reversal -> MovementKind.REVERSAL
    }

    /** O livro-razão sob a trava da conta, com o saldo somado no banco e só os lançamentos das chaves do [posting]. */
    private fun ledger(plant: PlantId, account: StockAccount, posting: Posting) = MaterialLedger(
        account,
        accounts.keyed(plant, account.materialId, posting.keys()),
        Quantity.of(accounts.physical(plant, account.materialId)),
        accounts.movementCount(plant, account.materialId),
        Quantity.of(accounts.reserved(plant, account.materialId)),
    ) { lots.remaining(plant, account.materialId).fold(Quantity.ZERO) { sum, lot -> sum + lot.remainder } }

    /** Saldo somado no banco e uma página do extrato, a partir da sequência [before] (a primeira página quando nulo). */
    private fun statement(plant: PlantId, account: StockAccount, before: Long? = null): Balance {
        val material = account.materialId
        val physical = accounts.physical(plant, material)
        val reserved = accounts.reserved(plant, material)
        val page = Page.of(accounts.movementPage(plant, material, before, Page.SIZE + 1)) { listOf(it.first) }
        return Balance(
            physical.plain(),
            reserved.plain(),
            MaterialLedger.available(Quantity.of(physical), Quantity.of(reserved)).toString(),
            account.unitCode,
            page.items.map { it.second },
            accounts.releases(plant, material),
            accounts.movementCount(plant, material),
            page.next,
        )
    }

    private fun missing(): Nothing = notFound("Material ou movimento ausente")
}

@Service
class MaterialWindowQuery(private val stock: MaterialStock, private val windows: MaterialWindows) : MaterialBalances {
    /** O físico inclui o extrato inteiro. Somente as baixas reais no intervalo (início, fim] compõem o consumo. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun between(group: GroupId, plant: PlantId, start: Instant, end: Instant, material: UUID?): MaterialWindow {
        val ledger = windows.totals(plant, start, end, material)
        val held = windows.reservedByMaterial(plant, material)
        val untouched = LedgerTotals(BigDecimal.ZERO, BigDecimal.ZERO, null)
        val items = if (material == null) stock.list(group, plant) else listOfNotNull(stock.listed(group, plant, material))
        val rows = items.map { item ->
            val totals = ledger.getOrDefault(item.id, untouched)
            val physical = totals.physical
            val consumed = totals.consumed
            val reserved = held[item.id] ?: BigDecimal.ZERO
            MaterialBalance(
                item.id,
                item.name,
                item.unitCode,
                physical.plain(),
                reserved.plain(),
                MaterialLedger.available(Quantity.of(physical), Quantity.of(reserved)).toString(),
                consumed.plain(),
            )
        }
        return MaterialWindow(rows, ledger.values.mapNotNull { it.firstConsumptionAt }.minOrNull())
    }
}
