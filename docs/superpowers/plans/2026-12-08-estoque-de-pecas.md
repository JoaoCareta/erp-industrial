# Estoque de peças e excedente (item 2b) — plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a primeira etapa da peça aceita excedente, cada etapa pergunta se ele segue ou vai para o estoque, o saldo de peças do Planejamento ganha a etapa em que a peça parou (com custo médio), e a peça do estoque é reservada sozinha para a OS liberada há mais tempo, que corta menos.

**Architecture:** forma A′. O saldo de peças do Planejamento (`piece_movement` + `completedParts` − separações) ganha a dimensão `stage` (nome da etapa; `null` = "pronta", que é o saldo de hoje) e o custo médio móvel gravado em cada movimento. Na Produção, o apontamento ganha uma trilha paralela de excedente (`excess`, `excessLost`, `excessTo`) que nunca entra no lote, nos kits nem no `completedParts`; a OS ganha `stockParts` (peças recebidas do estoque, por etapa), que reduzem o lote da primeira etapa e entram na etapa seguinte. A Produção chama o Planejamento pela SPI `PartStockEntries` (na `production-api`, ADR 0002) e o Planejamento chama a Produção por `ProductionOrders`. A reserva automática de uma entrada roda depois do commit, numa transação própria que trava as OS candidatas antes da peça.

**Tech Stack:** Kotlin + Spring Boot + Jackson 3 (`tools.jackson`), MariaDB/Flyway, React + TypeScript (pacotes npm por contexto), JUnit 5, Vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-08-estoque-de-pecas-design.md` (depende de `2026-12-08-etapas-do-roteiro-design.md`, já nesta branch: commits "Etapas 1..6").

**Pré-requisito: o item 2a (`docs/superpowers/specs/2026-12-08-consumo-real-e-economia-design.md`) já está na master.** Este plano usa, pela intenção (confira o nome real no código do 2a antes de cada tarefa e use o dele):
- **2a-1. Consumo em lista com R$ gravado:** `StageCommand`/`StageReport` levam a lista de consumos do apontamento, e cada consumo tem o R$ gravado pelo custo médio do material no momento (nulo = "sem custo"). Usado no custo do excedente (Tarefa 4).
- **2a-2. Redução da reserva de material da OS:** operação de `StockReservations` que devolve ao livre parte do reservado de uma OS (linhas `ReservationLine`). Aqui chamada `StockReservations.reduce(plant, orderId, lines)` (Tarefa 5).
- **2a-3. Estorno de apontamento:** comando que estorna um apontamento (peças e consumo). A Tarefa 4 pendura nele o estorno da entrada do excedente.
- **2a-4. Encerramento com conferência (sobras e perdas):** o `OrderLifecycle.close` do 2a. A Tarefa 5 acrescenta a devolução das peças do estoque não usadas.
- **2a-5. Aba Consumo da OS:** a Tarefa 8 acrescenta nela a linha "Peças do estoque" (R$ só para quem vê custos).
- **2a-6. Migrações:** o 2a também cria `V*.sql`. Aqui as versões são **V8, V9 e V10** (a maior nesta branch é `V7__stage_names_from_records.sql`); **renumere na execução** para seguir a maior versão da master, mantendo a ordem.

## Global Constraints

- Siga `AGENTS.md` e `docs/como-criar-feature.md`. Teste primeiro; regra de negócio no domínio com `@Tag("unit")`; serviço só carrega, chama a regra e grava.
- Nunca `!!` no Kotlin nem `!` de não nulo no TypeScript; `checkNotNull` com mensagem; JDBC que sempre devolve usa `one(...)`.
- Teste de aceite sem `@Autowired` em parâmetro de método.
- Arquivos até 250 linhas (Kotlin) e 200 (componente React); separe arquivo novo quando passar. `PlanningRulesTest` e `RoutingRulesTest` já estão perto: os testes novos vão em arquivos novos.
- Limites com nome; números do SQL com nome (`sqlNumbersHaveNames`); leitura de `piece_movement` sempre com `plant_id` e `part_id` na chave (`QueryChecks`); nada de leitura em laço (`noQueryInALoop`): lotes por `IN_CHUNK`.
- Dinheiro: o que é digitado ou mostrado é `Money` com duas casas (ADR 0008); custo unitário interno é `UnitCost` (`Limits.UNIT_COST_SCALE`); no `-api`, quantidade é `Quantity` ou `Int`, custo é `UnitCost`/`Money`, nunca `BigDecimal`.
- Etapa da peça no estoque: `stage: String?`, o **nome** da etapa no roteiro (até `Limits.STEP_NAME` = 80); `null` = "pronta". A peça é o `partId` do cadastro.
- Lock: OS antes das peças (como a separação); várias OS em ordem de `releasedAt`, depois `number`.
- Comando novo ou mudado tem teste `@Tag("concurrency")` com `@Races` (`scripts/inventory.py`, `RaceRoutes`).
- Ao mudar JSON do domínio: apague `erp/app/src/test/resources/contract/domain-json.txt` e rode `DomainJsonContractTest`; ao mudar rota/esquema: `docs/openapi.json` (o `ContractTest` aponta) e `npm run api:types` em `frontend/`. Porta nova ou método novo de porta: caso em `PortContractTest`. Tabela/coluna: `TableOwnershipTest`.
- Texto de tela em português; código em inglês.
- Verificação por estágio: `./scripts/verify.ps1 -Stage Fast`, depois `Integration`, depois `E2E` (E2E pelo painel de Terminal, esperando o arquivo `.done`).

## Decisões deste plano (lacunas do spec)

1. **Excedente é trilha paralela.** O apontamento grava `quantity`/`lost` (lote, como hoje) e `excess`/`excessLost` (excedente). Em cada apontamento o lote é consumido antes: só há excedente quando `quantity + lost` esgota o lote disponível da etapa. Na primeira etapa, `excessLost = 0` e `excess` ≤ lote da peça (trava contra erro de digitação). No roteiro do produto não há excedente.
2. **Necessidade da OS = lote ainda não iniciado** (disponível na primeira etapa da peça). Peças já em processo não são trocadas, para a OS não sobrar peça.
3. **"Pronta" só oferece estoque de movimento:** oferecível(P, pronta) = mín(livre da peça, saldo dos movimentos em pronta); nunca as peças que outra OS concluiu no lote. A peça pronta reservada conta como concluída na última etapa da OS destino.
4. **Custo da entrada** = Σ por etapa s ≤ E de (R$ de material baixado em s + minutos por peça × concluídas(s) × R$/hora(s) ÷ 60) ÷ concluídas(s), com concluídas = lote + excedente. Igual à fórmula do spec quando as etapas concluíram o mesmo; tempo = parâmetros `TIME` da etapa ÷ `perKit` (o tempo calculado do laser não está na OS); etapa sem R$/hora conta só o material.
5. **Custo médio** só das entradas valoradas por movimento (inventário com custo, excedente, devolução); as concluídas do lote não entram. Inventário inicial aceita custo opcional; "ajuste para mais" entra pelo médio atual; perda e reserva automática saem pelo médio atual.
6. **Gatilho:** na entrada (movimento que aumenta o livre), depois do commit, transação própria; na liberação, dentro da liberação e só para a OS liberada, da etapa mais adiantada para a menos. OS antiga sem `partId` não recebe.
7. **Desfazer no encerramento:** devolve mín(recebidas do estoque na etapa k, disponível em k) para "peça · etapa anterior a k" pelo custo da reserva. Não há cancelamento de OS liberada no sistema.
8. **Redução de material:** só os parâmetros `MATERIAL` das etapas da peça antes de k, × n ÷ `perKit`; a lista do produto fica.
9. **Estoque fora de "pronta"** aceita só inventário inicial, ajuste para mais, perda e estorno; estorno manual só de movimento manual; o excedente se estorna pelo estorno do apontamento (2a), recusado se o livre não cobrir.
10. **Custo visível** só com `stock.data.costs`; a aba Peças do Estoque aparece com `planning.open`. O painel do turno conta só o lote.

## Review Focus

1. **Excedente nunca vira kit nem conta em dobro na última etapa:** `finished`, kits recebidos e `completedParts` seguem só o lote; o excedente pronto entra por movimento. Teste na Tarefa 3 e na Tarefa 4.
2. **Duas entradas e uma liberação ao mesmo tempo** para a mesma peça·etapa: cada unidade é reservada uma vez e nenhuma OS recebe acima da necessidade. Teste na Tarefa 6.
3. **Peças concluídas no lote de outra OS** (saldo "pronta" de hoje) não são tomadas pela reserva automática na liberação. Teste na Tarefa 6.
4. **Estorno (2a) de apontamento cujo excedente já foi reservado por outra OS:** recusado com mensagem clara, sem deixar saldo negativo. Teste na Tarefa 4.
5. **OS encerrada com peças do estoque ainda paradas na etapa:** voltam ao estoque e são reoferecidas; a OS antiga com movimentos sem etapa continua lendo "pronta". Testes nas Tarefas 2 e 5.

---

### Task 1: Saldo por etapa e custo médio no domínio do Planejamento

**Files:**
- Modify: `erp/planning/src/main/kotlin/erp/planning/domain/Parts.kt` (`PartMoveKind`, `PartEvent`, `PartEntry`, `PartMove`, `PartLedger`), `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt` (`StockNeed`)
- Create: `erp/planning/src/main/kotlin/erp/planning/domain/PartStock.kt`
- Test: `erp/planning/src/test/kotlin/erp/planning/domain/PartStockRulesTest.kt` (`@Tag("unit")`)

**Interfaces:**
- Produces:
  - `PartMoveKind` ganha `GAIN("gain", 1, 0)`, `EXCESS("excess", 1, 0)`, `ALLOCATE("allocate", -1, 0)`, `GIVE_BACK("giveBack", 1, 0)` e as propriedades `manual: Boolean` (falso nos três de sistema) e `anyStage: Boolean` (verdadeiro em `OPENING`, `GAIN`, `LOSS`, `REVERSAL` e nos de sistema).
  - `PartEvent`, `PartEntry` e `PartMove` ganham `stage: String? = null`, `unitCost: UnitCost? = null`, `orderId: UUID? = null`; `PartEvent`/`PartEntry` ganham `average: UnitCost?` (custo médio de peça·etapa depois do movimento).
  - `data class PartStage(val partId: UUID, val stage: String?)`.
  - `PartLedger.move(move, current: PartBalance)` passa a conferir abertura, reserva manual e livre **por peça·etapa** (eventos filtrados por `partId` e `stage`) e calcula `average`.
  - `object PartCost { fun after(quantity: Long, average: UnitCost?, physical: Int, unitCost: UnitCost?, reversing: PartEvent?): UnitCost? }` — médio móvel: entrada valorada recalcula; saída mantém; estorno de entrada tira o valor dela; quantidade zerada fica nula.
  - `fun offerable(stage: String?, free: Long, moved: Long): Long` — `stage == null` → `minOf(free, moved)`; senão `free`.
  - `data class StockNeedShare(val orderId: UUID, val quantity: Int)` e `fun allocate(offerable: Long, needs: List<StockNeed>): List<StockNeedShare>` — da mais antiga à mais nova, até a necessidade de cada uma (usa `StockNeed` da Tarefa 5; declare-o já nesta tarefa em `erp/production-api/.../ProductionApi.kt`: `data class StockNeed(val orderId: UUID, val number: Long, val releasedAt: Instant, val pieceIndex: Int, val stepIndex: Int, val quantity: Int)`).

- [ ] **Step 1: Testes que falham** em `PartStockRulesTest`:
  - `openingIsOncePerPartAndStage`: abertura de A·Corte e de A·pronta passam; segunda abertura de A·Corte → 409 "O inventário inicial desta peça já foi registrado".
  - `stagesOtherThanReadyRefuseAssemblyMoves`: `RESERVE` em A·Corte → 409 "Esta operação vale só para peças prontas".
  - `manualRouteRefusesSystemKinds`: `PartMoveKind.EXCESS.manual == false`; `PartMoveKind.parse` continua aceitando as chaves.
  - `movingAverage`: 10 a R$ 2,00 e 10 a R$ 4,00 → médio 3; perda de 5 mantém 3; estorno da segunda entrada (qtd 15 → 5) → (15×3 − 10×4) ÷ 5 = 1; estorno que zera → `null`.
  - `gainEntersAtTheCurrentAverage` e `unvaluedOpeningKeepsTheAverageNull`.
  - `readyOffersOnlyMovedStock`: `offerable(null, free = 30, moved = 5) == 5`; `offerable("Corte", 7, 7) == 7`.
  - `allocationGoesToTheOldestUpToItsNeed`: oferecível 8, necessidades [5 (antiga), 6] → [5, 3]; oferecível 0 → vazio.
- [ ] **Step 2:** `./gradlew :erp:planning:test --tests erp.planning.domain.PartStockRulesTest` → FAIL.
- [ ] **Step 3:** implemente; `PlanningRulesTest` continua verde sem mudança (movimento sem etapa = pronta).
- [ ] **Step 4:** `./gradlew :erp:planning:test` → PASS; `./gradlew :erp:planning:pitest -PmutationThreshold=90` ≥ 90%.
- [ ] **Step 5:** commit `Peças 1: o saldo de peças ganha a etapa e o custo médio`.

### Task 2: Movimentos por etapa no banco, na rota e na leitura do saldo

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V8__piece_movement_stage_and_cost.sql` — em `piece_movement`: `stage varchar(80) null`, `unit_cost decimal(30,12) null`, `average_cost decimal(30,12) null`, `order_id uuid null`, índice `piece_movement_stage (plant_id, part_id, stage, created_at, id)`. Linhas antigas ficam com `stage` nulo (= pronta).
- Modify: `erp/planning/src/main/kotlin/erp/planning/adapters/persistence/JdbcPieceMovements.kt`, `erp/planning/src/main/kotlin/erp/planning/application/PlanningServices.kt` (`PieceMovements`, `PartPlanning`), `erp/planning/src/main/kotlin/erp/planning/application/PartMoveService.kt`, `erp/planning/src/main/kotlin/erp/planning/adapters/web/PlanningController.kt`, `erp/planning/src/main/kotlin/erp/planning/domain/Parts.kt` (`KitPart`/`PartCapacity` ganham `steps: List<String>`), `erp/planning-api/src/main/kotlin/erp/planning/api/PlanningApi.kt` (`PartMoved` ganha `stage: String? = null`), `erp/engineering-api/src/main/kotlin/erp/engineering/api/EngineeringApi.kt` + implementação em `erp/engineering` (`CatalogLookup.parts`), `docs/openapi.json`, `erp/app/src/test/resources/contract/domain-json.txt`
- Test: `erp/app/src/test/kotlin/erp/PartStockTest.kt` (novo), `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: Tarefa 1.
- Produces:
  - `PieceMovements.totals(plant, parts): Map<PartStage, PartBalance>` e `PieceMovements.averages(plant, parts): Map<PartStage, UnitCost>` (último `average_cost` de cada peça·etapa, uma consulta com `row_number() over (partition by part_id, stage order by created_at desc, id desc)`); `forMove` continua lendo a peça inteira.
  - `PartPlanning.balances(group, plant, parts)` continua devolvendo **só pronta** (`Map<UUID, PartBalance>`, capacidade e separação inalteradas); novo `PartPlanning.stock(group, plant, parts): Map<PartStage, PartBalance>` (pronta = `completedParts` + movimentos − separações; outras etapas = só movimentos).
  - `CatalogLookup.parts(group: GroupId, ids: Collection<UUID>): Map<UUID, CatalogEntry>` (em lotes de `IN_CHUNK`).
  - `data class PartStockRow(val partId: UUID, val name: String, val stage: String?, val physical: Long, val reserved: Long, val free: Long, val averageCost: Money?)` e `GET /api/units/{plant}/planning/parts` (`planning.open`) → `List<PartStockRow>`, por nome (pt-BR) e pela ordem pronta primeiro; `averageCost` só para `availableScope(actor, STOCK_OPEN, plant).shows(STOCK_COSTS)`, senão nulo. Leitura limitada pelo cadastro de peças (sem paginação, como a lista de materiais).
  - `PieceMove` (corpo do `PUT .../planning/movements/{key}`) ganha `stage: String? = null` e `unitCost: JsonNode? = null` (só no `opening`, duas casas; informar sem `stock.data.costs` → 403). O histórico (`PartEntry`) leva `stage`, `unitCost` e `average` com a mesma regra de visibilidade. A rota recusa `kind` de sistema com 400 "Tipo de movimento inválido".
  - `PartCapacity.steps` = nomes das etapas da peça na ficha (para o campo Etapa da tela).

- [ ] **Step 1: Testes que falham** em `PartStockTest`:
  - `openingByStageShowsBalanceAndAverageCost`: inventário inicial de A·Corte 10 a R$ 2,50 e de A pronta 4 → `GET planning/parts` traz as duas linhas (pronta primeiro), A·Corte com `averageCost "2.50"`; quem não tem `stock.data.costs` recebe `averageCost` nulo; o mesmo inventário com `unitCost` sem a permissão → 403.
  - `oldMovementsWithoutStageStayReady`: movimento inserido direto no banco sem `stage` aparece como pronta, entra na capacidade e a separação continua funcionando.
  - `capacityIgnoresPartsStoppedAtOtherStages`: 10 em A·Corte não aumentam a capacidade.
  - `stageRulesAtTheRoute`: `reserve` em A·Corte → 409; `kind: "excess"` → 400.
  - `PortContractTest`: `CatalogLookup.parts` com id desconhecido devolve mapa sem ele.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.PartStockTest` → FAIL.
- [ ] **Step 3:** implemente (o `PlanningController` recebe o `Authorizer` para a regra de visibilidade do custo); atualize `docs/openapi.json` e o retrato `domain-json.txt`.
- [ ] **Step 4:** `PartStockTest`, `ProductionOrderTest`, `ContractTest`, `DomainJsonContractTest`, `TableOwnershipTest`, `QueryChecks` → PASS; o `CommandRacesTest#rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce` continua verde.
- [ ] **Step 5:** commit `Peças 2: movimentos e saldo de peças por etapa, com custo médio`.

### Task 3: Excedente no saldo e no apontamento (domínio da Produção)

**Files:**
- Modify: `erp/production/src/main/kotlin/erp/production/domain/Routing.kt` (`StageCommand`, `RoutingProgress`), `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt` (`StageReport`, `StageProgress`, `StageCard`)
- Create (se `Routing.kt` passar de 250 linhas): `erp/production/src/main/kotlin/erp/production/domain/ExcessRules.kt`
- Test: `erp/production/src/test/kotlin/erp/ExcessRulesTest.kt` (`@Tag("unit")`)

**Interfaces:**
- Consumes: `StageCommand`/`StageReport` como o 2a os deixou (2a-1).
- Produces:
  - `enum class ExcessDestination(override val key: String) : Keyed { NEXT("next"), STOCK("stock") }` em `ProductionApi.kt`.
  - `StageCommand` e `StageReport` ganham `excess: Int = 0`, `excessLost: Int = 0`, `excessTo: ExcessDestination? = null` (a comparação da repetição inclui os três).
  - `StepBalance` ganha `excessAvailable`, `excessDone`, `excessLost`; o excedente que chega à etapa s+1 é o `excessDone` de s com `excessTo == NEXT`. O lote (`available`, `done`, `lost`, `kits`, `finished`, colunas e cartão final) **não muda**.
  - `StageProgress` ganha `excess: Quantity = ZERO` (excedente disponível) e `StageCard` ganha `excess: Quantity = ZERO`; a etapa com só excedente disponível também gera cartão.
  - `RoutingProgress.excessStock(order, command): Boolean` — verdadeiro quando o apontamento manda excedente ao estoque (`excessTo == STOCK`, ou `excess > 0` na última etapa da peça).
  - Regras do `accepts` (mensagens exatas):
    - excedente com lote ainda disponível depois do apontamento → 409 "Aponte o lote da etapa antes do excedente";
    - primeira etapa: `excessLost > 0` → 409 "Não há excedente para perder nesta etapa"; `excess` acima do lote da peça → 409 "Excedente acima do lote da peça ({lote})";
    - demais etapas: `excess + excessLost` acima do excedente disponível → 409 "Excedente acima do disponível nesta etapa ({n})";
    - `excess > 0` fora da última etapa sem `excessTo` → 409 "Escolha se o excedente segue para a próxima etapa ou vai para o estoque"; `excessTo == NEXT` na última etapa → mesma regra recusa com "Na última etapa o excedente vai para o estoque";
    - excedente no roteiro do produto → 409 "O roteiro do produto não aceita excedente";
    - `quantity + lost + excess + excessLost == 0` → 400 "Informe as peças concluídas ou a perda" (a regra de hoje passa a contar o excedente).

- [ ] **Step 1: Testes que falham** em `ExcessRulesTest`:
  - `firstStepAcceptsExcessOnlyAfterTheLot`: lote 100; apontar 100 + 5 excedente → aceito; apontar 50 + 5 → 409; apontar 100 + 101 → 409 "Excedente acima do lote da peça (100)".
  - `excessFollowsWhenAskedAndTheCardShowsIt`: Corte 100 + 5 `NEXT` → Dobra com `available 100` e `excess 5`; cartão da Dobra com `quantity 100`, `excess 5`.
  - `lotIsConsumedBeforeTheExcessAndLossesWork`: Dobra 98 + 2 perdidas + 4 excedente + 1 excedente perdido → aceito; 97 + 0 + 3 → 409 "Aponte o lote da etapa antes do excedente".
  - `excessSentToStockLeavesTheRoute`: Corte 100 + 5 `STOCK` → Dobra sem excedente; `excessStock == true`.
  - `lastStepExcessAlwaysGoesToStock` e `askMustBeAnsweredBeforeTheLastStep`.
  - `excessNeverBecomesKits`: com excedente em todas as etapas, `finished` e as colunas finais são as de hoje (copie o cenário de `RoutingRulesTest.productRouteReceivesTheKitsThePiecesCompleted`).
  - `productRouteRefusesExcess`.
  - `replayComparesTheExcess`: mesma chave com outro `excessTo` → 409 "Chave de apontamento reutilizada com outros dados".
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.ExcessRulesTest` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** `./gradlew :erp:production:test` → PASS (`RoutingRulesTest` e `ProductionRulesTest` sem mudança); mutação ≥ 90%.
- [ ] **Step 5:** commit `Peças 3: o roteiro aceita excedente e pergunta se ele segue`.

### Task 4: Excedente gravado, custo da entrada e entrada no estoque de peças

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V9__stage_report_excess.sql` — em `production_stage_report`: `excess int not null default 0 check (excess >= 0)`, `excess_lost int not null default 0 check (excess_lost >= 0)`, `excess_to varchar(10) null`; troca `stage_report_amount` por `check (quantity > 0 or lost > 0 or excess > 0 or excess_lost > 0)`; recria a visão `stage_report_author` (`V2`) para levar as colunas novas.
- Create: `erp/production/src/main/kotlin/erp/production/domain/ExcessCost.kt`, `erp/planning/src/main/kotlin/erp/planning/application/PartStockService.kt`
- Modify: `erp/production/src/main/kotlin/erp/production/adapters/web/ProductionControllers.kt` (`ReportInput` ganha `excess`, `excessLost`, `excessTo`), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStageReports.kt`, `erp/production/src/main/kotlin/erp/production/application/ExecutionService.kt`, o serviço de estorno de apontamento do 2a (2a-3), `erp/production-api/.../ProductionApi.kt`, `erp/costs-api/src/main/kotlin/erp/costs/api/*.kt` + `erp/costs/src/main/kotlin/erp/costs/application/CostServices.kt`, `erp/production/build.gradle.kts` (`implementation(project(":erp:costs-api"))`), `erp/planning/build.gradle.kts` se precisar, `docs/openapi.json`, `domain-json.txt`
- Test: `erp/production/src/test/kotlin/erp/ExcessCostTest.kt` (`@Tag("unit")`), `erp/app/src/test/kotlin/erp/PartStockTest.kt`, `erp/app/src/test/kotlin/erp/CommandRacesTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: Tarefas 1 a 3; 2a-1 (R$ por consumo), 2a-3 (estorno).
- Produces:
  - `fun interface StageRateLookup { fun rates(plant: PlantId): Map<String, Money> }` na `costs-api`, implementada por `CostingService` com o `StageRateRepository` atual.
  - `object ExcessCost { fun unitCost(order: ProductionOrder, reports: List<StageReport>, pieceIndex: Int, stepIndex: Int, rates: Map<String, Money>): UnitCost? }` — fórmula da Decisão 4; nulo quando nada tem valor.
  - Na `production-api`: `data class StockedParts(val request: UUID, val orderId: UUID, val partId: UUID, val stage: String?, val quantity: Int, val unitCost: UnitCost?)` e
    ```kotlin
    /** Estoque de peças do Planejamento. Roda na transação de quem chama, depois do bloqueio da OS. */
    interface PartStockEntries {
        fun stock(plant: PlantId, parts: StockedParts, actor: Actor)
        fun unstock(plant: PlantId, request: UUID, actor: Actor)
        fun giveBack(plant: PlantId, parts: List<StockedParts>, actor: Actor)
        fun offer(plant: PlantId, order: UUID, actor: Actor)
    }
    ```
    Nesta tarefa, `PartStockService` (Planejamento) implementa `stock` (movimento `EXCESS` com `id = request`, `stage` = nome da etapa, ou `null` na última etapa da peça, `orderId`, custo; trava a peça; publica `PartMoved(plant, partId, stage)`) e `unstock` (estorno do `EXCESS` de chave `request`; o livre de peça·etapa precisa cobrir, senão 409 "O excedente deste apontamento já saiu do estoque"). `giveBack` e `offer` são implementados nas Tarefas 5 e 6; aqui a interface já os declara e o `PartStockService` os implementa como `error("Tarefa 5")`/`error("Tarefa 6")` só até lá (nenhum caminho os chama antes).
  - `ExecutionService.report`: depois de gravar o apontamento, se `RoutingProgress.excessStock(order, command)`, chama `partStock.stock(...)` com `ExcessCost.unitCost` lido dos apontamentos já com o novo. O estorno do 2a chama `partStock.unstock` quando o apontamento estornado tinha excedente ao estoque.
  - `ProductionOrder.partOf` resolve a peça; OS antiga sem `partId` usa a ficha (como hoje).

- [ ] **Step 1: Testes que falham**:
  - `ExcessCostTest.sumsMaterialAndTimePerStepOverEveryConcludedPiece`: Corte com 105 concluídas (100 + 5), material R$ 210,00 e TIME 2 min/kit, `perKit` 1, R$ 60,00/h → 2,00 + 2,00 = 4,00 por peça; Dobra com 100 concluídas, sem material, TIME 1, R$ 30,00/h → + 0,50; custo em Dobra = 4,50.
  - `ExcessCostTest.stepWithoutRateCountsOnlyMaterial` e `nothingValuedIsNull`.
  - `PartStockTest.excessSentToStockEntersAtTheOrderAverageCost`: lote 100, Corte 100 + 5 `STOCK` → `GET planning/parts` traz A·Corte físico 5 com o custo da fórmula; histórico com `kind "excess"` e a OS.
  - `PartStockTest.excessAtTheLastStepEntersAsReadyOnce`: excedente concluído na última etapa → A pronta sobe 5 **uma vez** (o `completedParts` continua só com o lote); a capacidade de montagem conta as 5.
  - `PartStockTest.reversingAReportUndoesItsStockEntry`: estorno (2a) do apontamento devolve o excedente e tira 5 de A·Corte; se as 5 já foram para inventário de perda, o estorno → 409 "O excedente deste apontamento já saiu do estoque".
  - `PartStockTest.reportReplayDoesNotEnterTwice`.
  - `CommandRacesTest.rivalExcessReportsEnterTheStockOnce` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")`: a mesma chave em duas threads → um movimento `excess`.
  - `PortContractTest`: `StageRateLookup.rates` de fábrica sem taxa → vazio.
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.ExcessCostTest` e `./gradlew :erp:app:test --tests erp.PartStockTest` → FAIL.
- [ ] **Step 3:** implemente; atualize `openapi.json`, `domain-json.txt` e `npm run api:types`.
- [ ] **Step 4:** → PASS; `ModuleGraphTest` (D5: `production` importa `costs-api` e declara), `FactDiscipline`, `QueryChecks` verdes.
- [ ] **Step 5:** commit `Peças 4: o excedente enviado ao estoque entra com o custo da OS`.

### Task 5: Peças do estoque na OS: corta menos, reserva menos e devolve no encerramento

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V10__production_order_stock_parts.sql` — `production_order.stock_parts longtext character set utf8mb4 collate utf8mb4_bin null check (json_valid(stock_parts))` (como `product_steps` no `V6`).
- Create: `erp/production/src/main/kotlin/erp/production/domain/StockParts.kt`
- Modify: `erp/production/src/main/kotlin/erp/production/domain/Routing.kt` (`balances`), `erp/production/src/main/kotlin/erp/production/domain/ProductionOrder.kt` (`stockParts`, `completedParts`), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcOrders.kt`, `erp/production/src/main/kotlin/erp/production/application/Ports.kt` (`OrderRepository.addStockPart`), `erp/production/src/main/kotlin/erp/production/application/OrderService.kt`, `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt` (`close` do 2a-4), `erp/production-api/.../ProductionApi.kt`, `erp/planning/src/main/kotlin/erp/planning/application/PartStockService.kt` (`giveBack`)
- Test: `erp/production/src/test/kotlin/erp/StockPartsRulesTest.kt` (`@Tag("unit")`), `erp/app/src/test/kotlin/erp/PartStockTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: `StockNeed` (Tarefa 1), `PartStockEntries` (Tarefa 4), 2a-2 (`StockReservations.reduce`), 2a-4.
- Produces:
  - `data class StockPart(val movementId: UUID, val pieceIndex: Int, val stepIndex: Int, val quantity: Int, val unitCost: UnitCost?)` na `production-api`; `ProductionOrder.stockParts: List<StockPart> = emptyList()` lido com a OS (nenhuma consulta a mais no quadro).
  - Em `RoutingProgress.balances`: lote da primeira etapa da peça = `quantity × perKit − Σ stockParts da peça`; a etapa `k` recebe + `stockParts` em `k`; com `k == steps.size` soma ao concluído da última etapa (conta nos kits e no `completedParts`). `StageProgress` ganha `fromStock: Quantity = ZERO`.
  - `object StockParts`:
    - `fun need(order: ProductionOrder, reports: List<StageReport>, pieceIndex: Int): Int` — disponível do lote na primeira etapa (Decisão 2);
    - `fun target(route: List<RouteStep>, stage: String?): Int?` — `stage == null` → `route.size`; senão índice da etapa com esse nome + 1; sem a etapa → nulo;
    - `fun materialsToRelease(order: ProductionOrder, part: StockPart): List<ReservationLine>` — Decisão 8, precisão de `fitsMaterialLedger()`;
    - `fun leftovers(order: ProductionOrder, reports: List<StageReport>): List<Pair<StockPart, Int>>` — Decisão 7 (nada para `k == steps.size`).
  - `ProductionOrders` ganha (implementados em `OrderService`, que **não** injeta `PartStockEntries`, para não fechar ciclo de beans):
    - `fun stockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed>` — OS liberadas e abertas, de montagem ou intermediário, com `partId` gravado, cuja rota da peça tem a etapa; necessidade > 0; ordem `releasedAt`, `number`. Uma leitura das OS e uma dos apontamentos (`forOpenOrders`).
    - `fun receiveStockPart(plant: PlantId, order: UUID, part: StockPart)` — `@Transactional(propagation = MANDATORY)`, OS já travada; grava em `stock_parts` e chama `reservations.reduce(plant, order, StockParts.materialsToRelease(...))`.
  - `OrderLifecycle.close`: depois da conferência do 2a, `partStock.giveBack(plant, leftovers como StockedParts(stage = nome da etapa k−1 na rota da OS, unitCost = da reserva), actor)`. `PartStockService.giveBack` grava `GIVE_BACK` e publica `PartMoved`.

- [ ] **Step 1: Testes que falham**:
  - `StockPartsRulesTest.stockPartsCutLessAndJoinTheNextStep`: lote 100, 5 de A·Corte em `k = 1` → Corte com 95 disponíveis, Dobra com 5 disponíveis e `fromStock 5`; depois de Corte 95 → Dobra 100.
  - `StockPartsRulesTest.readyStockCountsAsCompletedAndInKits`: 5 prontas em `k = steps.size` → `finished` e `completedParts` contam as 5.
  - `StockPartsRulesTest.needIsTheLotNotYetStarted`: Corte 60 apontado → `need == 40` para A·Dobra; peças em processo não contam.
  - `StockPartsRulesTest.targetFollowsTheDestinationRoute`: rota sem "Dobra" → nulo; "Dobra" última → `steps.size`.
  - `StockPartsRulesTest.materialReleaseIsProportional`: tinta 0,2 por kit na Pintura (antes de `k`), `perKit` 2, 5 peças → 0,5; material da lista do produto fica.
  - `StockPartsRulesTest.closingReturnsWhatIsStillWaiting`: 5 em Dobra, Dobra apontou 98 de 100 → devolve 2.
  - `PartStockTest.closingAnOrderGivesBackUnusedStockParts`: a reserva automática (Tarefa 6) ainda não existe, então o teste põe 5 de A·Corte na OS chamando `ProductionOrders.receiveStockPart` numa transação, aponta Dobra 98 de 100, encerra e confere A·Corte livre 2 com `kind "giveBack"`.
  - `PortContractTest`: `stockNeeds` sem OS → vazio; `receiveStockPart` sem transação → erro de propagação.
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.StockPartsRulesTest` → FAIL.
- [ ] **Step 3:** implemente; `stock_parts` no `JdbcOrders` como `product_steps`.
- [ ] **Step 4:** `./gradlew :erp:production:test` e `./gradlew :erp:app:test --tests erp.PartStockTest` → PASS; mutação ≥ 90%.
- [ ] **Step 5:** commit `Peças 5: a OS recebe peças do estoque, corta e reserva menos e devolve o que sobrou`.

### Task 6: Reserva automática na entrada e na liberação

**Files:**
- Create: `erp/planning/src/main/kotlin/erp/planning/application/AutoReservation.kt`
- Modify: `erp/planning/src/main/kotlin/erp/planning/application/PartStockService.kt` (`offer`), `erp/planning/src/main/kotlin/erp/planning/application/PartMoveService.kt` (publica `PartMoved` com `stage`), `erp/planning-api/src/main/kotlin/erp/planning/api/PlanningApi.kt`, `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt` (`release`)
- Test: `erp/app/src/test/kotlin/erp/PartStockTest.kt`, `erp/app/src/test/kotlin/erp/CommandRacesTest.kt`

**Interfaces:**
- Consumes: `allocate`, `offerable` (Tarefa 1), `PartPlanning.stock` (Tarefa 2), `stockNeeds`, `receiveStockPart`, `StockParts.target` (Tarefa 5).
- Produces:
  - `data class StockPartsAllocated(override val plant: PlantId, val orderId: UUID, val partId: UUID) : PlantEvent` na `planning-api`.
  - `AutoReservation.offer(plant: PlantId, part: UUID, stage: String?)` — `@TransactionalEventListener(phase = AFTER_COMMIT)` sobre todo `PartMoved` (sem saldo livre, não faz nada; `ALLOCATE` publica `StockPartsAllocated`, não `PartMoved`, e por isso não realimenta a oferta), com `@Transactional(propagation = REQUIRES_NEW, isolation = READ_COMMITTED)`. Ordem: lê `stockNeeds`; trava cada OS (`ProductionOrders.lock`) na ordem `releasedAt`, `number`; trava a peça (`AssemblyStock.lockParts`); relê necessidades e saldo; `allocate(offerable(...), needs)`; para cada parte: movimento `ALLOCATE` (custo = médio atual, `orderId`, ator `Actor("erp", "reserva-automatica")` — nome em constante), `receiveStockPart` (com `stepIndex = target`) e `StockPartsAllocated`. Nunca recusa: sem saldo ou sem necessidade, não faz nada.
  - `PartStockService.offer(plant, order, actor)` — na liberação (`OrderLifecycle.release` chama depois de reservar os materiais, com a OS travada): para cada peça da OS com `partId`, etapas candidatas da mais adiantada (pronta) para a primeira; trava as peças; aloca até a necessidade.
  - `KDoc` em `AutoReservation` explicando por que roda depois do commit (lock OS → peça) e o teto: se o processo cair entre o commit e a oferta, a peça fica livre até a próxima entrada ou liberação (`ponytail:` no comentário).

- [ ] **Step 1: Testes que falham** em `PartStockTest`:
  - `entryIsReservedForTheOldestReleasedOrderThatStillNeedsIt`: OS-1 (liberada antes, Corte sem apontar) e OS-2; OS-3 manda 5 A·Corte ao estoque → OS-1 recebe 5 em Dobra ("do estoque"), Corte da OS-1 fica com lote − 5, reserva de material da OS-1 cai na proporção; A·Corte livre 0; histórico com `allocate` da OS-1.
  - `leftoverAfterTheOldestGoesToTheNextAndTheRestStaysFree`.
  - `orderWhoseRouteLacksTheStageIsSkipped` e `orderThatAlreadyCutEverythingIsSkipped`.
  - `releaseTakesFreeStockMostAdvancedFirst`: 3 A pronta (inventário) e 4 A·Corte → OS liberada recebe 3 prontas e 4 em Dobra.
  - `releaseNeverTakesPartsAnotherOrderCompleted`: OS-1 concluiu 10 A na última etapa (pronta 10, sem movimento) → liberar OS-2 não reserva nada.
  - `closingReoffersReturnedParts`: OS-1 encerrada devolve 2 de A·Corte → OS-2 aberta recebe as 2.
  - `CommandRacesTest.stockEntriesAndAReleaseAllocateEachPartOnce` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}", "PUT /api/units/{plant}/production-orders/{id}/release", "PUT /api/units/{plant}/planning/movements/{key}")`: duas OS mandam 5 A·Corte cada ao estoque, um inventário de 3 e a liberação de uma OS que precisa de 8, em threads; no fim, Σ `allocate` = 8, livre de A·Corte = 5, nenhum saldo negativo.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.PartStockTest` → FAIL.
- [ ] **Step 3:** implemente; o `PlantChangeRelay` do Painel acorda com `StockPartsAllocated` (confira se ele ouve todo `PlantEvent`; se não, inclua).
- [ ] **Step 4:** `PartStockTest`, `CommandRacesTest`, `FactDiscipline` → PASS; `./scripts/verify.ps1 -Stage Integration` → PASS.
- [ ] **Step 5:** commit `Peças 6: a peça que entra no estoque é reservada para a OS liberada há mais tempo`.

### Task 7: Telas do saldo de peças no Planejamento e aba Peças no Estoque

**Files:**
- Modify: `frontend/packages/shared/src/api/schema.d.ts` (`npm run api:types`), `frontend/packages/planning/src/api.ts` (`planningPaths.parts = "planning/parts"`), `frontend/packages/planning/src/domain/pieceMovements.ts`, `frontend/packages/planning/src/domain/assembly.ts` (`Part.steps`), `frontend/packages/planning/src/components/PieceMovements.tsx`, `frontend/packages/planning/src/components/PlanningPage.tsx`, `frontend/packages/planning/src/index.ts` (exporta `PartStock`), `frontend/packages/stock/package.json` e `tsconfig.json` (`@erp/planning`), `frontend/packages/stock/src/domain/movements.ts` e `categories.ts` (categoria `parts`, rótulo "Peças"), `frontend/packages/stock/src/components/StockPage.tsx`
- Create: `frontend/packages/planning/src/domain/partStock.ts`, `frontend/packages/planning/src/components/PartStock.tsx`
- Test: `frontend/tests/domain-operations.test.ts`, `frontend/tests/industrial.test.tsx`, `frontend/tests/stock.test.tsx`, `frontend/tests/package-graph.test.ts`

**Interfaces:**
- Consumes: `GET planning/parts` e o `PieceMove` com `stage`/`unitCost` (Tarefa 2).
- Produces:
  - `type PartStockRow = components["schemas"]["PartStockRow"]`; `stageLabel(stage: string | null): string` → `"pronta"` ou o nome; `partStageLabel(row) = name + " · " + stageLabel(stage)`.
  - `moveLabels` ganha `gain: "Ajuste para mais"`, `excess: "Excedente da OS"`, `allocate: "Reserva automática para OS"`, `giveBack: "Devolução da OS"`; `manualMoves` exclui os três de sistema; `canReverse` só para movimento manual; `movesAt(stage)`: em etapa ≠ pronta só Inventário inicial, Ajuste para mais e Perda confirmada.
  - `PieceMovementForm`: campo **Etapa** (opções "Pronta" + `part.steps`), **Custo unitário (R$)** só no inventário inicial e só com `stock.data.costs`.
  - `PartStock({ shortcut?: boolean })`: tabela Peça · Etapa / Físico / Reservado / Livre / Custo médio (coluna só quando o servidor manda custo; "sem custo" quando nulo para quem vê custos), e, com `shortcut`, o botão **Movimentar peças** que navega ao Planejamento (`routes` do shared).
  - Aba **Peças** no Estoque só com `planning.open`; mostra `<PartStock shortcut />`.

- [ ] **Step 1: Testes que falham**:
  - `domain-operations.test.ts`: "rótulo da peça mostra a etapa ou pronta"; "em etapa que não é pronta só há inventário, ajuste e perda"; "movimentos de sistema não são estornados pela tela".
  - `industrial.test.tsx`: "planejamento mostra o saldo por peça e etapa com custo médio"; "inventário inicial por etapa envia etapa e custo"; "quem não vê custos não vê a coluna Custo médio nem o campo de custo".
  - `stock.test.tsx`: "aba Peças mostra o saldo por etapa e leva aos movimentos"; "sem planning.open a aba Peças não aparece".
- [ ] **Step 2:** `npx vitest run tests/domain-operations.test.ts tests/industrial.test.tsx tests/stock.test.tsx` em `frontend/` → FAIL.
- [ ] **Step 3:** implemente; cada componente até 200 linhas.
- [ ] **Step 4:** → PASS; `tests/package-graph.test.ts` verde; `npm run lint` sem issue nova.
- [ ] **Step 5:** commit `Peças 7: saldo de peças por etapa no Planejamento e aba Peças no Estoque`.

### Task 8: Excedente e peças do estoque no kanban e na OS

**Files:**
- Modify: `frontend/packages/production/src/domain/execution.ts` (`StepProgress.excess`, `StepProgress.fromStock`, `ReportData.excess`, `excessLost`, `excessTo`), `frontend/packages/production/src/domain/kanban.ts`, `frontend/packages/production/src/components/Board.tsx`, `frontend/packages/production/src/components/ReportForm.tsx`, `frontend/packages/production/src/components/StageWork.tsx` (histórico mostra "+ N excedente · segue/estoque"), a aba Consumo do 2a (2a-5)
- Create: `frontend/packages/production/src/domain/excess.ts`, `frontend/packages/production/src/components/ExcessChoice.tsx`
- Test: `frontend/tests/domain-production.test.ts`, `frontend/tests/kanban.test.tsx`, `frontend/tests/production.test.tsx`

**Interfaces:**
- Consumes: `StageProgress.excess`, `StageProgress.fromStock`, `StageCard.excess`, `ExcessDestination`, `StockPart` (Tarefas 3 e 5).
- Produces:
  - `splitReport(step: StepProgress, first: boolean, quantity: number, lost: number): { quantity: number; lost: number; excess: number; excessLost: number } | string` — lote primeiro (Decisão 1); devolve a mensagem de erro em português quando não cabe (mesmos textos do servidor).
  - `cardAmount(card)`: `"100"` ou `"100 + 5 excedente"`; `fromStockNote(step)`: `"5 do estoque"` ou vazio.
  - `ReportForm`: na primeira etapa o máximo deixa de ser o saldo (aceita o excedente até o lote); com `excess > 0` fora da última etapa, `ExcessChoice` pergunta "O excedente de N peças segue para a próxima etapa ou vai para o estoque?" com **Segue para {próxima etapa}** e **Vai para o estoque**; sem escolha, não envia. Na última etapa, aviso "O excedente de N peças vai para o estoque como peça pronta."
  - Aba Consumo: linha "Peças do estoque" (quantidade e, com custos, R$ = Σ `quantity × unitCost`, duas casas).

- [ ] **Step 1: Testes que falham**:
  - `domain-production.test.ts`: "aponta o lote antes do excedente"; "na primeira etapa o que passa do lote é excedente até o lote"; "cartão mostra 100 + 5 excedente"; "peças do estoque aparecem como do estoque".
  - `kanban.test.tsx`: "apontar excedente fora da última etapa pergunta se segue ou vai para o estoque e envia a escolha"; "na última etapa o excedente vai para o estoque sem perguntar"; "o cartão da etapa seguinte mostra 5 do estoque".
  - `production.test.tsx`: "a aba Consumo mostra as peças do estoque e o R$ só para quem vê custos".
- [ ] **Step 2:** `npx vitest run tests/domain-production.test.ts tests/kanban.test.tsx tests/production.test.tsx` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** → PASS; `./scripts/verify.ps1 -Stage Fast` → PASS.
- [ ] **Step 5:** commit `Peças 8: o kanban aponta excedente e mostra as peças do estoque`.

### Task 9: Jornada, comportamento, glossário e verificação final

**Files:**
- Modify: `frontend/e2e/production.spec.ts` (jornada: OS-1 liberada; OS-2 corta 100 + 5, escolhe "Vai para o estoque"; OS-1 mostra "5 do estoque" na etapa seguinte e Corte com 95; Planejamento mostra "Peça · Corte" zerada e o histórico `Reserva automática para OS`), `frontend/e2e/stock.spec.ts` (aba Peças e inventário inicial por etapa com custo), `docs/comportamento/planejamento.md` (rota `GET planning/parts`, campos `stage`/`unitCost`, tipos novos, regras e mensagens das Tarefas 1, 2, 4 e 6, fato `StockPartsAllocated`, colunas de `piece_movement`, integração com `PartStockEntries` e `StageRateLookup`), `docs/comportamento/producao.md` e `docs/comportamento/telas-producao.md` (excedente, pergunta, "do estoque", mensagens da Tarefa 3, devolução no encerramento), `docs/comportamento/estoque.md` (aba Peças), `docs/comportamento/custos.md` (`StageRateLookup`), `docs/glossario.md` (Excedente, Estoque de peças, Etapa em que a peça parou, Peça do estoque, Reserva automática de peças), retratos (`SystemPortraitTest`, `HttpPortraitTest`, `frontend/e2e/portrait.spec.ts`), `graphify-out/` (`graphify update .`).

- [ ] **Step 1:** escreva os passos novos das jornadas e rode `./scripts/verify.ps1 -Stage E2E` pelo painel de Terminal → FAIL nos passos novos.
- [ ] **Step 2:** ajuste o que faltar até PASS.
- [ ] **Step 3:** documente telas, rotas, regras e fatos; `python scripts/behavior_map.py` e `python scripts/inventory.py` → PASS (cada rota com prova; os comandos com `@Races`).
- [ ] **Step 4:** `./scripts/verify.ps1` completo → PASS; `./gradlew pitest -PmutationThreshold=90` e `npm run mutation` (um de cada vez) ≥ 90%.
- [ ] **Step 5:** commit `Peças 9: jornadas, comportamento e glossário do estoque de peças`.
