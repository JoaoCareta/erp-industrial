package erp.stock.application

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
import erp.stock.api.MaterialStock
import erp.stock.api.MaterialUnits
import erp.stock.api.StockMaterial
import erp.stock.api.planning.ItemUse
import erp.stock.api.planning.MaterialBalance
import erp.stock.api.planning.MaterialBalances
import erp.stock.api.production.OrderNumbers
import erp.stock.domain.Balance
import erp.stock.domain.Holding
import erp.stock.domain.MaterialLedger
import erp.stock.domain.MovementKind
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

/** A unidade de uma conta aberta fica fixa; o Cadastro recusa trocá-la. */
@Service
class OpenedMaterialAccounts(private val accounts: MaterialAccounts) : StockedMaterials {
    override fun stocked(material: UUID) = accounts.opened(material)
}

/** A unidade gravada na conta vale sobre a do cadastro. */
@Service
class AccountUnits(private val catalog: StockCatalog, private val windows: MaterialWindows) : MaterialUnits {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun units(group: GroupId, plant: PlantId, materials: Set<UUID>): Map<UUID, UUID> =
        catalog.units(group, materials) + windows.units(plant, materials)
}

/** As operações que o lançamento de cada tipo deixa no histórico de acessos. */
private val AUDITED = mapOf(
    MovementKind.REVERSAL to StockOperation.STOCK_REVERSAL,
    MovementKind.ADJUSTMENT to StockOperation.STOCK_ADJUST,
)

/** Abertura, entradas, estornos e ajustes de matéria-prima, e o extrato do material, que só a tela do Estoque lê ([balance]). */
@Service
class MaterialLedgerService(
    private val catalog: StockCatalog,
    private val accounts: MaterialAccounts,
    private val lots: InternalLots,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
    private val coverage: ShortageCoverage,
    private val orders: OrderNumbers,
) : MaterialStock {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun list(group: GroupId, plant: PlantId): List<StockMaterial> = materials(catalog.list(group), accounts.all(plant))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun listed(group: GroupId, plant: PlantId, material: UUID): StockMaterial? =
        materials(listOfNotNull(catalog.find(group, material)), listOfNotNull(accounts.find(plant, material))).singleOrNull()

    /** O extrato a partir do [cursor] e as reservas liberadas a partir de [releasesAfter]; sem eles, a primeira página. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun balance(group: GroupId, plant: PlantId, material: UUID, cursor: String? = null, releasesAfter: String? = null): Balance {
        val account = accounts.find(plant, material) ?: catalog.find(group, material)?.account() ?: missing()
        return statement(plant, account, pageCursor(cursor, 1) { it[0].toLong() }, pageCursor(releasesAfter, 1) { UUID.fromString(it[0]) })
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun open(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, quantity: BigDecimal, unit: UUID) {
        post(group, plant, material, Posting.Incoming(request, MovementKind.OPENING, Quantity.of(quantity), unit), actor)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receive(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, quantity: Quantity, unit: UUID) {
        post(group, plant, material, Posting.Incoming(request, MovementKind.RECEIPT, quantity, unit), actor)
    }

    /** O estorno da entrada de uma compra: Compras registra o estorno da compra no histórico, numa linha só. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun reverse(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, source: UUID): String =
        post(group, plant, material, Posting.Reversal(request, source, audited = false), actor)

    /** O estorno pedido no Estoque, que vai ao histórico de acessos com o material e a quantidade. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverseEntry(group: GroupId, plant: PlantId, material: UUID, request: UUID, actor: Actor, source: UUID) {
        post(group, plant, material, Posting.Reversal(request, source), actor)
    }

    /** O ajuste do administrador (ADR 0055), que vai ao histórico de acessos com o material e de quanto para quanto. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun adjust(group: GroupId, plant: PlantId, material: UUID, adjustment: Posting.Adjustment, actor: Actor) {
        post(group, plant, material, adjustment, actor)
    }

    override fun reversedMovements(plant: PlantId, among: Collection<UUID>): Set<UUID> = accounts.reversedSources(plant, among)

    /**
     * O bloqueio da conta serializa os lançamentos do material. A chave da requisição tem escopo de fábrica e a comparação
     * da repetição acontece sob o mesmo bloqueio. Outra transação pode ter aberto a conta com outro cadastro: vale o gravado.
     * Devolve o código da unidade da conta.
     */
    private fun post(group: GroupId, plant: PlantId, material: UUID, posting: Posting, actor: Actor): String {
        val active = catalog.lockForReceipt(group, material)
        val account = opened(plant, material, active)
        requireFreeKey(accounts.requestUsedByOtherMaterial(plant, posting.request, material))
        val delta = ledger(plant, account, posting).post(posting, active?.unitId) ?: return account.unitCode
        accounts.append(
            NewMovement(plant, material, posting.request, posting.kind, delta.value, actor, (posting as? Posting.Reversal)?.source),
        )
        // Só o que de fato gravou entra na auditoria, sob o bloqueio da conta e antes de publicar o fato.
        posting.audited(account, delta)?.let { (subject, detail) ->
            audit.record(actor, AUDITED.getValue(posting.kind), "$plant/$material/$subject", detail)
        }
        coverage.cover(plant, listOf(material))
        events.publishEvent(MaterialPosted(plant, material))
        return account.unitCode
    }

    /** O cadastro ativo trava o recebimento; sem ele, vale a conta já gravada na fábrica. */
    private fun opened(plant: PlantId, material: UUID, active: MaterialReference?) =
        accounts.open(plant, active ?: accounts.find(plant, material)?.reference() ?: missing())

    /**
     * O livro-razão sob a trava da conta, com o saldo somado no banco e só os lançamentos das chaves do [posting]; o número de
     * cada OS que prende o material só é lido na recusa do estorno.
     */
    private fun ledger(plant: PlantId, account: StockAccount, posting: Posting): MaterialLedger {
        val held = accounts.reserved(plant, account.materialId)
        return MaterialLedger(
            account,
            accounts.keyed(plant, account.materialId, posting.keys()),
            Quantity.of(accounts.physical(plant, account.materialId)),
            accounts.moved(plant, account.materialId),
            total(held),
            { orders.numbers(plant, held.keys).let { numbers -> held.map { (order, q) -> Holding(numbers[order], Quantity.of(q)) } } },
        ) { lots.remaining(plant, account.materialId).fold(Quantity.ZERO) { sum, lot -> sum + lot.remainder } }
    }

    private fun total(held: Map<UUID, BigDecimal>) = Quantity.of(held.values.fold(BigDecimal.ZERO, BigDecimal::add))

    /**
     * Saldo somado no banco, uma página do extrato, a partir da sequência [before], e uma das reservas liberadas, depois da OS
     * [releasedAfter]; nulos, a primeira de cada uma.
     */
    private fun statement(plant: PlantId, account: StockAccount, before: Long?, releasedAfter: UUID?): Balance {
        val material = account.materialId
        val physical = Quantity.of(accounts.physical(plant, material))
        val reserved = total(accounts.reserved(plant, material))
        val page = Page.of(accounts.movementPage(plant, material, before, Page.SIZE + 1)) { listOf(it.first) }
        val releases = Page.of(accounts.releases(plant, material, releasedAfter, Page.SIZE + 1)) { listOf(it.orderId) }
        val movements = page.items.map { it.second }
        val numbers = orders.numbers(plant, (releases.items.map { it.orderId } + movements.mapNotNull { it.orderId }).toSet())
        return Balance(
            physical,
            reserved,
            MaterialLedger.available(physical, reserved),
            account.unitCode,
            movements.map { it.copy(orderNumber = it.orderId?.let(numbers::get)) },
            releases.items.map { it.copy(number = numbers[it.orderId]) },
            accounts.moved(plant, material),
            page.next,
            releases.next,
        )
    }

    private fun missing(): Nothing = notFound("Material ou movimento ausente")
}

@Service
class MaterialWindowQuery(private val stock: MaterialStock, private val windows: MaterialWindows) : MaterialBalances {
    /** O físico inclui o extrato inteiro. Somente as baixas reais no intervalo (início, fim] compõem o consumo. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun between(group: GroupId, plant: PlantId, start: Instant, end: Instant, material: UUID?): List<MaterialBalance> {
        val ledger = windows.totals(plant, start, end, material)
        val held = windows.reservedByMaterial(plant, material)
        val untouched = LedgerTotals(BigDecimal.ZERO, BigDecimal.ZERO)
        val items = if (material == null) stock.list(group, plant) else listOfNotNull(stock.listed(group, plant, material))
        return items.map { item ->
            val totals = ledger.getOrDefault(item.id, untouched)
            val physical = Quantity.of(totals.physical)
            val reserved = Quantity.of(held[item.id] ?: BigDecimal.ZERO)
            MaterialBalance(
                item.id,
                item.name,
                item.unitCode,
                physical,
                reserved,
                MaterialLedger.available(physical, reserved),
                Quantity.of(totals.consumed),
            )
        }
    }

    override fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse> = windows.uses(plant, start, end)
}
