package erp

import erp.access.api.AccountNames
import erp.costs.api.SalesChannelDirectory
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.PricedMaterials
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockedMaterials
import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.outsourcing.api.PendingServices
import erp.planning.api.SalesHistory
import erp.plant.api.PlantSector
import erp.plant.api.PlantSectors
import erp.plant.api.ScheduleRegistry
import erp.plant.api.SectorChange
import erp.plant.api.SectorHours
import erp.plant.api.SectorInput
import erp.plant.api.SectorNames
import erp.plant.api.SectorRegistry
import erp.plant.api.SectorSchedule
import erp.plant.api.SectorShifts
import erp.plant.api.TeamSchedule
import erp.plant.api.WorkWindow
import erp.production.api.BoardFinances
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.KitReceiving
import erp.production.api.MaterialCosts
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.PartAssemblies
import erp.production.api.StageHourlyRates
import erp.production.api.StageLocator
import erp.production.api.StageTotals
import erp.productivity.api.OrderSheet
import erp.productivity.api.PersonReport
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.api.StageOutput
import erp.productivity.api.StageTimes
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.web.TrustedIssuers
import erp.stock.api.AvailableMaterials
import erp.stock.api.InternalProductionStock
import erp.stock.api.MaterialUnits
import erp.stock.api.NegativeStock
import erp.stock.api.PricesInUse
import erp.stock.api.PurchaseOrigins
import erp.stock.api.planning.MaterialBalances
import erp.stock.api.planning.PartStock
import erp.stock.api.production.CompletedParts
import erp.stock.api.production.HeldLoss
import erp.stock.api.production.HeldParts
import erp.stock.api.production.OrderNumbers
import erp.stock.api.production.OrderParts
import erp.stock.api.production.PartDemand
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.ReservationLine
import erp.stock.api.production.StockPart
import erp.stock.api.production.StockReservations
import erp.stock.api.production.WaitingOrders
import erp.stock.application.PieceMovements
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * Contrato das portas publicadas em `*.api`, exercido contra o provedor real. O consumidor conta com estas respostas
 * para dado ausente (vazio, zero ou nulo) e com estes tipos de erro; mudar qualquer uma delas exige mudar o consumidor.
 * Cada caso usa uma fábrica nova, sem registros.
 */
@SpringBootTest
@Transactional
class PortContractTest @Autowired constructor(
    private val backlog: ExternalKitBacklog,
    private val finances: BoardFinances,
    private val costGate: InternalCostGate,
    private val stages: StageLocator,
    private val totals: StageTotals,
    private val prices: PurchasePrices,
    private val materialCosts: MaterialCosts,
    private val inUse: PricesInUse,
    private val completed: CompletedParts,
    private val parts: PartStock,
    private val partCatalog: StockCatalog,
    private val compositions: CompositionCatalog,
    private val services: PendingServices,
    private val sectors: PlantSectors,
    private val accounts: AccountNames,
    private val channels: SalesChannelDirectory,
    private val stocked: StockedMaterials,
    private val priced: PricedMaterials,
    private val units: MaterialUnits,
    private val available: AvailableMaterials,
    private val waiting: WaitingOrders,
    private val numbers: OrderNumbers,
    private val origins: PurchaseOrigins,
    private val reservations: StockReservations,
    private val negative: NegativeStock,
    private val partEntries: PartStockEntries,
    private val stageRates: StageHourlyRates,
    private val issuers: TrustedIssuers,
    private val catalog: CatalogService,
    private val pieceMovements: PieceMovements,
    private val db: JdbcTemplate,
    private val demand: PartDemand,
    private val hours: SectorHours,
    private val shifts: SectorShifts,
    private val sectorNames: SectorNames,
    private val registry: SectorRegistry,
    private val schedules: ScheduleRegistry,
    private val output: StageOutput,
    private val times: StageTimes,
    private val sales: SalesHistory,
    private val assemblies: PartAssemblies,
    private val windows: MaterialBalances,
    private val internal: InternalProductionStock,
    private val heldParts: HeldParts,
    private val receiving: KitReceiving,
) {
    private val plant = PlantId("contrato-" + UUID.randomUUID())
    private val order = UUID.randomUUID()

    /**
     * Produção encerra a OS quando a Terceirização responde zero; OS sem remessa não tem kit com terceiro nem etapa feita por
     * terceiro (R1-07).
     */
    @Test fun externalBacklogIsZeroWithoutShipments() {
        assertEquals(0L, backlog.outstandingKits(plant, order))
        assertTrue(backlog.returnedKits(plant, listOf(order)).isEmpty())
        assertTrue(backlog.partnerSteps(plant, listOf(order)).isEmpty())
    }

    /** A quinzena do Planejamento lê a fábrica sem venda, sem saída e sem recebimento como listas e mapas vazios. */
    @Test fun aFactoryWithoutMovementHasAnEmptyFortnight() {
        val (start, end) = Instant.EPOCH to Instant.now()
        assertTrue(sales.sold(plant, LocalDate.EPOCH, LocalDate.now()).isEmpty())
        assertTrue(assemblies.between(plant, start, end).isEmpty())
        assertTrue(windows.uses(plant, start, end).isEmpty())
        assertTrue(internal.settled(plant, listOf(order)).isEmpty())
    }

    /** O Cadastro só aceita trocar a unidade de um material que nunca abriu conta de estoque. */
    @Test fun aMaterialWithoutAccountIsNotStocked() = assertEquals(false, stocked.stocked(UUID.randomUUID()))

    /** A Produção mostra a falta da OS (composição, 5.2): o material sem conta na fábrica vem com o disponível zerado. */
    @Test fun aMaterialWithoutAccountHasNothingAvailable() {
        val material = UUID.randomUUID()
        assertEquals(mapOf(material to Quantity.ZERO), available.available(plant, listOf(material)))
    }

    /** O Estoque cobre a falta das OS a cada entrada (composição, 5.7): sem OS liberada com falta, ninguém espera. */
    @Test fun noOrderWaitsForAMaterialInANewPlant() = assertTrue(waiting.waiting(plant, listOf(UUID.randomUUID())).isEmpty())

    /** O Estoque mostra a OS da reserva liberada e da peça reservada pelo número: a OS de outra fábrica fica fora do mapa. */
    @Test fun anOrderOfAnotherPlantHasNoNumber() = assertTrue(numbers.numbers(plant, setOf(order)).isEmpty())

    /** Dia na fábrica, A1-23: a entrada sem compra (ou de outra fábrica) fica fora do mapa; sem entradas, nada se consulta. */
    @Test fun aMovementWithoutPurchaseHasNoOrigin() {
        assertTrue(origins.of(plant, setOf(UUID.randomUUID())).isEmpty())
        assertTrue(origins.of(plant, emptySet()).isEmpty())
    }

    /** A Produção mostra a falta que resta pelo reservado (composição, 5.7): a OS sem reserva fica fora do mapa. */
    @Test fun anOrderWithoutReservationIsLeftOutOfTheReserved() = assertTrue(reservations.reserved(plant, listOf(order)).isEmpty())

    /** A Produção mostra a reserva restante pelo que o Estoque guarda: a OS sem reserva fica fora do mapa. */
    @Test fun anOrderWithoutReservationHasNothingLeft() = assertTrue(reservations.left(plant, listOf(order)).isEmpty())

    /** A Produção conta o que saiu na chegada das peças da OS encerrada: a OS sem baixa não tem nenhuma. */
    @Test fun anOrderWithoutConsumptionHasNothingDebited() = assertTrue(reservations.debited(plant, order).isEmpty())

    /** A Produção estorna o apontamento (Economia): o apontamento sem baixa não tem o que devolver, e nada é gravado. */
    @Test fun restoringAReportWithoutConsumptionWritesNothing() {
        reservations.restore(plant, order, UUID.randomUUID(), Actor("local", "contrato"), LocalDateTime.now(ZoneOffset.UTC))
        assertEquals(0, db.queryForObject("select count(*) from stock_movement where plant_id=?", Int::class.java, plant.value))
    }

    /** A Produção estorna a última etapa da peça (Economia): sem peças a tirar passa; a peça sem saldo livre recusa. */
    @Test fun reversingPartsWithoutFreeBalanceIsAConflict() {
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant.value, "mundo-eduk", plant.value)
        val group = GroupId("mundo-eduk")
        val part = catalog.save(group, Kind.PART, ItemInput("PECA-${UUID.randomUUID().toString().take(8)}", "Peça sem saldo"), null).id
        val actor = Actor("local", "contrato")
        partEntries.reverse(group, plant, emptyMap(), null, UUID.randomUUID(), actor)
        val refusal =
            assertThrows<DomainError.Conflict> { partEntries.reverse(group, plant, mapOf(part to 1L), null, UUID.randomUUID(), actor) }
        assertEquals("As peças deste apontamento já seguiram no roteiro", refusal.message)
    }

    /** O estorno trava as peças na transação da OS (ADR 0010): fora de uma transação, o Estoque recusa antes de ler. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun reversingPartsOutsideATransactionIsRefused() {
        assertThrows<IllegalTransactionStateException> {
            partEntries.reverse(GroupId("mundo-eduk"), plant, emptyMap(), null, UUID.randomUUID(), Actor("local", "contrato"))
        }
    }

    /** O Estoque entrega peças à OS travada (ADR 0010): fora de uma transação, a Produção recusa antes de ler. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun receivingStockPartsOutsideATransactionIsRefused() {
        val parts = listOf(StockPart(order, 0, 1, 1, null))
        assertThrows<IllegalTransactionStateException> {
            demand.receive(GroupId("mundo-eduk"), plant, mapOf(order to parts), Actor("local", "contrato"))
        }
    }

    /** Terceiros confere e grava com a OS travada na transação dele: fora de uma, a Produção recusa, mesmo sem nada a fazer. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun receivingKitsFromPartnersOutsideATransactionIsRefused() {
        val actor = Actor("local", "contrato")
        val kits = OrderView(
            id = order, number = 1, productId = UUID.randomUUID(), productCode = "K1", productName = "Kit", version = 1, quantity = 1,
            createdAt = Instant.EPOCH, releasedAt = Instant.EPOCH, pieces = emptyList(), materials = emptyList(),
            status = OrderStatus.RELEASED,
        )
        assertThrows<IllegalTransactionStateException> { receiving.balance(plant, kits) }
        assertThrows<IllegalTransactionStateException> {
            receiving.receiveExternal(plant, order, UUID.randomUUID(), 1, actor, "Contrato")
        }
        assertThrows<IllegalTransactionStateException> { receiving.loseExternal(plant, order, 0) }
        assertThrows<IllegalTransactionStateException> {
            receiving.returnPieces(GroupId("mundo-eduk"), plant, order, null, UUID.randomUUID(), actor)
        }
        assertThrows<IllegalTransactionStateException> { receiving.revising(plant, order) {} }
    }

    /** O Estoque oferece a peça que entrou às OS liberadas (Decisão 7): a fábrica sem OS não tem necessidade. */
    @Test fun noOrderNeedsAPartInANewPlant() = assertTrue(demand.lockNeeds(plant, UUID.randomUUID(), "Corte").isEmpty())

    /** O Estoque tira da OS a peça que quebrou: na fábrica sem OS ninguém a guarda, e nada volta. */
    @Test fun noOrderKeepsAPartInANewPlant() {
        val (group, part) = GroupId("mundo-eduk") to UUID.randomUUID()
        assertTrue(heldParts.lock(plant, null, null).isEmpty())
        assertTrue(heldParts.lock(plant, order, UUID.randomUUID()).isEmpty())
        assertTrue(heldParts.restore(plant, UUID.randomUUID(), UUID.randomUUID(), emptyList()).isEmpty())
        val loss = HeldLoss(part, UUID.randomUUID(), 1, order)
        assertThrows<DomainError.Conflict> { heldParts.lose(group, plant, loss) }
    }

    /** A perda trava as OS antes das peças (ADR 0010): fora de uma transação, a Produção recusa antes de ler. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun losingHeldPartsOutsideATransactionIsRefused() {
        val (group, part) = GroupId("mundo-eduk") to UUID.randomUUID()
        assertThrows<IllegalTransactionStateException> { heldParts.lock(plant, order, null) }
        val loss = HeldLoss(part, UUID.randomUUID(), 1, order)
        assertThrows<IllegalTransactionStateException> { heldParts.lose(group, plant, loss) }
        assertThrows<IllegalTransactionStateException> { heldParts.restore(plant, loss.movement, UUID.randomUUID(), listOf(order)) }
    }

    /** A reserva automática trava as OS antes das peças (ADR 0010): fora de uma transação, a Produção recusa antes de ler. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun lockingNeedsOutsideATransactionIsRefused() {
        assertThrows<IllegalTransactionStateException> { demand.lockNeeds(plant, UUID.randomUUID(), null) }
    }

    /** A OS que recebe peças do estoque reserva menos (Decisão 9): sem reserva nem conta do material na fábrica, nada muda. */
    @Test fun reducingAnOrderWithoutReservationChangesNothing() {
        val line = ReservationLine(UUID.randomUUID(), UUID.randomUUID(), Quantity.of(BigDecimal.ONE), "Tinta", "L")
        reservations.reduce(plant, mapOf(order to listOf(line)))
        reservations.reduce(plant, mapOf(order to emptyList()))
        assertTrue(reservations.reserved(plant, listOf(order)).isEmpty())
        assertEquals(0, db.queryForObject("select count(*) from stock_reservation where plant_id=?", Int::class.java, plant.value))
    }

    /** O custo do excedente (Decisão 5): a fábrica sem taxa gravada não tem R$/hora, e a etapa conta só o material. */
    @Test fun aPlantWithoutRatesHasNoHourlyRates() = assertTrue(stageRates.rates(plant).isEmpty())

    /** O Painel e o Estoque mostram o estoque negativo (Economia): a fábrica sem conta de material não tem alerta. */
    @Test fun aNewPlantHasNoNegativeStock() = assertTrue(negative.alerts(plant).isEmpty())

    /** O Kanban mostra só as OS presentes no mapa; sem estimativa nem preço publicado, a OS fica de fora. */
    @Test fun boardFinancesOmitOrdersWithoutValues() {
        assertEquals(emptyMap<UUID, Any>(), finances.values(plant, emptyMap()))
        assertEquals(emptyMap<UUID, Any>(), finances.values(plant, mapOf(order to UUID.randomUUID())))
    }

    /** A conferência e o encerramento de OS de intermediário param com conflito sem estimativa; o total já chega como dinheiro. */
    @Test fun internalCostGateRefusesOrdersWithoutEstimate() {
        assertThrows<DomainError.Conflict> { costGate.requireEstimate(plant, order) }
        assertThrows<DomainError.Conflict> { costGate.finalize(plant, order, Money.of("10.00".toBigDecimal())) }
        assertNull(costGate.finalTotal(plant, order))
    }

    /** O Painel recorta apontamentos por setor; etapa sem setor cadastrado não casa com nenhum. */
    @Test fun stageLocatorAnswersEmptyForUnknownReports() {
        assertEquals(emptyMap<Any, String>(), stages.reportStages(plant, emptyList()))
        assertEquals(emptyMap<Any, String>(), stages.reportStages(plant, listOf(order to UUID.randomUUID())))
        assertNull(stages.sectors(plant).resolve("Corte"))
        assertTrue(totals.rows(plant).isEmpty())
    }

    /** A simulação de custos trata material sem compra nem preço digitado como sem preço, nunca como zero. */
    @Test fun purchasePricesListOnlyBoughtMaterials() {
        for (method in PriceMethod.entries) {
            assertEquals(emptyMap<UUID, Any>(), prices.unitCosts(GroupId("mundo-eduk"), plant, method, setOf(UUID.randomUUID())))
        }
    }

    /** O Cadastro troca a unidade do material que Compras não precificou. */
    @Test fun aMaterialWithoutTypedPriceIsNotPriced() = assertFalse(priced.priced(UUID.randomUUID()))

    /** Compras pergunta a unidade do preço digitado: o material fora do cadastro e sem conta fica fora do mapa. */
    @Test fun unknownMaterialsHaveNoUnit() =
        assertEquals(emptyMap<UUID, Any>(), units.units(GroupId("mundo-eduk"), plant, setOf(UUID.randomUUID())))

    /** O custo médio para a Produção também deixa o material sem compra nem preço digitado fora do mapa, nunca como zero. */
    @Test fun materialCostsListOnlyPricedMaterials() {
        assertEquals(emptyMap<UUID, Any>(), materialCosts.average(GroupId("mundo-eduk"), plant, setOf(UUID.randomUUID())))
    }

    /** O Estoque mostra "sem preço" para o material sem compra nem preço digitado: o preço em uso é nulo, nunca zero. */
    @Test fun aMaterialWithoutPurchaseNorTypedPriceHasNoPriceInUse() {
        assertNull(inUse.inUse(GroupId("mundo-eduk"), plant, UUID.randomUUID()))
    }

    /** Sem OS concluída nem lançamento, a peça fica fora dos mapas e conta com saldo zero; sem cadastro, o catálogo vem vazio. */
    @Test fun partsAreEmptyForANewPlant() {
        val group = GroupId("mundo-eduk")
        assertEquals(emptyMap<UUID, OrderParts>(), completed.completed(group, plant))
        assertEquals(emptyMap<UUID, Any>(), parts.balances(group, plant))
        assertEquals(emptyMap<UUID, Any>(), parts.balances(group, plant, setOf(UUID.randomUUID())))
        assertEquals(emptyList<Any>(), partCatalog.parts(group, setOf(UUID.randomUUID())))
    }

    /** O saldo e o custo médio por etapa (ADR 0017): a peça sem movimento fica fora, nunca com erro. */
    @Test fun aPartWithoutMovementsHasNoStagesNorAverages() {
        val part = setOf(UUID.randomUUID())
        assertEquals(emptyList<Any>(), pieceMovements.stages(plant, part))
        assertEquals(emptyMap<Any, Any>(), pieceMovements.averages(plant, part))
        assertEquals(emptyList<Any>(), pieceMovements.stages(plant, null))
    }

    /** O "Usado em" do Estoque (composição, 4.9): o item sem ficha vigente não usa material, e a lista vem vazia, nunca com erro. */
    @Test fun anItemWithoutAPublishedSheetUsesNoMaterial() =
        assertEquals(emptyList<Any>(), partCatalog.materialUses(GroupId("mundo-eduk"), UUID.randomUUID()))

    /**
     * Custos trata o item sem ficha publicada como sem composição: ele fica fora do mapa, e o custo fica indeterminado. Vale
     * para o produto intermediário e para a peça (composição, 3.3).
     */
    @Test fun compositionsOmitItemsWithoutAPublishedSheet() {
        val group = GroupId("mundo-eduk")
        val part = catalog.save(group, Kind.PART, ItemInput("PECA-${UUID.randomUUID().toString().take(8)}", "Peça sem ficha"), null).id
        assertEquals(emptyMap<UUID, Any>(), compositions.compositions(group, emptySet()))
        assertEquals(emptyMap<UUID, Any>(), compositions.compositions(group, setOf(UUID.randomUUID(), part)))
        assertEquals(emptyList<Any>(), compositions.nested(group, emptySet()) + compositions.nested(group, setOf(UUID.randomUUID(), part)))
        // O custo do rascunho salvo: sem o rascunho, ausente; o item que não é produto intermediário, peça nem produto não tem ficha.
        val missing = assertThrows<DomainError.NotFound> { compositions.composition(group, UUID.randomUUID(), UUID.randomUUID()) }
        assertEquals("Cadastro ausente: produto intermediário", missing.message)
        val draft = assertThrows<DomainError.NotFound> { compositions.composition(group, part, UUID.randomUUID()) }
        assertEquals("Rascunho ausente", draft.message)
        // Sem ficha publicada, nem a última versão: o custo fica indeterminado, e a versão pedida ao kit, ausente.
        val unpublished = assertThrows<DomainError.NotFound> { compositions.composition(group, part, null) }
        assertEquals("Ficha publicada ausente", unpublished.message)
        val version = assertThrows<DomainError.NotFound> { compositions.kit(group, UUID.randomUUID(), 1) }
        assertEquals("Versão publicada ausente", version.message)
        // O grupo sem ficha publicada não tem etapa para o R$/hora.
        assertTrue(compositions.stages(GroupId("grupo-sem-fichas")).isEmpty())
    }

    @Test fun pendingServicesAreEmptyWithoutLots() = assertTrue(services.groups(plant).isEmpty())

    /** A segurança recusa o token de um emissor que não é cliente ativo: o provedor responde nulo, sem erro. */
    @Test fun trustedIssuersIgnoreUnknownIssuers() = assertNull(issuers.jwks("https://desconhecido.example/realms/x"))

    @Test fun plantSectorsAreEmptyForANewPlant() = assertTrue(sectors.sectors(plant).isEmpty())

    /** O setor sem horário em equipe nenhuma fica fora do mapa: a Produtividade pede o cadastro no lugar da porcentagem. */
    @Test fun sectorsWithoutAScheduleHaveNoHours() {
        val day = LocalDate.of(2026, 12, 7)
        assertTrue(hours.minutes(plant, day, day).isEmpty())
    }

    /** O setor sem horário em equipe nenhuma não tem trecho de trabalho: a Produção conta o relógio inteiro. */
    @Test fun aSectorWithoutScheduleHasNoWindows() {
        val day = LocalDate.of(2026, 12, 7)
        assertEquals(emptyMap<LocalDate, List<WorkWindow>>(), shifts.windows(plant, "corte", day, day))
    }

    /** A autorização lê os setores da Fábrica: a unidade sem setor responde vazio e fica fora do mapa, e a equipe nova não tem horário. */
    @Test fun aNewPlantHasNoSectorNamesNorSchedules() {
        assertTrue(sectorNames.names(plant).isEmpty())
        assertTrue(sectorNames.names(listOf(plant)).isEmpty())
        assertTrue(sectorNames.names(emptyList()).isEmpty())
        assertTrue(schedules.current(plant, null).isEmpty())
    }

    /** A administração troca o setor pela Fábrica: o código que a unidade não tem é 404. */
    @Test fun anUnknownSectorIsNotFound() {
        assertThrows<DomainError.NotFound> { registry.update(plant, "corte", SectorChange()) }
    }

    /** O cadastro da Fábrica grava na transação de quem administra (ADR 0049): fora de uma, recusa antes de ler. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun changingTheFactoryOutsideATransactionIsRefused() {
        val day = LocalDate.of(2026, 12, 7)
        val schedule = SectorSchedule(UUID.randomUUID(), "corte", TeamSchedule(day, 1, emptyList()))
        assertThrows<IllegalTransactionStateException> { registry.create(plant, SectorInput("Corte")) }
        assertThrows<IllegalTransactionStateException> { registry.update(plant, "corte", SectorChange()) }
        assertThrows<IllegalTransactionStateException> { registry.remove(plant, "corte") }
        assertThrows<IllegalTransactionStateException> { schedules.save(plant, schedule, false, day) }
        assertThrows<IllegalTransactionStateException> { schedules.end(plant, schedule, day) }
    }

    /** Sem apontamento, a Produtividade não tem produção, nem dia de trabalho, que sai das mesmas linhas. */
    @Test fun aPlantWithoutReportsHasNoOutput() {
        val day = LocalDate.of(2026, 12, 7)
        assertEquals(emptyList<StageDone>(), output.done(plant, day, day))
        assertEquals(Page(emptyList<PersonReport>(), null), output.reportsOf(plant, "ninguém", day, day, null) { true })
    }

    /** A versão que o grupo não tem fica fora do mapa, e a Produtividade conta as peças dela como sem tempo na ficha. */
    @Test fun unknownVersionsHaveNoStageTimes() {
        val group = GroupId("mundo-eduk")
        assertEquals(emptyMap<StageKey, Quantity>(), times.minutes(group, emptySet()))
        assertEquals(emptyMap<StageKey, Quantity>(), times.minutes(group, setOf(OrderSheet(UUID.randomUUID(), 1))))
    }

    /** Volta ao 10/10, 7.2: a Engenharia oferece como etapa só o setor de produção; a marca chega pela porta. */
    @Test fun plantSectorsCarryTheProductionStepMark() {
        db.update("insert into plant(id,group_id,name) values(?,'mundo-eduk',?)", plant.value, plant.value)
        db.update(
            "insert into sector(plant_id,id,name,production_step) values(?,'corte','Corte',true),(?,'financeiro','Financeiro',false)",
            plant.value,
            plant.value,
        )
        assertEquals(
            setOf(PlantSector("corte", "Corte", true), PlantSector("financeiro", "Financeiro", false)),
            sectors.sectors(plant).toSet(),
        )
    }

    /** O histórico mostra o assunto gravado quando a conta não é encontrada. */
    @Test fun accountNamesAnswerNullForUnknownAccounts() {
        assertNull(accounts.find(GroupId("mundo-eduk"), null, "sem-conta-" + UUID.randomUUID()))
        assertNull(accounts.find(GroupId("mundo-eduk"), "https://emissor.invalido", "sem-conta"))
    }

    /** Vendas recusa canal desconhecido com 404 e só oferece canais habilitados na fábrica. */
    @Test fun salesChannelsRefuseUnknownChannels() {
        assertThrows<DomainError.NotFound> { channels.activeName(plant, "canal-" + UUID.randomUUID()) }
        assertNull(channels.referencePrice(plant, order, "site"))
        assertTrue(channels.terms(plant, listOf(order)).getValue(order).isEmpty())
        assertTrue(channels.active(plant).none { it.id.isBlank() || it.name.isBlank() })
    }
}
