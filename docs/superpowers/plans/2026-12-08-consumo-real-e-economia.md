# Consumo real e economia da produção — plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** o apontamento baixa uma lista de materiais (previsto preenchido, real corrigido), o consumo além da reserva deixa o estoque negativo com alerta, o apontamento pode ser estornado, o encerramento confere baixa por material e a OS mostra Economia, Excesso e Economia líquida em R$.

**Architecture:** o Estoque passa a baixar primeiro do reservado e o resto do livre, sem recusar, e publica `StockWentNegative`; o alerta é derivado (material com livre < 0), então fecha sozinho. A Produção grava, por apontamento, uma linha por material com previsto, real e o custo médio do momento (snapshot vindo de Custos por uma SPI no `production-api`); a economia é uma leitura do domínio sobre essas linhas e as do encerramento. Estorno é registro à parte (as tabelas de apontamento e extrato são só de inserção), e os saldos ignoram o apontamento estornado.

**Tech Stack:** Kotlin + Spring Boot + Jackson 3 (`tools.jackson`), MySQL/Flyway, React + TypeScript (pacotes npm por contexto), JUnit 5, Vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-08-consumo-real-e-economia-design.md` (depende de `docs/superpowers/specs/2026-12-08-etapas-do-roteiro-design.md`).

## Global Constraints

- Siga `AGENTS.md` e `docs/como-criar-feature.md`. Teste primeiro; regra no domínio com `@Tag("unit")`; serviço só carrega, chama a regra e grava.
- Nunca `!!` no Kotlin nem `!` de não nulo no TypeScript; `checkNotNull` com mensagem; `one(...)` no JDBC.
- Teste de aceite sem `@Autowired` em parâmetro de método de teste.
- Arquivo Kotlin até 250 linhas; **módulo `-api` inteiro até 250 ncloc** (`production-api` está em 213: o que só a Produção usa fica em `erp/production/.../domain`); componente React até 200 linhas (`StageWork.tsx` já tem 207: extraia antes de crescer).
- Quantidade no `-api` é `Quantity`; custo unitário é `UnitCost`; dinheiro é `Money` com duas casas, arredondado só pelo kernel (`Money.of`).
- **Duas casas no que o usuário digita** (decisão de 08/12, Tarefa 11, que roda logo depois da Tarefa 2): consumo real do apontamento, consumo e perda do encerramento e todo campo decimal novo aceitam no máximo 2 casas (tela e API). Conta interna (previsto, custo, rateio) segue com a precisão do razão e só é arredondada a 2 casas ao preencher um campo editável.
- Quantidade de material calculada: regras de `fitsMaterialLedger()` (12 inteiros, 6 casas). Previsto de um apontamento de `q` concluídas e `l` perdidas: `quantidade por kit × (q + l) ÷ peças por kit` (roteiro do produto: `peças por kit = 1`), 6 casas, meio para cima.
- R$ = custo médio do material no momento (o mesmo da simulação: `PriceMethod.AVERAGE` das compras, senão custo do inventário inicial — `CostSimulation.prices`). Material sem custo: "sem custo", fora das somas.
- Quem não tem `orders.data.costs` vê quantidades, sem R$ (o servidor manda `null`, não esconde só na tela).
- Toda rota de comando nova ou alterada ganha teste `@Tag("concurrency")` com `@Races` (`scripts/inventory.py`); auditoria antes do fato; fato depois da gravação (`FactDiscipline`).
- Migrações: próximas livres em `erp/app/src/main/resources/db/erp/` são `V8`, `V9`, `V10`, `V11` (V6/V7 do item 1), nome `V<n>__<contexto>_<o_que_muda>.sql` (`MigrationLayoutTest`). Tabela nova entra no `TableOwnershipTest`; porta nova no `PortContractTest`.
- JSON do domínio mudou: apague `erp/app/src/test/resources/contract/domain-json.txt` e rode `DomainJsonContractTest`; rota/esquema mudou: `docs/openapi.json` (o `ContractTest` aponta) e `npm run api:types` em `frontend/`.
- Texto de tela em português; nada de `R$`/vírgula montado no back.
- **Item 1 inteiro antes:** as Tarefas 8 e 9 usam o que as Tarefas 7 e 8 do plano `2026-12-08-etapas-do-roteiro.md` criam (`StepParametersView.tsx`, `plannedMaterial` em `execution.ts`, `StepProgress.parameters` no front). Não comece a 8 com aquele plano aberto.
- Verificação: `./scripts/verify.ps1 -Stage Fast`, depois `Integration`, depois `E2E` (pelo painel de Terminal, esperando o `.done`); um de cada vez.

## Review Focus

1. **Compra ou inventário com o material negativo**: a entrada é aceita mesmo que o livre continue < 0 (hoje o `MaterialLedger.post` recusaria com "Saldo disponível insuficiente"), e o alerta some quando o livre chega a ≥ 0. Teste na Tarefa 1.
2. **Apontamento reenviado**: a mesma chave com a lista em outra ordem, ou a intenção guardada no navegador antes da mudança (`consumption` objeto), é repetição — sem segunda baixa. Testes nas Tarefas 3 e 8.
3. **Estorno depois que a peça andou**: a etapa seguinte já apontou parte, ou os kits já foram conferidos → recusa; estorno de apontamento sem material funciona. Teste na Tarefa 4.
4. **Material na lista do produto e em etapas ao mesmo tempo, no encerramento**: um campo só, previsto só da parte da lista, nenhuma baixa repetida do que os apontamentos já baixaram. Teste na Tarefa 5.
5. **Material sem custo** (sem compra nem custo de abertura): linha "sem custo", totais em R$ só com os custeados, nunca erro nem zero falso. Teste na Tarefa 6.

---

### Task 1: Estoque baixa além da reserva, fica negativo e devolve consumo

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V8__stock_consumption_beyond_reservation.sql`
- Modify: `erp/stock-api/src/main/kotlin/erp/stock/api/StockApi.kt`, `erp/stock/src/main/kotlin/erp/stock/domain/ReservableAccount.kt`, `erp/stock/src/main/kotlin/erp/stock/domain/Ledger.kt:84`, `erp/stock/src/main/kotlin/erp/stock/application/ProductionStockServices.kt:66-112`, `erp/stock/src/main/kotlin/erp/stock/application/Ports.kt` (`Reservations`, `MaterialAccounts`), `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcReservations.kt`, `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcMaterialAccounts.kt`, `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcInternalLots.kt`, `erp/production/src/main/kotlin/erp/production/application/ExecutionService.kt:56-58` (só a chamada nova)
- Test: `erp/stock/src/test/kotlin/erp/stock/domain/StockDomainTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`, `erp/app/src/test/kotlin/erp/StockTest.kt`

**Interfaces:**
- Produces (stock-api):
  - `data class ConsumptionLine(val materialId: UUID, val quantity: Quantity)`
  - `StockReservations.consume(plant: PlantId, orderId: UUID, reportId: UUID, lines: List<ConsumptionLine>, actor: Actor, occurredAt: LocalDateTime)` (substitui a de um material).
  - `StockReservations.restore(plant: PlantId, orderId: UUID, reportId: UUID, actor: Actor, occurredAt: LocalDateTime)` — devolve todo consumo do apontamento ainda não devolvido.
  - `MovementKind.RETURN("return")` — devolução de consumo: quantidade > 0, `source_id` = movimento de consumo, `order_id` e `report_id` preenchidos.
  - `data class StockWentNegative(override val plant: PlantId, val materialId: UUID, val orderId: UUID, val quantity: Quantity) : PlantEvent` (`quantity` = quanto passou do livre).
  - `data class StockAlert(val materialId: UUID, val name: String, val unitCode: String, val free: Quantity, val orderId: UUID?)` e `fun interface NegativeStock { fun alerts(plant: PlantId): List<StockAlert> }` — materiais com livre < 0; `orderId` = OS do consumo mais recente do material.
- Produces (stock domain): `data class ConsumptionDraw(val fromReserve: BigDecimal, val beyondFree: BigDecimal)` com `companion fun of(quantity: BigDecimal, reservedLeft: BigDecimal, freeBefore: BigDecimal)`; `fromReserve = min(quantity, reservedLeft)`; `beyondFree = max(0, quantity − fromReserve − max(freeBefore, 0))`. `requireReservedConsumed` sai.

- [ ] **Step 1: Testes que falham** em `StockDomainTest`:
  - `consumptionTakesTheReserveFirstThenTheFree`: `ConsumptionDraw.of(10, 6, 3)` → `fromReserve 6, beyondFree 1`; `of(4, 6, 3)` → `4, 0`; `of(5, 0, -2)` → `0, 5`.
  - `receiptIsAcceptedWhileTheMaterialIsNegative`: `MaterialLedger` com físico `-5`, reservado `0`, `Posting.Incoming(RECEIPT, 2)` → delta `2` (hoje recusa); estorno de entrada com o livre negativo continua recusado.
  - `reservationIsRefusedWhileTheFreeIsNegative`: `reservable([linha 1], {m: ReservableAccount(u, -1)})` → conflito "Saldo disponível insuficiente para a reserva".
- [ ] **Step 2:** `./gradlew :erp:stock:test` → FAIL.
- [ ] **Step 3:** implemente.
  - `V8`: troque a chave única `stock_report_movement (plant_id,order_id,report_id)` por `(plant_id,order_id,material_id,report_id,kind)`; recrie o CHECK `stock_movement_kind` acrescentando `kind = 'return' and quantity > 0 and source_id is not null and order_id is not null and report_id is not null`. O físico não tem CHECK (é soma do extrato) e `stock_reservation_consumed` fica: a baixa do reservado nunca passa do que resta.
  - `consume`: por material, em ordem de `materialId`, trave a conta (`requireAccount`), leia reservado restante da OS e livre (`MaterialAccounts.free(plant, material): BigDecimal`, a mesma soma do `lockForReservation`), aplique `ConsumptionDraw`, `Reservations.consume(..., draw.fromReserve)` só se > 0, grave o movimento `CONSUMPTION` com a quantidade inteira, vincule lotes (`allocateLots` já aceita falta de lote: o que não tiver lote fica sem vínculo) e, com `beyondFree > 0`, publique `StockWentNegative` depois da gravação.
  - `restore`: para cada consumo do apontamento sem `RETURN`, trave a conta, grave `RETURN` (+quantidade, `source` = consumo) e `Reservations.restore(plant, material, order, quantity)` = `consumed = consumed − least(consumed, ?)`; publique `MaterialPosted`.
  - `JdbcInternalLots.remaining` e `consumptions` ignoram vínculo de consumo que tem `RETURN`.
  - `NegativeStock` implementado no `ReservationService` (ou serviço vizinho) com uma consulta agregada (sem consulta por linha).
  - Em `ExecutionService.report`, por enquanto: `reservations.consume(plant, id, request, listOfNotNull(command.consumption).map { ConsumptionLine(it.materialId, it.quantity) }, actor, occurredAt)` quando a lista não for vazia.
- [ ] **Step 4:** `./gradlew :erp:stock:test` → PASS; `PortContractTest` cobre `Reservations.restore`, `MaterialAccounts.free` e a consulta dos alertas; `StockTest` (integração) continua verde; `./gradlew :erp:stock:pitest -PmutationThreshold=90` ≥ 90%.
- [ ] **Step 5:** commit `Economia 1: o estoque baixa além da reserva, fica negativo com alerta e devolve consumo`.

### Task 2: Custo médio do material para a Produção

**Files:**
- Modify: `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt`, `erp/costs/src/main/kotlin/erp/costs/application/CostServices.kt` (ou arquivo novo `MaterialAverageCosts.kt` no mesmo pacote, se passar de 250 linhas)
- Test: `erp/app/src/test/kotlin/erp/IndustrialCostingTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Produces: `fun interface MaterialCosts { fun average(plant: PlantId, materials: Set<UUID>): Map<UUID, UnitCost> }` no `production-api` ("Implementado por Custos"), implementado em Custos por `CostSimulation.prices(prices.unitCosts(plant, PriceMethod.AVERAGE, ids), openingCosts.unitCosts(plant, ids))` devolvido como `UnitCost`. Material sem nenhum dos dois fica fora do mapa.

- [ ] **Step 1: Teste que falha** `IndustrialCostingTest.averageCostForProductionMatchesTheSimulation`: duas compras (10 a R$ 2,00 e 30 a R$ 4,00), outro material só com custo de abertura R$ 1,50, um terceiro sem nada → `average` dá `3.5`, `1.5` e não traz o terceiro; a simulação com `method=average` mostra os mesmos custos unitários.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.IndustrialCostingTest` → FAIL.
- [ ] **Step 3:** implemente; confira o ncloc do `production-api` (≤ 250).
- [ ] **Step 4:** → PASS; `ModuleGraphTest` verde.
- [ ] **Step 5:** commit `Economia 2: a produção lê o custo médio do material como a simulação`.

### Task 3: Apontamento com lista de materiais, previsto e custo gravado

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V9__production_report_materials.sql`, `erp/production/src/main/kotlin/erp/production/domain/ReportMaterials.kt`
- Modify: `erp/production-api/.../ProductionApi.kt` (`StageReport`, `StageReportEntry`), `erp/production/src/main/kotlin/erp/production/domain/Routing.kt` (`StageCommand`, `accepts`, `of`), `erp/production/src/main/kotlin/erp/production/domain/StageProjection.kt:39-47,100`, `erp/production/src/main/kotlin/erp/production/application/ExecutionService.kt`, `erp/production/src/main/kotlin/erp/production/application/Ports.kt` (`StageReports`), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStageReports.kt`, `erp/production/src/main/kotlin/erp/production/adapters/web/ProductionControllers.kt:53-61,162-180`, `docs/openapi.json`, `erp/app/src/test/resources/contract/domain-json.txt`
- Test: `erp/production/src/test/kotlin/erp/RoutingRulesTest.kt`, `erp/production/src/test/kotlin/erp/StageProjectionTest.kt`, `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`, `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt`

**Interfaces:**
- Consumes: `ConsumptionLine`, `consume`, `StockWentNegative` (Tarefa 1); `MaterialCosts` (Tarefa 2); `ProductionOrder.route(i)`, `RouteStep.materials()` (item 1).
- Produces:
  - `StageCommand(pieceIndex, stepIndex, quantity, consumption: List<Consumption>, lost = 0)`; `StageReport.consumption: List<Consumption>` e `StageReport.reversed: Boolean = false` (`NON_DEFAULT`); `StageReportEntry.consumption: List<Consumption>`.
  - `data class ReportMaterial(val materialId: UUID, val planned: Quantity, val actual: Quantity, val unitCost: UnitCost? = null)`.
  - `object ReportMaterials { fun planned(perKit: BigDecimal, pieces: Int, piecesPerKit: Int): Quantity; fun of(order: ProductionOrder, command: StageCommand): List<ReportMaterial> }` — união dos parâmetros `MATERIAL` da etapa (previsto) com `command.consumption` (real; ausente = 0), por `materialId`.
  - `StageReports.insert(..., materials: List<ReportMaterial>)` e `StageReports.materials(plant: PlantId, order: UUID): Map<UUID, List<ReportMaterial>>` (por chave de apontamento, uma consulta).
  - Tabela `production_report_material(plant_id, order_id, request_id, material_id, planned decimal(18,6) ≥ 0, actual decimal(18,6) ≥ 0, unit_cost decimal(30,12) NULL ≥ 0)`, PK `(plant_id,order_id,request_id,material_id)`, FK para `production_stage_report(plant_id,order_id,request_id)`, gatilhos só-inserção como os do V3.

- [ ] **Step 1: Testes que falham**:
  - `RoutingRulesTest.plannedFollowsCompletedAndLostPieces`: Pintura da peça A (2 por kit) com tinta 0.1/kit; apontar 6 concluídas + 2 perdidas → previsto `0.4`; etapa do produto com 0.05/kit e 3 kits → `0.15`; `ReportMaterials.of` traz material da etapa zerado (`actual 0`) e material extra da OS (`planned 0`).
  - `RoutingRulesTest.repeatedMaterialInOneReportIsRefused` (conflito "Material repetido no apontamento") e `emptyListIsAccepted`.
  - `RoutingRulesTest.replayWithTheListInAnotherOrderIsTheSameReport` (`accepts` devolve falso).
  - `RoutingRulesTest.remainingReserveNeverGoesBelowZero`: consumo acima do necessário → `MaterialProgress.remaining == 0`.
  - `StageProjectionTest.sectorOperatorConsumesOnlyTheMaterialsOfTheStep`: setor Pintura aponta tinta (parâmetro da etapa) → ok; aponta outro material da OS → `forbidden`; fábrica inteira aponta qualquer material da OS.
  - `ProductionOrderTest.consumptionBeyondTheReserveGoesNegativeAndAlerts`: reserva 18, aponta 20 com livre 1 → físico e livre negativos, reserva toda consumida, `NegativeStock.alerts` traz o material com a OS, `StockWentNegative` publicado uma vez (repetição não publica); a recusa "Saldo reservado insuficiente" não existe mais.
  - `ProductionOrderTest.legacySingleConsumptionStillReadsAndReplays`: apontamento antigo (colunas `material_id/consumed`) aparece como lista de um item; reenviar `consumption` objeto com a mesma chave é repetição.
  - `ProductionOrderTest.reportStoresPlannedActualAndAverageCost`.
- [ ] **Step 2:** `./gradlew :erp:production:test` e `./gradlew :erp:app:test --tests erp.ProductionOrderTest` → FAIL.
- [ ] **Step 3:** implemente.
  - `V9`: cria a tabela e copia os apontamentos antigos: `insert ... select plant_id,order_id,request_id,material_id,consumed,consumed,null from production_stage_report where material_id is not null` (previsto = real: apontamento antigo não soma economia nem excesso). As colunas antigas ficam e passam a ir nulas.
  - `ReportInput.consumption: JsonNode?` aceita lista ou o objeto antigo (vira lista de um); quantidades positivas com a mensagem atual.
  - `accepts`: lista sem material repetido; cada material na OS ("Material ausente na ficha da OS"); comparação da repetição com a lista ordenada por `materialId`.
  - `reportSector`: troque `if (command.consumption != null && !whole) forbidden()` pela regra do teste.
  - `ExecutionService.report`: `ReportMaterials.of` → `MaterialCosts.average` dos materiais → `consume` só dos `actual > 0` → `insert` com as linhas.
  - `JdbcStageReports.forOrder/forOpenOrders/recent` leem a lista da tabela nova junto (join agregado ou segunda consulta por OS, nunca por linha — `QueryChecks.noQueryPerRow`).
- [ ] **Step 4:** → PASS; ajuste os testes que esperavam 409 por reserva insuficiente; `DomainJsonContractTest`, `ContractTest`, `TableOwnershipTest`, `QueryChecks` verdes; `closingDuringConsumptionReleasesOnlyTheUnspentReservation` e `competingStageReportsCannotOverdrawOrDuplicate` continuam com `@Races` e passam com a lista; mutação ≥ 90%.
- [ ] **Step 5:** commit `Economia 3: o apontamento baixa a lista de materiais com previsto e custo gravado`.

### Task 4: Estorno do apontamento

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V10__production_report_reversals.sql`
- Modify: `erp/production/src/main/kotlin/erp/production/domain/Routing.kt` (ou `ReportReversal.kt` novo se passar de 250 linhas), `erp/production/src/main/kotlin/erp/production/application/ExecutionService.kt`, `erp/production/src/main/kotlin/erp/production/application/Ports.kt`, `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStageReports.kt`, `erp/production/src/main/kotlin/erp/production/adapters/web/ProductionControllers.kt`, `platform/access-api/src/main/kotlin/erp/access/api/Authorization.kt:118` (`AuditedOperation`), `docs/openapi.json`
- Test: `erp/production/src/test/kotlin/erp/RoutingRulesTest.kt`, `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`, `erp/app/src/test/kotlin/erp/AuditTrailTest.kt`

**Interfaces:**
- Consumes: `restore` (Tarefa 1); `StageReport.reversed`, `production_report_material` (Tarefa 3).
- Produces:
  - Tabela `production_report_reversal(plant_id, order_id, request_id, report_id, actor_name, actor_issuer, actor_subject, occurred_at)`, PK `(plant_id,order_id,request_id)`, único `(plant_id,order_id,report_id)`, FK do `report_id` para o apontamento; só-inserção.
  - `RoutingProgress.acceptsReversal(order: ProductionOrder, reports: List<StageReport>, reversals: Map<UUID, UUID>, request: UUID, report: UUID, delivered: Long): Boolean` — `reversals` = chave do estorno → apontamento; `delivered` = recebido + perdido da conferência (`KitReceiving.balance` ou `IntermediateReceipts.balance`). Falso na repetição idêntica.
  - `balances`/`finished`/`of` ignoram `reversed`; o consumo de `MaterialProgress` também.
  - `ExecutionService.reverse(plant: PlantId, id: UUID, request: UUID, report: UUID, actor: Actor, actorName: String): Execution`.
  - `AuditedOperation.STAGE_REPORT_REVERSAL("production.report.reverse")`, detalhe `"Estorno do apontamento $report"`.
  - Rota `PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}`, corpo `{ "reportId": uuid }`, `@RequiresAction(Permission.ORDERS_OPEN, Permission.ORDERS_CORRECT)` (fábrica inteira, como a recontagem); devolve `Execution`.

- [ ] **Step 1: Testes que falham** em `RoutingRulesTest`:
  - `reversalGivesThePiecesBackToTheStage`: depois do estorno, `available` volta e o apontamento aparece com `reversed = true`.
  - `reversalIsRefusedWhenTheNextStageUsedThePieces` (conflito "As peças deste apontamento já seguiram no roteiro"), `...whenKitsWereAlreadyReceived` (mesma mensagem), `...onAClosedOrder` ("OS encerrada"), `...twice` ("Apontamento já estornado"), chave reaproveitada para outro apontamento ("Chave de estorno reutilizada com outros dados"), apontamento inexistente (não encontrado "Apontamento ausente nesta OS"). A chave de um estorno não é apontamento: estornar o estorno cai em "Apontamento ausente nesta OS".
  - `reversalOfAReportWithoutMaterialWorks`.
- [ ] **Step 2:** `./gradlew :erp:production:test` → FAIL.
- [ ] **Step 3:** implemente; a regra "etapa seguinte já usou" é: os saldos recalculados sem o apontamento não têm etapa com `available < 0` e `finished ≥ delivered`. `reverse` trava a OS, decide, chama `restore`, grava o estorno, audita e publica `StageReportReversed(override val plant: PlantId, val orderId: UUID, val reportId: UUID) : PlantEvent` (novo no `production-api`; a repetição não publica).
- [ ] **Step 4: Integração** em `ProductionOrderTest`:
  - `reversalReturnsConsumptionToTheReserveThenTheFree`: reserva 18, apontou 20 (2 do livre) → estorno devolve 18 ao reservado e 2 ao livre; o alerta fecha; extrato mostra `return` ligado ao consumo; auditoria gravada uma vez.
  - `@Tag("concurrency") @Races("PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}", "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}") reversalRacingTheNextStageNeverLeavesNegativePieces`: estorno e apontamento da etapa seguinte ao mesmo tempo → um dos dois 409, nunca saldo negativo; dois estornos do mesmo apontamento com chaves diferentes → `[200, 409]`.
  - Rode `./gradlew :erp:app:test --tests erp.ProductionOrderTest --tests erp.AuditTrailTest` → PASS; `ContractTest` e `PermissionKeysTest` verdes.
- [ ] **Step 5:** commit `Economia 4: o apontamento errado é estornado com peças e consumo`.

### Task 5: Encerramento com conferência dos materiais

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V11__production_closure_materials.sql`, `erp/production/src/main/kotlin/erp/production/domain/ClosureMaterials.kt`
- Modify: `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt:148-161`, `erp/production/src/main/kotlin/erp/production/application/Ports.kt`, `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcOrders.kt`, `erp/production/src/main/kotlin/erp/production/adapters/web/ProductionControllers.kt:51,121-132`, `erp/production-api/.../ProductionApi.kt:309` (KDoc de `OrderClosed`), `docs/openapi.json`
- Test: `erp/production/src/test/kotlin/erp/ProductionRulesTest.kt`, `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`

**Interfaces:**
- Consumes: `consume` (Tarefa 1), `MaterialCosts` (Tarefa 2), `ReportMaterial` (Tarefa 3), `RoutingProgress.finished`.
- Produces:
  - `CloseOrder(reason, totalCost = null, materials: List<ActualMaterial> = emptyList())` — uma linha por material: **baixa no encerramento** (consumo real da parte da lista do produto e/ou perda).
  - `object ClosureMaterials { fun listPlanned(order: ProductionOrder, finished: Long): Map<UUID, Quantity>; fun of(order: ProductionOrder, finished: Long, lines: List<Consumption>): List<ReportMaterial> }` — parte da lista por kit = `OrderMaterial.perKit − Σ parâmetros MATERIAL do material em todas as etapas` (peças e produto); `planned = parte da lista × finished`; recusa material repetido ("Material repetido no encerramento") e fora da OS ("Material ausente na ficha da OS"); quantidade ≥ 0 pelas regras do razão. Material omitido não gera linha.
  - Tabela `production_closure_material(plant_id, order_id, material_id, planned, actual, unit_cost)` com as mesmas colunas e CHECKs de `production_report_material`, PK `(plant_id,order_id,material_id)`, FK para `production_order`; só-inserção.
  - `OrderLifecycle.close(plant, id, actor, reason, totalCost, reading, materials: List<Consumption>)`; `OrderRepository.insertClosure(plant, id, lines: List<ReportMaterial>)` e `closure(plant, id): List<ReportMaterial>`.

- [ ] **Step 1: Testes que falham** em `ProductionRulesTest`:
  - `listPlannedFollowsFinishedKitsAndExcludesStepParts`: tinta 0.05 na lista + 0.1 na Pintura (perKit total 0.15), 8 kits concluídos → `listPlanned = 0.4`; material só de etapa → `0`.
  - `closureRefusesRepeatedOrForeignMaterials`.
- [ ] **Step 2:** `./gradlew :erp:production:test` → FAIL.
- [ ] **Step 3:** implemente; em `close`, depois de `order.close(...)` devolver verdadeiro: `ClosureMaterials.of` → custo médio → `consume(plant, id, reportId = id, linhas com actual > 0)` (o encerramento é único por OS: a chave do movimento é o id da OS, KDoc no `consume`) → `insertClosure` → `releaseRemaining` (como hoje) → resto igual. A repetição (mesmo motivo) não baixa de novo.
- [ ] **Step 4: Integração** em `ProductionOrderTest`:
  - `closureWritesOffListConsumptionAndLossesThenReturnsTheRest`: material só da lista (previsto 0.4, real 0.5) e material de etapa (perda 1) → baixa 0.5 e 1, a reserva restante volta ao livre, `OrderClosed` uma vez; perda além do reservado restante sai do livre e pode deixar negativo com alerta.
  - `closureWithoutMaterialsBehavesAsToday` (os testes de encerramento atuais seguem verdes sem `materials`).
  - `sameMaterialInTheListAndInStepsHasOneClosureLine` (Review Focus 4).
  - O `@Races` de `closingDuringConsumptionReleasesOnlyTheUnspentReservation` ganha uma linha de material no corpo do encerramento e continua passando.
  - `./gradlew :erp:app:test --tests erp.ProductionOrderTest` → PASS.
- [ ] **Step 5:** commit `Economia 5: o encerramento confere a baixa de cada material antes de devolver a reserva`.

### Task 6: Economia, excesso e economia líquida da OS

**Files:**
- Create: `erp/production/src/main/kotlin/erp/production/domain/Economy.kt`
- Modify: `erp/production/src/main/kotlin/erp/production/application/ProductionVisibility.kt` (ou `ExecutionService.kt`), `erp/production/src/main/kotlin/erp/production/adapters/web/ProductionControllers.kt`, `docs/openapi.json`
- Test: `erp/production/src/test/kotlin/erp/EconomyTest.kt` (`@Tag("unit")`), `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`, `erp/app/src/test/kotlin/erp/UnitFieldProjectionTest.kt`

**Interfaces:**
- Consumes: `StageReports.materials` (Tarefa 3), `reversed` (Tarefa 4), `OrderRepository.closure`, `ClosureMaterials.listPlanned` (Tarefa 5).
- Produces:
  - `data class StepUsage(val pieceIndex: Int?, val stepIndex: Int?, val stage: String, val planned: Quantity, val actual: Quantity, val amount: Money?, val uncosted: Boolean)` — `pieceIndex/stepIndex` nulos e `stage = "Encerramento"` para a linha do encerramento.
  - `data class MaterialUsage(val materialId: UUID, val name: String, val unitCode: String, val planned: Quantity, val actual: Quantity, val amount: Money?, val uncosted: Boolean, val listPlanned: Quantity, val steps: List<StepUsage>)`.
  - `data class ConsumptionSummary(val saving: Money?, val excess: Money?, val net: Money?, val materials: List<MaterialUsage>)`.
  - `object Economy { fun of(order: ProductionOrder, reports: List<StageReport>, rows: Map<UUID, List<ReportMaterial>>, closure: List<ReportMaterial>, showCosts: Boolean): ConsumptionSummary }`.
  - Rota `GET /api/units/{plant}/production-orders/{id}/consumption` — exige `orders.open` na fábrica inteira (a visão setorial não vê materiais); `showCosts = reading.allowsField(Permission.ORDERS_COSTS)`.

- [ ] **Step 1: Testes que falham** em `EconomyTest`:
  - `differenceIsClassifiedPerMaterialAndStage`: tinta Pintura previsto 0.4 real 0.3 a R$ 10/l → Economia 1,00; chapa Corte previsto 2 real 2.5 a R$ 8 → Excesso 4,00; líquida −3,00. Dois apontamentos na mesma etapa (+0.1 e −0.1) somam 0, nem economia nem excesso.
  - `eachRowUsesItsOwnSnapshotCost`: mesma etapa apontada a R$ 10 e depois a R$ 12 → valores pelos custos gravados.
  - `reversedReportsDoNotCount`.
  - `closureLossAddsToExcessAndListSavingCounts`: perda 1 a R$ 8 → Excesso +8,00 na linha "Encerramento"; lista prevista 0.4 real 0.3 → Economia.
  - `uncostedMaterialShowsQuantitiesOnly`: material sem custo → `amount null`, `uncosted true`, fora dos totais; com todos sem custo, totais `0,00` e as linhas marcadas (Review Focus 5).
  - `withoutCostsPermissionThereIsNoMoney`: `showCosts = false` → `saving/excess/net/amount` nulos.
  - Arredondamento: soma em `BigDecimal` e só o total de cada linha e de cada indicador passa por `Money.of`.
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.EconomyTest` → FAIL.
- [ ] **Step 3:** implemente; nome da etapa pelo `order.route(i)`.
- [ ] **Step 4: Integração** `ProductionOrderTest.consumptionSummaryShowsMoneyOnlyToWhoSeesCosts` (operador sem `orders.data.costs` recebe quantidades e `null` em R$; quem alcança só um setor recebe 404) e `UnitFieldProjectionTest` com o campo novo; `./gradlew :erp:app:test --tests erp.ProductionOrderTest --tests erp.UnitFieldProjectionTest` → PASS; mutação ≥ 90%.
- [ ] **Step 5:** commit `Economia 6: a OS mostra economia, excesso e economia líquida por material e etapa`.

### Task 7: Alerta de estoque negativo no Painel e no Estoque

**Files:**
- Modify: `erp/dashboard/build.gradle.kts` (+ `:erp:stock-api`), `erp/dashboard/src/main/kotlin/erp/dashboard/application/DashboardQueries.kt:192-218` (`CurrentSituation`), `erp/dashboard/src/main/kotlin/erp/dashboard/adapters/web/DashboardControllers.kt:101-122`, `docs/openapi.json`, `frontend/packages/shared/src/api/schema.d.ts`, `frontend/packages/dashboard/src/components/CurrentSituation.tsx`, `frontend/packages/stock/src/components/StockSummary.tsx`, `frontend/packages/stock/src/domain/movements.ts` (`movementTitles.return = "Devolução de apontamento"`)
- Test: `erp/app/src/test/kotlin/erp/DashboardChangesTest.kt`, `frontend/tests/factory-dashboard.test.tsx`, `frontend/tests/stock.test.tsx`

**Interfaces:**
- Consumes: `NegativeStock`, `StockAlert`, `StockWentNegative`, `MovementKind.RETURN` (Tarefa 1); `ProductionOrders.numbers`.
- Produces: `data class StockAlertRow(val materialId: UUID, val name: String, val unitCode: String, val free: Quantity, val orderNumber: Long?)`; `CurrentSituation.stockAlerts(plant: PlantId): CurrentRows<StockAlertRow>`; rota `GET /api/units/{plant}/dashboard/current/stock-alerts` com `@RequiresAction(Permission.DASHBOARD_OPEN, Permission.STOCK_OPEN)`.

- [ ] **Step 1: Testes que falham**:
  - `DashboardChangesTest.negativeStockAlertOpensAndClosesByItself`: consumo além do livre → a rota lista o material com a OS; `StockWentNegative` avisa o painel (revisão nova); entrada que volta o livre a ≥ 0 → lista vazia; sem `stock.open` → 403.
  - `factory-dashboard.test.tsx`: "o painel mostra o alerta de estoque negativo com material, OS e quanto falta" e "sem alerta, o bloco não aparece".
  - `stock.test.tsx`: "material com disponível negativo mostra Estoque negativo em destaque" e "o extrato nomeia a devolução de apontamento".
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.DashboardChangesTest` e `npx vitest run tests/factory-dashboard.test.tsx tests/stock.test.tsx` → FAIL.
- [ ] **Step 3:** implemente; `npm run api:types`; bloco novo no `CurrentSituation.tsx` com o `SnapshotBlock` existente; quantidade pelo `displayQuantity`.
- [ ] **Step 4:** → PASS; `ModuleGraphTest` aceita a dependência nova; `npm run lint` sem issue nova.
- [ ] **Step 5:** commit `Economia 7: o estoque negativo vira alerta no painel e no estoque`.

### Task 8: Kanban — materiais previstos no apontamento e estorno

**Files:**
- Create: `frontend/packages/production/src/components/ConsumptionFields.tsx` (linhas de material: previsto, real editável, incluir outro material da OS), `frontend/packages/production/src/components/ReportReversal.tsx` (botão "Estornar" com confirmação)
- Modify: `frontend/packages/production/src/domain/execution.ts` (`Consumption[]`, `reversed`), `frontend/packages/production/src/domain/intents.ts:24-45` (`parseReport` lê lista e o objeto antigo), `frontend/packages/production/src/components/ReportForm.tsx`, `frontend/packages/production/src/components/ReportArea.tsx`, `frontend/packages/production/src/components/StageWork.tsx` (histórico em arquivo próprio para ficar ≤ 200 linhas), `frontend/packages/production/src/components/ReportHistory.tsx`, `frontend/packages/production/src/api.ts` (`reverseReport`)
- Test: `frontend/tests/domain-production.test.ts`, `frontend/tests/production-intents.test.ts`, `frontend/tests/kanban.test.tsx`

**Interfaces:**
- Consumes: contrato das Tarefas 3 e 4; `plannedMaterial(param, cardQuantity, perKit)` e `StepProgress.parameters` (item 1, Tarefa 8).
- Produces:
  - `ReportData.consumption: Consumption[]`; `StageReport.reversed?: boolean`.
  - `prefilledConsumption(step: StepProgress, pieces: number, perKit: number): { materialId: string; planned: string }[]` em `execution.ts` — um item por parâmetro material, previsto por `plannedMaterial` com concluídas + perdidas.
  - `reverseReport(api, orderId, requestId, reportId)` → `PUT .../report-reversals/{requestId}`.
  - Nome e unidade do material: de `work.materials` quando a visão é inteira; na visão do setor, do próprio parâmetro (o que a Tarefa 8 do item 1 já mostra).

- [ ] **Step 1: Testes que falham**:
  - `domain-production.test.ts`: "o consumo previsto acompanha concluídas mais perdidas"; "material zerado não vai no apontamento".
  - `production-intents.test.ts`: "intenção guardada com consumption objeto vira lista de um item"; "lista com material repetido é descartada".
  - `kanban.test.tsx`: "o apontamento já traz os materiais da etapa com o previsto e envia o real corrigido"; "incluir outro material da OS só aparece para quem vê a OS inteira"; "apontar sem material envia lista vazia"; "consumo acima do reservado é enviado e confirmado como qualquer apontamento"; "Estornar pede confirmação, devolve as peças e marca o apontamento como estornado"; "Estornar não aparece sem orders.correct"; "recusa do estorno mostra a mensagem do servidor".
- [ ] **Step 2:** `npx vitest run tests/domain-production.test.ts tests/production-intents.test.ts tests/kanban.test.tsx` em `frontend/` → FAIL.
- [ ] **Step 3:** implemente; a mensagem de recusa genérica do `StageWork` deixa de citar "a reserva do material".
- [ ] **Step 4:** → PASS; `npm run lint` sem issue nova; cada componente ≤ 200 linhas.
- [ ] **Step 5:** commit `Economia 8: o kanban aponta os materiais previstos da etapa e estorna apontamento`.

### Task 9: OS — indicador, aba Consumo e conferência do encerramento

**Files:**
- Create: `frontend/packages/production/src/components/ConsumptionBadge.tsx` (Economia, Excesso e Economia líquida no topo; negativa = "Excesso líquido" em vermelho; clique abre a aba), `frontend/packages/production/src/components/OrderConsumption.tsx` (tabela previsto, real, diferença, R$ por material; linha expande o detalhe por etapa), `frontend/packages/production/src/components/ClosureReview.tsx` (por material: previsto, já baixado, sobra só leitura, campo "Consumo real" para material só da lista, "Perda" para material só de etapa, "Consumo real e perda" para os dois; confirmar envia `materials`)
- Modify: `frontend/packages/production/src/components/OrderDetail.tsx:45-64,137-158` (abas "Ordem" e "Consumo" no padrão `role="tablist"` do `StockTabs.tsx`; `Closure` vira `ClosureReview`), `frontend/packages/production/src/api.ts` (`productionPaths.consumption`), `frontend/packages/production/src/domain/order.ts` (tipos de `ConsumptionSummary`)
- Test: `frontend/tests/production.test.tsx`, `frontend/tests/domain-production.test.ts`

**Interfaces:**
- Consumes: `GET .../consumption` (Tarefa 6), `CloseOrder.materials` (Tarefa 5), `MaterialUse.remaining` (Tarefa 3, nunca negativo).
- Produces: `closureDefaults(summary: ConsumptionSummary, materials: MaterialUse[]): { materialId: string; quantity: string; leftover: string }[]` em `order.ts` — `quantity` = `listPlanned` (0 para material só de etapa); `leftover = max(reservado restante − quantity, 0)`, recalculado ao digitar.

- [ ] **Step 1: Testes que falham**:
  - `domain-production.test.ts`: "a conferência preenche o consumo da lista pelo previsto dos kits e a sobra pelo reservado restante"; "a sobra nunca fica negativa".
  - `production.test.tsx`: "o topo da OS mostra Economia, Excesso e Economia líquida e abre a aba Consumo"; "economia líquida negativa aparece como Excesso líquido em vermelho"; "a linha do material expande o detalhe por etapa e a linha Encerramento"; "sem orders.data.costs a aba mostra só quantidades"; "material sem custo mostra sem custo"; "Encerrar OS abre a conferência e envia consumo e perda por material"; "a OS de intermediário continua pedindo o custo total".
- [ ] **Step 2:** `npx vitest run tests/production.test.tsx tests/domain-production.test.ts` → FAIL.
- [ ] **Step 3:** implemente; R$ pelo formatador de dinheiro do `@erp/shared`; `npm run api:types` se ainda não rodou.
- [ ] **Step 4:** → PASS; `./scripts/verify.ps1 -Stage Fast` → PASS.
- [ ] **Step 5:** commit `Economia 9: a OS mostra a economia e confere sobras e perdas no encerramento`.

### Task 10: Jornadas, comportamento, glossário e verificação final

**Files:**
- Modify: `frontend/e2e/production.spec.ts` (aponta com material previsto corrigido, passa da reserva, vê o alerta, estorna, encerra com perda e confere Economia/Excesso), `frontend/e2e/dashboard.spec.ts` (alerta), `frontend/e2e/stock.spec.ts` (negativo e devolução no extrato), retratos (`erp/app/src/test/kotlin/erp/portrait/*`, `frontend/e2e/portrait`), `docs/comportamento/producao.md`, `docs/comportamento/telas-producao.md`, `docs/comportamento/estoque.md` (regra "físico pode ficar negativo só pelo consumo", fato `StockWentNegative`, movimento `return`), `docs/comportamento/painel.md`, `docs/comportamento/custos.md` (custo médio usado pela Produção), `docs/glossario.md` (Previsto, Consumo real, Economia, Excesso, Economia líquida, Sobra, Perda do encerramento, Estorno de apontamento, Estoque negativo), `graphify-out/`

- [ ] **Step 1:** escreva os passos novos das jornadas e rode `./scripts/verify.ps1 -Stage E2E` pelo painel de Terminal → FAIL nos passos novos.
- [ ] **Step 2:** ajuste até PASS.
- [ ] **Step 3:** documente telas, rotas (`/consumption`, `/report-reversals/{requestId}`, `/dashboard/current/stock-alerts`), permissões e regras; `python scripts/behavior_map.py` e `python scripts/inventory.py` → PASS (toda rota de comando com `@Races`).
- [ ] **Step 4:** `./scripts/verify.ps1` completo → PASS; `./gradlew pitest -PmutationThreshold=90` e `npm run mutation` (um de cada vez) ≥ 90%; `graphify update .`.
- [ ] **Step 5:** commit `Economia 10: jornadas, comportamento e glossário do consumo real`.

### Task 11: Duas casas em todo campo digitado (executada logo depois da Tarefa 2)

Decisão do cliente (08/12/2026): todo campo em que o usuário digita um número com vírgula — dinheiro, tempo, peso, quantidade, qualquer um — aceita **no máximo 2 casas**. Dinheiro já é assim (ADR 0008); agora vale para todos. Dado antigo com mais casas é arredondado a 2 (meia para cima) ao abrir/salvar, sem perguntar; a conversão de peça em ficha de peça também arredonda (0,25 ÷ 3 → 0,08). Versões já publicadas (congeladas) não são reescritas. Contas internas (previsto, custo, rateio, consumo calculado, `Quantity` do razão) seguem com 6 casas.

**Files:**
- Create: `docs/adr/0016-campo-digitado-com-duas-casas.md` (revê o escopo do ADR 0008; índice em `docs/adr/README.md`)
- Modify: `platform/kernel/src/main/kotlin/erp/shared/kernel/Values.kt` (`Limits.TYPED_SCALE = 2` e `BigDecimal.fitsTyped()`: > 0, até 12 inteiros, até 2 casas; variante que aceita zero onde o campo aceita zero), todo DTO de entrada que lê decimal digitado (levante com `grep` nos `adapters/web` de cada contexto: Engenharia — quantidades por kit, tempo, peso; Estoque — entradas, ajustes, inventário; Compras; Vendas; Produção — consumo, recontagem; Custos — taxas), `frontend/packages/shared/src/domain/decimal.ts` (`DECIMAL` do digitado com 2 casas; um `typedDecimal(text)` que arredonda meia para cima a 2 casas para preencher campo com valor salvo ou calculado), os formulários que preenchem campo com valor do servidor, a conversão de peça em ficha de peça (Engenharia), `docs/comportamento/*` afetados, `docs/glossario.md` se houver termo.
- Test: `platform/kernel/src/test/...` (unitário de `fitsTyped`), os testes de integração de cada rota alterada (um caso com 3 casas → 400 com a mensagem), `frontend/tests/*` dos formulários (3 casas recusadas na tela; valor antigo 0,125 abre como 0,13), o teste da conversão de peça (0,25 ÷ 3 → 0,08).

**Interfaces:**
- Produces: `Limits.TYPED_SCALE`, `BigDecimal.fitsTyped()`, mensagem única do kernel para o excesso de casas: "Informe no máximo 2 casas decimais" (constante no kernel, reaproveitada; a tela mostra o mesmo texto); `typedDecimal` e o `DECIMAL` de 2 casas no `@erp/shared`.
- Tarefas 3, 5, 8 e 9 deste plano e as do 2b usam `fitsTyped` no que o usuário digita.

- [ ] **Step 1: Inventário** em `task-11-inventario.md` (no workspace do SDD): cada campo decimal digitado (tela, rota, DTO, validação atual), cada lugar que preenche campo editável com valor salvo/calculado. Sem esse inventário, não comece.
- [ ] **Step 2: Testes que falham** (kernel, uma integração por rota, front por formulário, conversão de peça).
- [ ] **Step 3:** implemente; nenhum campo do inventário fica de fora; o razão interno continua com 6 casas (os testes atuais de cálculo não mudam).
- [ ] **Step 4:** `./scripts/verify.ps1 -Stage Fast` → PASS; integração das rotas alteradas → PASS; `docs/openapi.json` atualizado se o esquema documenta o formato (`ContractTest`), `npm run api:types`.
- [ ] **Step 5:** commit `Economia 11: todo campo digitado aceita no máximo duas casas`.
