# Estoque de peças e excedente (item 2b) — plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a primeira etapa da peça aceita excedente, cada etapa pergunta se ele segue ou vai para o estoque, o saldo de peças (no Estoque, desde o ADR 0014) ganha a etapa em que a peça parou e o custo médio, e a peça do estoque é reservada sozinha para a OS liberada há mais tempo, que corta e reserva menos.

**Architecture:** forma A′ do spec ("ampliar o saldo de peças existente, não criar outro"), aplicada onde o saldo mora hoje: `erp/stock` (ADR 0014). O saldo de peças (`piece_movement` + `CompletedParts` − separações) ganha a dimensão `stage` (nome da etapa; `null` = "pronta", o saldo de hoje) e o custo médio móvel gravado em cada movimento. A capacidade e a separação do Planejamento continuam lendo só "pronta" por `PartStock.balances`. Na Produção, o apontamento ganha uma trilha paralela de excedente (`excess`, `excessLost`, `excessTo`) que nunca entra no lote, nos kits nem no `CompletedParts`; a OS ganha `stockParts` (peças recebidas do estoque), que reduzem o lote da primeira etapa e entram na etapa seguinte. A Produção chama o Estoque pelo serviço `PartStockEntries` (na `stock-api`, como `StockReservations`); o Estoque chama a Produção pela SPI `PartDemand` (na `stock-api`, implementada pela Produção, como `WaitingOrders` e `CompletedParts`; ADR 0002). A reserva automática de uma entrada roda depois do commit, numa transação própria; toda ação trava **OS → peças → materiais**. A decisão fica registrada no ADR 0017, que amplia o 0014.

**Tech Stack:** Kotlin + Spring Boot + Jackson 3 (`tools.jackson`), MariaDB/Flyway, React + TypeScript (pacotes npm por contexto), JUnit 5, Vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-08-estoque-de-pecas-design.md` (vinculante; onde diz "Planejamento" para o saldo de peças, leia "o saldo de peças existente", hoje no Estoque). **Pre-flight:** `.superpowers/sdd/2026-12-08-estoque-de-pecas/preflight.md` (38 conflitos; os rulings estão incorporados abaixo). **Ledger:** `.superpowers/sdd/2026-12-08-estoque-de-pecas/progress.md`.

## O que o 2a deixou (nesta branch, `568e884a..199f6ae1`, Economia 1..11)

O 2a e o 2b saem em **PRs separados** (decisão do usuário, 09/12): o 2a entra primeiro na master; o 2b mora na branch `feature/estoque-de-pecas-2b` (worktree `estoque-de-pecas-2b`), criada a partir da cabeça do 2a (`c4a1b687`), e é rebaseado sobre a master depois que o 2a entrar. Os nomes abaixo são os do 2a nessa cabeça.

- **Apontamento com consumo real e custo gravado.** `StageCommand(pieceIndex, stepIndex, quantity, consumption: List<Consumption>, lost, adjustment)` (`erp/production/.../domain/Routing.kt`). `ExecutionService.report` monta `ReportMaterial(materialId, planned, actual, unitCost)` por material com `ReportMaterials.of` e o custo de `MaterialCosts.average` (`production-api`, implementado em Custos), baixa com `StockReservations.consume(... ReportMaterials.debit(order, materials) ...)` e grava em `production_report_material` (V15, preenchida na V16) por `StageReports.insert`. Lido por `StageReports.materials(plant, order): Map<UUID, List<ReportMaterial>>`. O previsto é `MaterialUse.planned`; o material omitido na lista vale o previsto.
- **Estoque de material negativo.** `StockReservations.consume` tira da reserva da OS, depois do livre, e o que passar deixa o saldo negativo com `StockWentNegative` e `StockAlert` (V13, V14). `restore` devolve por apontamento. Não existe operação que reduza a reserva de uma OS: `StockReservations` tem só `reserve`, `consume`, `restore`, `releaseRemaining` e `reserved`.
- **Estorno de apontamento.** `ReportReversals.reverse` (rota `PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}`, `orders.correct`), com `ReversalGuard.accepts` e `RoutingProgress.acceptsReversal` ("As peças deste apontamento já seguiram no roteiro"). As peças concluídas na última etapa são conferidas pela SPI `PartReversals` (`production-api`), implementada por `PartReversalCheck` no Planejamento (`SeparationServices.kt`) com `AssemblyRules.requireReversible`. Travas: OS → peças → materiais. V17: `production_report_reversal`, visão `stage_report_author` com `reversed` no fim, `production_shift_event` com a linha negativa.
- **Encerramento com conferência.** `OrderLifecycle.close(plant, id, actor, reason, totalCost, reading, losses)` confere só a perda por material (`ClosureMaterials`, V18 `production_closure_material`), baixa com `writeOff`, devolve a sobra com `releaseRemaining` e fecha as separações (`assembly.close`).
- **Economia da OS.** `Economy.of(...)` → `ConsumptionSummary(saving, excess, net, materials)`, servido por `OrderConsumption.summary` (`GET .../production-orders/{id}/consumption`, R$ só com `orders.data.costs`), tela `frontend/packages/production/src/components/OrderConsumption.tsx`.
- **Previsto exato.** `GET .../production-orders/{id}/planned-materials?pieceIndex&stepIndex&quantity&lost` (`PlannedMaterialsController` → `ProductionVisibility.planned` → `ExecutionService.planned`); `StageProgress.planned` = `PlannedMaterials.plan(order, reports, pieceIndex, stepIndex, step.available)`; a tela usa `useExactPlanned.ts`.
- **Duas casas (ADR 0016).** `Limits.TYPED_SCALE`, `DecimalText.parse`, `TYPED_DECIMALS_REFUSAL` ("Informe no máximo 2 casas decimais"); dinheiro digitado por `decimalText` + `moneyText(text, Caps.UNIT_PRICE) { ... }`, como `MaterialPrice.INVALID` em Compras.
- **Migrações:** a maior é `V18__production_closure_materials.sql`. O 2b usa **V19, V20 e V21**, nesta ordem.
- **Limites medidos (ncloc do `ModuleGraphTest`):** `production-api` **249/250**, `stock-api` 183, `planning-api` 15, `costs-api` 27; `ProductionControllers.kt` 242, `ProductionStockServices.kt` 245, `JdbcStageReports.kt` 195, `Routing.kt` 180, `Parts.kt` (Estoque) 177. `OrderRepository` tem 14 funções e `OrderService` 15 (limite do detekt: 15).
- **Pendências do ledger do 2a** (inventário da Economia 11, `PortContractTest#partsAreEmptyForANewPlant`, `lint-rules.test.ts` lento) fecham no PR do 2a, não aqui; depois do rebase do 2b sobre a master, confira que continuam resolvidas.

## Global Constraints

- Siga `AGENTS.md` e `docs/como-criar-feature.md`. Teste primeiro; regra de negócio no domínio com `@Tag("unit")`; serviço só carrega, chama a regra e grava.
- Nunca `!!` no Kotlin nem `!` de não nulo no TypeScript; `checkNotNull` com mensagem; JDBC que sempre devolve usa `one(...)`.
- Teste de aceite sem `@Autowired` em parâmetro de método.
- Arquivo Kotlin de produção até 250 ncloc; módulo `-api` até 250 ncloc no total (ADR 0013, `ModuleGraphTest.contractsAndFilesStaySmall`); componente React até 200 linhas; detekt: `TooManyFunctions` 15, `LongParameterList` 7. Cada tarefa que mexe num `-api` diz a contagem esperada depois dela; passou do previsto, pare e reporte.
- Lock: **OS → peças → materiais**, sempre. Várias OS em ordem de `releasedAt`, depois `number`; peças por `AssemblyStock.lockParts` (ordenadas); materiais por `MaterialAccounts.lockForReservation`.
- Limites com nome; números do SQL com nome (`sqlNumbersHaveNames`); leitura de `piece_movement` sempre com `plant_id` e `part_id` na chave (`QueryChecks`); nada de leitura em laço (`noQueryInALoop`): lotes por `IN_CHUNK`.
- Dinheiro: o que é digitado ou mostrado é `Money` com duas casas (ADR 0008, ADR 0016); custo unitário interno é `UnitCost` (`Limits.UNIT_COST_SCALE` = 12); no `-api`, quantidade é `Quantity` ou `Int`, custo é `UnitCost`/`Money`, nunca `BigDecimal`. O único decimal digitado novo é o custo unitário do inventário inicial da peça: duas casas.
- Etapa da peça no estoque: `stage: String?`, o **nome** da etapa no roteiro (até `Limits.STEP_NAME` = 80); `null` = "pronta". A peça é o `partId` do cadastro; OS antiga sem `partId` resolve pela ficha (`ProductionOrder.partOf`) e não recebe reserva automática.
- Comando novo ou mudado tem teste `@Tag("concurrency")` com `@Races` em `erp/app/src/test/kotlin/erp/CommandRacesTest.kt` (`scripts/inventory.py`, `RaceRoutes`).
- Ao mudar JSON do domínio: apague `erp/app/src/test/resources/contract/domain-json.txt` e rode `DomainJsonContractTest`; ao mudar rota/esquema: `docs/openapi.json` (o `ContractTest` aponta) e `npm run api:types` em `frontend/`. Porta nova ou método novo de porta: caso em `PortContractTest`. Coluna nova: `TableOwnershipTest` (dono continua o mesmo). Migração: ADR 0011 (M3 nome com contexto, M6 esquema e dado separados, M8 `ix_`/`ck_`).
- Texto de tela em português; código em inglês.
- Verificação por estágio, um de cada vez: `./scripts/verify.ps1 -Stage Fast`, depois `Integration`, depois `E2E` (E2E pelo painel de Terminal, esperando o arquivo `.done`).

## Decisões deste plano (lacunas do spec e opções que o pre-flight deixou abertas)

1. **Excedente é trilha paralela.** O apontamento grava `quantity`/`lost` (lote, como hoje) e `excess`/`excessLost`/`excessTo`. Em cada apontamento o lote é consumido antes: só há excedente quando `quantity + lost` esgota o lote disponível da etapa. Na primeira etapa, `excessLost = 0` e `excess` ≤ lote da peça (trava contra erro de digitação). No roteiro do produto não há excedente.
2. **Cortar excedente baixa material.** O excedente é peça de verdade: os insumos por peça e o material da etapa (D2) contam `excess + excessLost` no previsto (`MaterialUse.planned`, `automatic`, a rota do previsto exato e `StageProgress.planned`). A **placa do corte** conta lote + excedente pelo corte inteiro (revisão do terceiro dia, Q2-03: antes contava só o lote, e o excedente "saía da sobra" que não existia; agora o que cabe na sobra do último corte não pede placa, o resto pede o corte seguinte). O item direto (caixa) não muda: o excedente nunca vira kit. Por quê: o custo da entrada (spec) é "material baixado ÷ peças concluídas, contando o excedente"; sem o material do excedente no previsto, a tinta dele apareceria como excesso falso na Economia do 2a. A baixa além da reserva deixa o material negativo com alerta, como no 2a; o apontamento não é recusado.
3. **Necessidade da OS = lote ainda não iniciado** (disponível do lote na primeira etapa da peça). Peças já em processo não são trocadas, para a OS não sobrar peça.
4. **"Pronta" só oferece estoque de movimento, e a reserva de pronta não mexe no físico.** Oferecível(P, pronta) = mín(livre de pronta, Σ físico dos movimentos de pronta − Σ reservado automaticamente de pronta); as peças que outra OS concluiu no lote nunca são tomadas. O `ALLOCATE` de pronta grava a quantidade com efeito físico 0: a peça continua no saldo pronto (é peça pronta, que a separação já usa), só sai do oferecível. A OS destino conta essas peças nos kits dela (`RoutingProgress`), **não** no `CompletedParts`. Por quê: o pre-flight (#25) pedia somar `stockParts` no `CompletedParts`, o que exige ler as OS sem apontamento a cada consulta do saldo; assim o saldo fica igual sem leitura nova.
5. **Custo da entrada** = Σ por etapa s ≤ E de (R$ de material de s + minutos por peça × concluídas(s) × R$/hora(s) ÷ 60) ÷ concluídas(s), com concluídas = lote + excedente concluídos (vivos). R$ de material de s = Σ `actual × unitCost` das linhas de `production_report_material` dos apontamentos vivos de (peça, s), mais as do apontamento novo; linha sem `unitCost` fica fora (como na `Economy`). Minutos = `RouteStep.minutes()` ÷ `perKit`; etapa sem R$/hora conta só o material; nada valorado → nulo ("sem custo").
6. **Custo médio** de peça·etapa = médio móvel das entradas valoradas (inventário com custo, excedente, devolução da OS); as concluídas do lote não entram. Inventário inicial aceita custo opcional; "ajuste para mais" entra pelo médio atual; perda e reserva automática saem pelo médio atual; estorno tira o valor da origem.
7. **Gatilhos.** (a) Entrada que aumenta o livre (inventário, ajuste para mais, excedente, devolução): `PartMoved` → `PartAutoReservation`, depois do commit, `REQUIRES_NEW`. (b) Liberação: dentro da liberação, só para a OS liberada, da etapa mais adiantada (pronta) para a primeira, **antes** de reservar materiais, que já saem líquidos. (c) Encerramento: devolve e, depois do commit, reoferece pela regra (a). OS antiga sem `partId` não recebe.
8. **Desfazer no encerramento:** devolve mín(recebidas do estoque em k, disponível em k) como "peça · etapa k−1 da rota da OS", pelo custo da reserva, logo depois de `order.close(...)` devolver verdadeiro e **antes** de `writeOff`/`releaseRemaining`. Recebidas em `k == steps.size` (pronta) não voltam (já estão no saldo pronto, Decisão 4). Não há cancelamento de OS liberada no sistema.
9. **Redução de material.** Ao receber n peças em k, a OS libera Σ das etapas s < k de `automatic(lote) − automatic(lote − n acumulado)` pela mesma conta do `MaterialUse` (a placa só libera cortes inteiros; item direto não muda), por `StockReservations.reduce`, que **aumenta `relinquished`** (nunca baixa `quantity`, senão a OS com falta voltaria a "faltar" e a cobertura re-reservaria) e devolve no máximo o que resta da reserva (OS que já baixou além da reserva, estoque negativo do 2a: reduz só o que resta, nada abaixo de zero). O que volta ao livre cobre a falta de outras OS (`ShortageCoverage.cover`).
10. **Estoque fora de "pronta"** aceita só inventário inicial, ajuste para mais, perda e estorno; a etapa precisa existir num roteiro vigente da peça (as fichas que `PartStockService` já lê para o "Usada em"); estorno manual só de movimento manual; o excedente se estorna pelo estorno do apontamento.
11. **Acesso (decisão do usuário, 09/12):** o responsável do estoque lança inventário, ajuste e estorno de peças. `PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}` passa a exigir `stock.open` + `stock.write` (`Permission.STOCK_WRITE`, a mesma dos lançamentos de material: inventário, entrada e estorno), e o administrador (`admin.open`) continua lançando. Antes, `stock.write` sozinho não lançava (ADR 0014); o ADR 0017 substitui essa linha do 0014. Consulta com `stock.open`; custo visível e custo do inventário inicial só com `stock.data.costs`.
12. **Contratos.** O contrato de peças vai para a `stock-api` (`PartStockEntries`, `StockedParts`, `PartDemand`, `StockNeed`, `StageTarget`, `StockPart`, `StockPartsAllocated`; `PartMoved` ganha `stage`). A `production-api` enxuga antes de crescer: `MaterialAvailability` vai para `domain/ProductionOrder.kt`, `StageReportEntry` para `application/Ports.kt`, `PartReversals` sai (trocada por `PartStockEntries.reverse`). Na `production-api` ficam só `ExcessDestination`, os campos novos de `StageReport`/`StageProgress`/`StageCard` e a SPI `StageHourlyRates` (implementada em Custos; o nome evita o choque com o `object erp.costs.domain.StageRates`).
13. **Leitura do saldo por etapa:** `PartStockRow` continua **uma linha por peça** (pronta), com `averageCost` e `stages: List<PartStageRow>` aninhada. O pre-flight (#7) sugeria uma linha por peça·etapa; aninhar mantém o "Usada em", o código e os testes da lista do ADR 0014 (`listsEveryActivePartAndThoseWithStock`) e a tela mostra as etapas como sub-linhas.
14. **Estorno com excedente:** `ReversalGuard.accepts` deixa de chamar outro contexto e devolve `ReversedParts?` (nulo na repetição); `ReportReversals.reverse` chama `PartStockEntries.reverse` em seguida, antes do `restore`. Por quê: somar `actor` ao `accepts` passaria de 7 parâmetros (detekt).
15. **Painel do turno conta só o lote** (`production_shift_event` não muda); o histórico de apontamentos mostra o excedente.
16. **Saldo de peça nunca fica negativo** (ao contrário do material do 2a): `PartLedger` mantém o livre ≥ 0 por peça·etapa, o estorno recusa quando o livre não cobre e a reserva automática só toma o oferecível.

## Review Focus

1. **Excedente nunca vira kit nem conta em dobro na última etapa:** `finished`, kits recebidos e `CompletedParts` seguem só o lote; o excedente pronto entra por movimento, uma vez. Testes nas Tasks 4 e 5.
2. **Duas entradas e uma liberação ao mesmo tempo** para a mesma peça·etapa: cada unidade é reservada uma vez e nenhuma OS recebe acima da necessidade; ordem de travas OS → peças → materiais sem deadlock. Teste na Task 7.
3. **Peças concluídas no lote de outra OS** (saldo "pronta" de hoje) não são tomadas pela reserva automática. Teste na Task 7.
4. **Estorno (2a) de apontamento cujo excedente já foi reservado ou perdido:** recusado com mensagem clara, sem saldo negativo, livre de pronta contado uma vez só. Testes na Task 5.
5. **OS encerrada com peças do estoque ainda paradas na etapa:** voltam ao estoque e são reoferecidas; movimento antigo sem etapa continua "pronta"; a capacidade e a separação só veem "pronta". Testes nas Tasks 3, 6 e 7.
6. **Contagem dos `-api`:** `production-api` ≤ 241 e `stock-api` ≤ 201 no fim.

---

### Task 1: ADR 0017 e espaço nos contratos

**Files:**
- Create: `docs/adr/0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md`
- Modify: `docs/adr/README.md` (linha do 0017; a linha do 0014 deixa de dizer "só o administrador lança"), `docs/adr/0014-estoque-de-pecas-no-estoque.md` (só a linha "Situação": "aceita; ampliada pelo [0017], que também troca quem lança movimento de peça")
- Modify: `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt` (sai `MaterialAvailability` e `StageReportEntry`), `erp/production/src/main/kotlin/erp/production/domain/ProductionOrder.kt` (recebe `MaterialAvailability`, ao lado de `MaterialNeed`), `erp/production/src/main/kotlin/erp/production/application/Ports.kt` (recebe `StageReportEntry`), e os `import` em `OrderService.kt`, `ExecutionService.kt`, `adapters/web/OrderMaterialsController.kt`, `adapters/web/ProductionControllers.kt`, `adapters/persistence/JdbcStageReports.kt`, `adapters/persistence/ProductionRows.kt`, `erp/production/src/test/kotlin/erp/ProductionRulesTest.kt`
- Create: `erp/production/src/main/kotlin/erp/production/adapters/web/ReportInputs.kt` (sai de `ProductionControllers.kt`: `ReportInput`, `REAL_FORMAT`, o `material(...)`, o `consumed()` e a montagem do `StageCommand` como `fun ReportInput.command(): StageCommand`)
- Create: `erp/stock/src/main/kotlin/erp/stock/application/InternalStockService.kt` (sai de `ProductionStockServices.kt`, sem mudança)
- Modify (se a forma gravada mudar): `erp/app/src/test/resources/contract/domain-json.txt`

**Interfaces:**
- Produces: nenhuma mudança de comportamento nem de JSON; `production-api` sai de 249 para **229 ncloc**; `stock-api` **183**; `ProductionControllers.kt` ≈ 215; `ProductionStockServices.kt` ≈ 210.
- ADR 0017 (formato dos ADRs, "Situação: aceita"), decisões:
  - O saldo de peças do Estoque ganha a etapa em que a peça parou (`piece_movement.stage`, nulo = pronta); capacidade e separação leem só pronta.
  - Custo médio móvel por peça·etapa gravado em cada movimento (`unit_cost`, `average_cost`).
  - Movimentos de sistema `excess`, `allocate`, `giveBack` (nunca pela rota manual) e o manual `gain`; regra da pronta reservada (Decisão 4).
  - Contratos: `PartStockEntries` (serviço do Estoque chamado pela Produção) e a SPI `PartDemand` (Estoque → Produção), ambos na `stock-api` (ADR 0002); `PartReversals` sai da `production-api`.
  - Reserva automática depois do commit, em transação própria; ordem de travas OS → peças → materiais; teto aceito (queda entre o commit e a oferta deixa a peça livre até a próxima entrada ou liberação).
  - Acesso (decisão do usuário, 09/12; substitui a linha "Só `admin.open` lança" do 0014): quem tem `stock.write` lança inventário, ajuste e estorno de peças pela rota `PUT stock/parts/{partId}/movements/{key}`; o administrador continua lançando; `stock.open` sozinho só consulta; o custo do inventário inicial exige `stock.data.costs`.
  - Testes que protegem (nomes das Tasks 2 a 7).

- [ ] **Step 1:** escreva o ADR 0017 e a linha no índice.
- [ ] **Step 2:** mova os tipos e os arquivos acima, só com `import` novos.
- [ ] **Step 3:** `./gradlew :erp:production:test :erp:stock:test` → PASS; `./gradlew :erp:app:test --tests erp.harness.ModuleGraphTest --tests erp.BoundariesTest --tests erp.DomainJsonContractTest --tests erp.ContractTest` → PASS. Confira o ncloc (`ModuleGraphTest.ncloc`): `production-api` 229.
- [ ] **Step 4:** commit `Peças 1: ADR 0017 e espaço nos contratos da Produção para o estoque de peças por etapa`.

### Task 2: Saldo por peça·etapa e custo médio no domínio do Estoque

**Files:**
- Modify: `erp/stock/src/main/kotlin/erp/stock/domain/Parts.kt` (`PartMoveKind`, `PartEvent`, `PartEntry`, `PartMove`, `PartLedger`)
- Create: `erp/stock/src/main/kotlin/erp/stock/domain/PartStages.kt` (`PartStage`, `PartCost`, `PartStages`)
- Test: `erp/stock/src/test/kotlin/erp/stock/domain/PartStageRulesTest.kt` (novo, `@Tag("unit")`; o `PartStockRulesTest.kt` existente fica intocado)

**Interfaces:**
- Produces:
  - `PartMoveKind` ganha `GAIN("gain", 1, 0)`, `EXCESS("excess", 1, 0)`, `ALLOCATE("allocate", -1, 0)`, `GIVE_BACK("giveBack", 1, 0)` e as propriedades `manual: Boolean` (falso nos três de sistema) e `anyStage: Boolean` (verdadeiro em `OPENING`, `GAIN`, `LOSS`, `REVERSAL` e nos de sistema).
  - `PartMove` ganha `stage: String? = null`, `unitCost: UnitCost? = null`, `orderId: UUID? = null`; `PartEvent` ganha os três e `average: UnitCost?` (médio de peça·etapa depois do movimento); `PartEntry` ganha `stage`, `unitCost: Money?`, `orderId`.
  - `data class PartStage(val partId: UUID, val stage: String?)`.
  - `PartLedger.move(move, current: PartBalance)`: `current` é o saldo de **peça·etapa**; abertura única, reserva manual e livre conferidos com os eventos filtrados por `partId` e `stage`; `stage != null` com tipo fora de `anyStage` → 409; a repetição compara também `stage`, `unitCost` e `orderId`; `ALLOCATE` com `stage == null` tem efeito físico 0 (Decisão 4); estorno de movimento de sistema pela rota manual → 409.
  - `object PartCost { fun after(quantity: Long, average: UnitCost?, physical: Int, unitCost: UnitCost?, reversing: PartEvent?): UnitCost? }` — médio móvel: entrada valorada recalcula; entrada sem valor (`GAIN`) entra pelo médio; saída mantém; estorno de entrada tira o valor dela; quantidade zerada fica nula.
  - `PartStages.offerable(stage: String?, free: Long, moved: Long): Long` — `stage == null` → `minOf(free, moved)`; senão `free`.

- [ ] **Step 1: Testes que falham** em `PartStageRulesTest`:
  - `openingIsOncePerPartAndStage`: abertura de A·Corte e de A·pronta passam; segunda abertura de A·Corte → 409 "O inventário inicial desta peça já foi registrado".
  - `stagesOtherThanReadyRefuseAssemblyMoves`: `RESERVE` em A·Corte → 409 "Esta operação vale só para peças prontas".
  - `freeIsCheckedPerStage`: A pronta 10 e A·Corte 2; perda de 3 em A·Corte → 409 "Saldo livre insuficiente: 2 livres, 3 pedidas".
  - `systemMovesAreNotManual`: `PartMoveKind.EXCESS.manual == false`; estorno manual de um `EXCESS` → 409 "Este movimento se desfaz pela OS"; `PartMoveKind.parse` continua aceitando as chaves.
  - `movingAverage`: 10 a R$ 2,00 e 10 a R$ 4,00 → médio 3; perda de 5 mantém 3; estorno da segunda entrada (15 → 5) → (15×3 − 10×4) ÷ 5 = 1; estorno que zera → `null`.
  - `gainEntersAtTheCurrentAverage` e `unvaluedOpeningKeepsTheAverageNull`.
  - `readyOffersOnlyMovedStock`: `offerable(null, free = 30, moved = 5) == 5`; `offerable("Corte", 7, 7) == 7`.
  - `readyAllocationKeepsThePhysical`: `ALLOCATE` de 3 em pronta → físico e livre de pronta iguais, movido −3.
  - `replayComparesStageAndCost`: mesma chave com outra etapa → 409 "Confira o saldo, a origem e os dados do movimento".
- [ ] **Step 2:** `./gradlew :erp:stock:test --tests erp.stock.domain.PartStageRulesTest` → FAIL.
- [ ] **Step 3:** implemente; `PartStockRulesTest` verde sem mudança (movimento sem etapa = pronta).
- [ ] **Step 4:** `./gradlew :erp:stock:test` → PASS; `./gradlew :erp:stock:pitest -PmutationThreshold=90` ≥ 90%.
- [ ] **Step 5:** commit `Peças 2: o saldo de peças do Estoque ganha a etapa e o custo médio`.

### Task 3: Movimentos por etapa no banco, na rota e na leitura do saldo

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V19__stock_piece_movement_stage_and_cost.sql` — em `piece_movement`: `stage varchar(80) null`, `unit_cost decimal(30,12) null`, `average_cost decimal(30,12) null`, `order_id uuid null`, `ck_piece_movement_costs` (custos nulos ou ≥ 0), índice `ix_piece_movement_stage (plant_id, part_id, stage, created_at, id)`. Linhas antigas ficam com `stage` nulo (= pronta). Só acrescenta (ADR 0011, M5).
- Modify: `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcPieceMovements.kt`, `erp/stock/src/main/kotlin/erp/stock/application/Ports.kt` (`PieceMovements`), `erp/stock/src/main/kotlin/erp/stock/application/PartStockService.kt`, `erp/stock/src/main/kotlin/erp/stock/adapters/web/PartStockController.kt` (`PartMoveInput`; recebe o `Authorizer` para a regra do custo, como o `StockController`), `erp/stock/src/main/kotlin/erp/stock/domain/Parts.kt` (`PartStockRow`, `PartDetail`, `partRows`, `partUses` → também os nomes das etapas), `erp/stock-api/src/main/kotlin/erp/stock/api/PartStockApi.kt` (`PartMoved` ganha `stage: String? = null`), `docs/openapi.json` (rotas `stock/parts*`), `erp/app/src/test/resources/contract/domain-json.txt`
- Test: `erp/app/src/test/kotlin/erp/PartStageStockTest.kt` (novo; o `PartStockTest.kt` do ADR 0014 fica), `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: Task 2.
- Produces:
  - `PieceMovements.totals(plant, parts)` passa a somar **só `stage is null`** (pronta): `PartStock.balances`, a capacidade e a separação não mudam. Novo `PieceMovements.stages(plant, parts): List<PartStageTotal>` (`partId`, `stage`, `physical`, `reserved`, `allocated` de pronta) e `PieceMovements.averages(plant, parts): Map<PartStage, UnitCost>` (último `average_cost` de cada peça·etapa, uma consulta com `row_number() over (partition by part_id, stage order by created_at desc, id desc)`). `forMove` continua lendo a peça inteira; `insert` grava as colunas novas.
  - `data class PartStageRow(val stage: String, val physical: Long, val reserved: Long, val free: Long, val averageCost: Money?)`; `PartStockRow` ganha `averageCost: Money?` (pronta) e `stages: List<PartStageRow>` (etapas com movimento, pela ordem alfabética); `PartDetail` ganha `averageCost`, `stages` e `stageNames: List<String>` (nomes das etapas da peça nos roteiros vigentes, sem a última de cada roteiro — essa é "pronta"; tirados dos mesmos corpos que `PartStockService.uses` já lê; nenhuma leitura a mais). A conta "produzidas + ajustes − montadas" do detalhe continua só de pronta.
  - `PartMoveInput` ganha `stage: String? = null` e `unitCost: JsonNode? = null`. `unitCost` só no `opening`, lido por `decimalText` + `moneyText(text, Caps.UNIT_PRICE) { PartCost.INVALID }` ("Informe o custo unitário em reais, com até duas casas decimais"); noutro tipo → 400 "Informe o custo somente no inventário inicial"; informar sem `stock.data.costs` → 403. Etapa fora de `stageNames` → 409 "Etapa ausente no roteiro da peça". `kind` de sistema na rota → 400 "Tipo de movimento inválido". Lançar continua `admin.open`.
  - Autorização da rota de movimento (Decisão 11): `@RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)` no lugar de `STOCK_OPEN, STOCK_WRITE, ADMIN_OPEN`. Antes de trocar, confira no `AuthorizationService` se o administrador passa em `stock.write` sem concessão explícita; se não passar, a rota declara só `STOCK_OPEN` e o `PartStockController` exige `stock.write` **ou** `admin.open` pelo `Authorizer` (`everyRouteDeclaresItsAuthorization` aceita a rota que chama o `Authorizer`). KDoc do `move`: "Lança quem tem `stock.write` ou é administrador".
  - Custo visível (`averageCost`, `unitCost` do histórico) só com `Authorizer.scope(actor, Permission.STOCK_OPEN, plant).shows(Permission.STOCK_COSTS)`; sem, nulo.
  - `PartStockService.move` publica `PartMoved(plant, part, stage)`.
- `stock-api`: **183 ncloc** (o campo novo fica na mesma linha).

- [ ] **Step 1: Testes que falham** em `PartStageStockTest`:
  - `openingByStageShowsBalanceAndAverageCost`: inventário inicial de A·Corte 10 a "2.50" e de A pronta 4 → `GET stock/parts` traz A com pronta 4 e a sub-linha Corte com `averageCost "2.50"`; quem não tem `stock.data.costs` recebe `averageCost` nulo; `unitCost` sem a permissão → 403; `unitCost "2.555"` → 400.
  - `oldMovementsWithoutStageStayReady`: movimento inserido direto no banco sem `stage` aparece em pronta, entra na capacidade de montagem e a separação continua funcionando.
  - `capacityIgnoresPartsStoppedAtOtherStages`: 10 em A·Corte não mudam `PartStock.balances` nem a capacidade do Planejamento.
  - `stageRulesAtTheRoute`: `reserve` em A·Corte → 409; `kind: "excess"` → 400; etapa "Pintura" fora do roteiro de A → 409; o detalhe traz `stageNames` com Corte e Dobra.
  - `stockKeeperRecordsPartMovements`: pessoa com `stock.open` + `stock.write`, sem `admin.open`, registra o inventário inicial de A·Corte (200), um ajuste para mais e o estorno dele; o administrador continua registrando (200).
  - `readerWithoutStockWriteCannotMoveParts`: pessoa só com `stock.open` → 403 no `PUT stock/parts/{partId}/movements/{key}` e 200 no `GET stock/parts`.
  - `PartStockTest.onlyAdministratorsMovePartsAndStockReadersSeeThem` passa a provar a regra nova: renomeie para `stockWritersAndAdministratorsMovePartsAndReadersSeeThem` (troque em `docs/qa/modularizacao/testes.txt` e na linha do `docs/comportamento/estoque.md`) e ajuste a asserção do 403, que agora é de quem não tem `stock.write`.
  - `PortContractTest`: `PieceMovements.averages` e `stages` de peça sem movimento → vazio.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.PartStageStockTest` → FAIL.
- [ ] **Step 3:** implemente; atualize `docs/openapi.json`, `domain-json.txt` e `npm run api:types`.
- [ ] **Step 4:** `PartStageStockTest`, `PartStockTest`, `ContractTest`, `DomainJsonContractTest`, `TableOwnershipTest`, `QueryLimitsTest`, `BoundariesTest` (`everyRouteDeclaresItsAuthorization`, `unitRoutesDeclareTheirModule`) → PASS; `CommandRacesTest#rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce` e `#aMoveAndASeparationCannotTakeTheLastFreePartTwice` (os `@Races` da rota de movimento) verdes, um deles agora com a pessoa de `stock.write` sem `admin.open` numa das threads; `docs/openapi.json` descreve a permissão nova da rota.
- [ ] **Step 5:** commit `Peças 3: movimentos e saldo de peças por etapa, com custo médio`.

### Task 4: Excedente no roteiro e no material (domínio da Produção)

**Files:**
- Create: `erp/production/src/main/kotlin/erp/production/domain/ExcessRules.kt` (saldo e regras do excedente; `RoutingProgress` só chama)
- Modify: `erp/production/src/main/kotlin/erp/production/domain/Routing.kt` (`StageCommand`, `StepBalance`, `accepts`, `acceptsReversal`, `sameReport`, `card`), `erp/production/src/main/kotlin/erp/production/domain/MaterialUse.kt` (`MaterialUse.planned`/`automatic` e `PlannedMaterials.plan` contam o excedente), `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt`
- Test: `erp/production/src/test/kotlin/erp/ExcessRulesTest.kt` (novo, `@Tag("unit")`; `RoutingRulesTest` e `MaterialUseTest` sem mudança)

**Interfaces:**
- Consumes: `StageCommand`/`StageReport` do 2a.
- Produces:
  - `enum class ExcessDestination(override val key: String) : Keyed { NEXT("next"), STOCK("stock") }`.
  - `StageCommand` e `StageReport` ganham `excess: Int = 0`, `excessLost: Int = 0`, `excessTo: ExcessDestination? = null`; `sameReport` reconstrói o comando com os três (senão toda repetição com excedente dá 409).
  - `StepBalance` ganha `excessAvailable`, `excessDone`, `excessLost`; o excedente que chega à etapa s+1 é o `excessDone` de s com `excessTo == NEXT`. O lote (`available`, `done`, `lost`, `kits`, `finished`, colunas e cartão final) **não muda**.
  - `StageProgress` ganha `excess: Quantity = ZERO` (excedente disponível); `StageCard` ganha `excess: Quantity = ZERO`; a etapa com só excedente disponível também gera cartão.
  - `RoutingProgress.excessStock(order, command): Boolean` — o apontamento manda excedente ao estoque (`excessTo == STOCK`, ou `excess > 0` na última etapa da peça).
  - Regras do `accepts` (mensagens exatas):
    - excedente com lote ainda disponível depois do apontamento → 409 "Aponte o lote da etapa antes do excedente";
    - primeira etapa: `excessLost > 0` → 409 "Não há excedente para perder nesta etapa"; `excess` acima do lote da peça → 409 "Excedente acima do lote da peça ({lote})";
    - demais etapas: `excess + excessLost` acima do excedente disponível → 409 "Excedente acima do disponível nesta etapa ({n})";
    - `excess > 0` fora da última etapa sem `excessTo` → 409 "Escolha se o excedente segue para a próxima etapa ou vai para o estoque"; `excessTo == NEXT` na última etapa → 409 "Na última etapa o excedente vai para o estoque";
    - excedente no roteiro do produto → 409 "O roteiro do produto não aceita excedente";
    - `quantity + lost + excess + excessLost == 0` → 400 "Informe as peças concluídas ou a perda".
  - `acceptsReversal` também recusa quando, sem o apontamento, o `excessAvailable` de alguma etapa fica negativo (excedente `NEXT` já apontado adiante): "As peças deste apontamento já seguiram no roteiro".
  - Material (Decisão 2): insumo por peça e material da etapa contam `quantity + lost + excess + excessLost`; a placa do corte conta `quantity + lost + excess + excessLost` pelo corte inteiro (Q2-03); item direto inalterado. `PlannedMaterials.plan(order, reports, pieceIndex, stepIndex, available, excess)` usa lote + excedente disponíveis.
- `production-api`: 229 → **240 ncloc** (enum +6, `StageReport` +3, `StageProgress.excess` +1, `StageCard.excess` +1).

- [ ] **Step 1: Testes que falham** em `ExcessRulesTest`:
  - `firstStepAcceptsExcessOnlyAfterTheLot`: lote 100; 100 + 5 excedente → aceito; 50 + 5 → 409 "Aponte o lote da etapa antes do excedente"; 100 + 101 → 409 "Excedente acima do lote da peça (100)".
  - `excessFollowsWhenAskedAndTheCardShowsIt`: Corte 100 + 5 `NEXT` → Dobra com `available 100` e `excess 5`; cartão da Dobra com `quantity 100`, `excess 5`.
  - `lotIsConsumedBeforeTheExcessAndLossesWork`: Dobra 98 + 2 perdidas + 4 excedente + 1 excedente perdido → aceito; 97 + 0 + 3 → 409 "Aponte o lote da etapa antes do excedente".
  - `excessSentToStockLeavesTheRoute`: Corte 100 + 5 `STOCK` → Dobra sem excedente; `excessStock == true`.
  - `lastStepExcessAlwaysGoesToStock` e `askMustBeAnsweredBeforeTheLastStep`.
  - `excessNeverBecomesKits`: com excedente em todas as etapas, `finished` e as colunas finais são as de hoje (cenário de `RoutingRulesTest.productRouteReceivesTheKitsThePiecesCompleted`).
  - `productRouteRefusesExcess`.
  - `replayComparesTheExcess`: mesma chave com outro `excessTo` → 409 "Chave de apontamento reutilizada com outros dados"; a mesma repetição → falso (não grava).
  - `reversalRefusesWhenTheExcessAlreadyFollowed`: Corte 100 + 5 `NEXT`, Dobra 100 + 5 → estornar o Corte → 409 "As peças deste apontamento já seguiram no roteiro".
  - `excessConsumesInputsButNotAnotherPlate`: tinta 0,10 por peça e placa de 10 peças por placa, 1 placa por corte, lote 100: previsto de 100 + 5 → tinta 10,5 e placa 10.
  - `plannedCardCountsLotAndExcess`: `StageProgress.planned` da Dobra com 100 + 5 disponíveis = previsto de 105 peças.
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.ExcessRulesTest` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** `./gradlew :erp:production:test` → PASS (`RoutingRulesTest`, `MaterialUseTest`, `ProductionRulesTest`, `EconomyTest` sem mudança); `./gradlew :erp:production:pitest -PmutationThreshold=90` ≥ 90%; `production-api` 240.
- [ ] **Step 5:** commit `Peças 4: o roteiro aceita excedente, pergunta se ele segue e conta o material dele`.

### Task 5: Excedente gravado, custo da entrada, entrada no estoque e estorno

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V20__production_stage_report_excess.sql` — em `production_stage_report`: `excess int not null default 0`, `excess_lost int not null default 0`, `excess_to varchar(10) null`, `ck_production_stage_report_excess` (`excess >= 0 and excess_lost >= 0`); troca o check `stage_report_amount` por `quantity > 0 or lost > 0 or excess > 0 or excess_lost > 0`; recria `stage_report_author` **a partir da V17** (mantém `reversed` no fim). `production_shift_event` não muda (Decisão 15).
- Create: `erp/production/src/main/kotlin/erp/production/domain/ExcessCost.kt`, `erp/production/src/main/kotlin/erp/production/application/ExcessEntries.kt` (`@Component`: custo + chamada ao Estoque; mantém o `ExecutionService` em 7 dependências), `erp/costs/src/main/kotlin/erp/costs/application/ProductionStageRates.kt`, `erp/stock/src/main/kotlin/erp/stock/application/PartEntryService.kt`
- Modify: `erp/production/src/main/kotlin/erp/production/adapters/web/ReportInputs.kt` (`excess`, `excessLost`, `excessTo`; chave inválida → 400 "Destino do excedente inválido"), `erp/production/src/main/kotlin/erp/production/adapters/web/PlannedMaterialsController.kt` (`excess`, `excessLost`, padrão 0), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStageReports.kt`, `erp/production/src/main/kotlin/erp/production/application/ExecutionService.kt`, `erp/production/src/main/kotlin/erp/production/application/ReportReversals.kt` (`ReportReversals`, `ReversalGuard`), `erp/production-api/.../ProductionApi.kt` (+ `StageHourlyRates`, − `PartReversals`), `erp/stock-api/src/main/kotlin/erp/stock/api/PartStockApi.kt`, `erp/stock/src/main/kotlin/erp/stock/domain/PartStages.kt` (recebe a regra de `AssemblyRules.requireReversible`), `erp/planning/src/main/kotlin/erp/planning/application/SeparationServices.kt` (apaga `PartReversalCheck`), `erp/planning/src/main/kotlin/erp/planning/domain/AssemblyRules.kt` (sai `requireReversible`), `erp/planning/src/test/kotlin/erp/planning/domain/PlanningRulesTest.kt` (o caso do `requireReversible` muda para `PartStageRulesTest`; registre a troca em `docs/qa/modularizacao/testes.txt`), `docs/openapi.json`, `domain-json.txt`
- Test: `erp/production/src/test/kotlin/erp/ExcessCostTest.kt` (novo, `@Tag("unit")`), `erp/app/src/test/kotlin/erp/ExcessStockFlowTest.kt` (novo), `erp/app/src/test/kotlin/erp/CommandRacesTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: Tasks 2 a 4; `StageReports.materials` e `ReportMaterial` do 2a; `ReportReversals` do 2a.
- Produces:
  - Na `production-api`: `fun interface StageHourlyRates { fun rates(plant: PlantId): Map<String, Money> }`, implementada por `ProductionStageRates` (Custos) sobre `StageRateRepository.stored`. Nenhuma dependência nova no Gradle (Custos já importa `production-api`).
  - `object ExcessCost { fun unitCost(order: ProductionOrder, reports: List<StageReport>, materials: Map<UUID, List<ReportMaterial>>, pieceIndex: Int, stepIndex: Int, rates: Map<String, Money>): UnitCost? }` — Decisão 5.
  - Na `stock-api`:
    ```kotlin
    data class StockedParts(val request: UUID, val orderId: UUID, val partId: UUID, val stage: String?, val quantity: Int, val unitCost: UnitCost?)

    /** Peças que a Produção põe no estoque ou tira dele. Na transação de quem chama, depois da trava da OS; travam as peças. */
    interface PartStockEntries {
        fun stock(plant: PlantId, parts: StockedParts, actor: Actor)
        fun reverse(group: GroupId, plant: PlantId, completed: Map<UUID, Long>, excess: StockedParts?, reversal: UUID, actor: Actor)
    }
    ```
    `PartEntryService` (Estoque, `@Transactional(propagation = MANDATORY)`) implementa: `stock` grava `EXCESS` com `id = request`, `stage` (nulo na última etapa da peça), `orderId` e custo, e publica `PartMoved(plant, partId, stage)`; `reverse` trava as peças uma vez, confere livre(pronta) ≥ concluídas + excedente pronto → 409 "As peças deste apontamento já seguiram no roteiro" e livre(peça·etapa) ≥ excedente → 409 "O excedente deste apontamento já saiu do estoque", grava o `REVERSAL` de id `reversal` com origem no `EXCESS` e publica `PartMoved`.
  - `ExcessEntries.enter(group, plant, order, before: List<StageReport>, materials: List<ReportMaterial>, request, command, actor)`: resolve a peça (`ProductionOrder.partOf`, ficha para OS antiga), lê `StageReports.materials` uma vez, calcula `ExcessCost.unitCost` com o apontamento novo e chama `PartStockEntries.stock`.
  - `ExecutionService.report`: depois do `accepts` e do custo dos materiais, se `RoutingProgress.excessStock(order, command)`, chama `excess.enter(...)` **antes** de `reservations.consume` (OS → peças → materiais).
  - `ReversalGuard.accepts(...)`: mesmos 7 parâmetros, devolve `ReversedParts?` (nulo na repetição) com as concluídas (`ProductionOrder.completedBy`) e o `StockedParts` do excedente que o apontamento mandou ao estoque; `ReportReversals.reverse` chama `PartStockEntries.reverse` logo depois e antes do `restore`.
- `production-api`: 240 → **240 ncloc** (+3 `StageHourlyRates`, −3 `PartReversals`). `stock-api`: 183 → **190 ncloc** (`StockedParts` +1, `PartStockEntries` +4, `import` de `Actor` e `UnitCost` +2).

- [ ] **Step 1: Testes que falham**:
  - `ExcessCostTest.sumsMaterialAndTimePerStepOverEveryConcludedPiece`: Corte com 105 concluídas (100 + 5), material R$ 210,00 (Σ `actual × unitCost`) e TIME 2 min, `perKit` 1, R$ 60,00/h → 2,00 + 2,00 = 4,00 por peça; Dobra com 100 concluídas, sem material, TIME 1, R$ 30,00/h → + 0,50; custo em Dobra = 4,50.
  - `ExcessCostTest.stepWithoutRateCountsOnlyMaterial`, `uncostedLinesStayOut` e `nothingValuedIsNull`.
  - `ExcessStockFlowTest.excessSentToStockEntersAtTheOrderAverageCost`: lote 100, Corte 100 + 5 `STOCK` → `GET stock/parts` traz A·Corte físico 5 com o custo da fórmula; histórico com `kind "excess"` e a OS.
  - `ExcessStockFlowTest.excessAtTheLastStepEntersAsReadyOnce`: excedente na última etapa → A pronta sobe 5 **uma vez** (`CompletedParts` continua só com o lote); a capacidade de montagem conta as 5.
  - `ExcessStockFlowTest.excessBeyondTheReservationLeavesTheMaterialNegative`: material da OS sem saldo para o excedente → apontamento aceito, material negativo com alerta (regra do 2a).
  - `ExcessStockFlowTest.plannedMaterialsRouteCountsTheExcess`: `GET .../planned-materials?quantity=100&excess=5` traz o previsto de 105 peças nos insumos por peça.
  - `ExcessStockFlowTest.reversingAReportUndoesItsStockEntry`: estorno do apontamento tira 5 de A·Corte (`reversal`); com as 5 já perdidas por movimento → 409 "O excedente deste apontamento já saiu do estoque", nada muda.
  - `ExcessStockFlowTest.reversingTheLastStepCountsReadyOnce`: última etapa 100 + 5 ao estoque, livre de pronta 104 → estorno recusado ("As peças deste apontamento já seguiram no roteiro"); com 105 livres → aceito e pronta volta ao de antes.
  - `ExcessStockFlowTest.reportReplayDoesNotEnterTwice`.
  - `CommandRacesTest.rivalExcessReportsEnterTheStockOnce` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")`: a mesma chave em duas threads → um movimento `excess`.
  - `CommandRacesTest.aReversalAndAStockLossNeverTakeTheSameExcess` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}", "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}")`: um vence, o outro 409, livre de A·Corte nunca negativo.
  - `PortContractTest`: `StageHourlyRates.rates` de fábrica sem taxa → vazio; `PartStockEntries.reverse` sem transação → erro de propagação (substitui o caso de `PartReversals`).
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.ExcessCostTest` e `./gradlew :erp:app:test --tests erp.ExcessStockFlowTest` → FAIL.
- [ ] **Step 3:** implemente; atualize `openapi.json`, `domain-json.txt` e `npm run api:types`.
- [ ] **Step 4:** → PASS; `ProductionOrderTest` (estornos do 2a: `reversalRacingTheSeparationNeverTakesSeparatedParts`, `reversalRacingTheNextStageNeverLeavesNegativePieces`), `ModuleGraphTest` (planejamento sem `PartReversals`), `FactDiscipline`, `QueryLimitsTest` verdes; `production-api` 240, `stock-api` 190.
- [ ] **Step 5:** commit `Peças 5: o excedente enviado ao estoque entra com o custo da OS e sai no estorno`.

### Task 6: Peças do estoque na OS: corta menos, reserva menos e devolve no encerramento

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V21__production_order_stock_parts.sql` — `production_order.stock_parts longtext character set utf8mb4 collate utf8mb4_bin null check (json_valid(stock_parts))` (como `product_steps` na `V11__production_order_product_steps.sql`).
- Create: `erp/production/src/main/kotlin/erp/production/domain/StockParts.kt`, `erp/production/src/main/kotlin/erp/production/application/OrderStockParts.kt` (implementa `PartDemand`; não depende de nada que dependa dele: sem ciclo de beans), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStockPartOrders.kt` (o mapeamento da linha da OS passa de `JdbcOrders.kt` para `ProductionRows.kt`)
- Modify: `erp/production/src/main/kotlin/erp/production/domain/ExcessRules.kt`/`Routing.kt` (`balances` com `stockParts`), `erp/production/src/main/kotlin/erp/production/domain/MaterialUse.kt` (a função privada `automatic(order, piece, step, before, units)` vira `internal`), `erp/production/src/main/kotlin/erp/production/domain/ProductionOrder.kt` (`stockParts`), `erp/production/src/main/kotlin/erp/production/domain/Economy.kt` (linha "Peças do estoque"), `erp/production/src/main/kotlin/erp/production/application/Ports.kt` (porta nova `StockPartOrders`; `OrderRepository` fica com 14 funções), `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcOrders.kt` (lê `stock_parts`), `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt` (`close`), `erp/production-api/.../ProductionApi.kt` (`StageProgress.fromStock`), `erp/stock-api/src/main/kotlin/erp/stock/api/StockApi.kt` (`StockReservations.reduce`), `erp/stock-api/.../PartStockApi.kt` (`giveBack`, `StockPart`, `PartDemand`), `erp/stock/src/main/kotlin/erp/stock/application/ProductionStockServices.kt` (`ReservationService.reduce`), `erp/stock/src/main/kotlin/erp/stock/application/Ports.kt` (`Reservations.relinquish`), `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcReservations.kt`, `erp/stock/src/main/kotlin/erp/stock/application/PartEntryService.kt` (`giveBack`), `docs/openapi.json`, `domain-json.txt`
- Test: `erp/production/src/test/kotlin/erp/StockPartsRulesTest.kt` (novo, `@Tag("unit")`), `erp/production/src/test/kotlin/erp/EconomyTest.kt`, `erp/app/src/test/kotlin/erp/ExcessStockFlowTest.kt`, `erp/app/src/test/kotlin/erp/CommandRacesTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: Tasks 2 a 5.
- Produces:
  - Na `stock-api`: `data class StockPart(val movementId: UUID, val pieceIndex: Int, val stepIndex: Int, val quantity: Int, val unitCost: UnitCost?)`; `PartStockEntries.giveBack(plant: PlantId, parts: List<StockedParts>, actor: Actor)` (grava `GIVE_BACK` e publica `PartMoved`); `StockReservations.reduce(plant: PlantId, orderId: UUID, lines: List<ReservationLine>)` (Decisão 9: trava por `lockForReservation`, `Reservations.relinquish` com `where quantity-consumed-relinquished >= ?` limitado ao que resta, depois `coverage.cover(plant, materials, skip = order)`); e
    ```kotlin
    /** Implementado pela Produção (ADR 0002). Na transação de quem chama; a OS já está travada. */
    interface PartDemand {
        fun receive(plant: PlantId, order: UUID, parts: List<StockPart>)
    }
    ```
  - `ProductionOrder.stockParts: List<StockPart> = emptyList()`, lido com a OS (nenhuma consulta a mais no quadro).
  - Em `RoutingProgress.balances`: lote da primeira etapa da peça = `quantity × perKit − Σ stockParts da peça`; a etapa `k` recebe + `stockParts` em `k`; com `k == steps.size` soma aos kits da OS, **não** ao `CompletedParts` (Decisão 4). `StageProgress.fromStock: Quantity = ZERO`.
  - `object StockParts`:
    - `fun need(order: ProductionOrder, reports: List<StageReport>, pieceIndex: Int): Int` — disponível do lote na primeira etapa (Decisão 3);
    - `fun target(route: List<RouteStep>, stage: String?): Int?` — `null` → `route.size`; senão índice da etapa com esse nome + 1; sem a etapa → nulo;
    - `fun materialsToRelease(order: ProductionOrder, parts: List<StockPart>): List<ReservationLine>` — Decisão 9;
    - `fun leftovers(order: ProductionOrder, reports: List<StageReport>): List<Pair<StockPart, Int>>` — Decisão 8.
  - `StockPartOrders` (porta da Produção): `add(plant, order, parts: List<StockPart>)`; implementada por `JdbcStockPartOrders` (`json_array_append` sobre `stock_parts`, idempotente por `movementId`).
  - `OrderStockParts.receive` (`@Transactional(propagation = MANDATORY)`): grava em `stock_parts` e chama `reservations.reduce(plant, order, StockParts.materialsToRelease(...))`. `OrderStockParts.giveBack(plant, order, reports, actor)`: `PartStockEntries.giveBack` com `StockedParts(stage = nome da etapa k−1 na rota da OS, unitCost = o da reserva)`.
  - `OrderLifecycle.close`: `stockParts.giveBack(...)` logo depois de `order.close(...)` devolver verdadeiro e antes de `writeOff` (OS → peças → materiais).
  - `ConsumptionSummary` ganha `stockParts: StockPartsUsage?` (`quantity: Int`, `amount: Money?` só com `orders.data.costs`, Σ `quantity × unitCost` arredondado no kernel; nulo sem peças do estoque).
- `production-api`: 240 → **241 ncloc**. `stock-api`: 190 → **196 ncloc** (`StockPart` +1, `giveBack` +1, `reduce` +1, `PartDemand` +3).

- [ ] **Step 1: Testes que falham**:
  - `StockPartsRulesTest.stockPartsCutLessAndJoinTheNextStep`: lote 100, 5 de A·Corte em `k = 1` → Corte com 95 disponíveis, Dobra com 5 disponíveis e `fromStock 5`; depois de Corte 95 → Dobra 100.
  - `StockPartsRulesTest.readyStockCountsInKitsButNotInCompletedParts`: 5 prontas em `k = steps.size` → `finished` conta as 5; `ProductionOrder.completedParts` não.
  - `StockPartsRulesTest.needIsTheLotNotYetStarted`: Corte 60 apontado → `need == 40`; peças em processo não contam.
  - `StockPartsRulesTest.targetFollowsTheDestinationRoute`: rota sem "Dobra" → nulo; "Dobra" última → `steps.size`.
  - `StockPartsRulesTest.materialReleaseIsProportional`: tinta 0,20 por kit na Pintura (antes de `k`), `perKit` 2, 5 peças → 0,5; placa de 10 peças por placa com 5 do estoque → 0 placa, com 10 → 1; item direto fica.
  - `StockPartsRulesTest.closingReturnsWhatIsStillWaiting`: 5 em Dobra, Dobra apontou 98 de 100 → devolve 2.
  - `EconomyTest.stockPartsShowWithCostOnlyForCosts`.
  - `ExcessStockFlowTest.receivingStockPartsReducesTheMaterialReservation`: `PartDemand.receive` numa transação com 5 de A·Corte → reserva restante da tinta cai 0,5; uma OS com falta de tinta é coberta.
  - `ExcessStockFlowTest.reductionNeverGoesBelowWhatIsLeft`: OS que já baixou além da reserva (material negativo) → reduz só o que resta, nada fica negativo na reserva.
  - `ExcessStockFlowTest.closingAnOrderGivesBackUnusedStockParts`: 5 de A·Corte recebidos (como acima), Dobra 98 de 100, encerra → A·Corte livre 2 com `kind "giveBack"` e o custo da reserva.
  - `CommandRacesTest.closingAndAReportOnTheSameOrderGiveBackOnce` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/closure", "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")`: um `giveBack` só, com a quantidade do estado final.
  - `PortContractTest`: `PartDemand.receive` sem transação → erro de propagação; `StockReservations.reduce` de OS sem reserva → nada muda.
- [ ] **Step 2:** `./gradlew :erp:production:test --tests erp.StockPartsRulesTest` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** `./gradlew :erp:production:test :erp:stock:test` e `./gradlew :erp:app:test --tests erp.ExcessStockFlowTest` → PASS; mutação ≥ 90% em `:erp:production` e `:erp:stock`; `production-api` 241, `stock-api` 196.
- [ ] **Step 5:** commit `Peças 6: a OS recebe peças do estoque, corta e reserva menos e devolve o que sobrou`.

### Task 7: Reserva automática na entrada e na liberação

**Files:**
- Create: `erp/stock/src/main/kotlin/erp/stock/application/PartAutoReservation.kt`
- Modify: `erp/stock/src/main/kotlin/erp/stock/domain/PartStages.kt` (`allocate`), `erp/stock/src/main/kotlin/erp/stock/application/PartEntryService.kt` (`offer`), `erp/stock-api/.../PartStockApi.kt` (`PartDemand.lockNeeds`, `StockNeed`, `StageTarget`, `offer`, `StockPartsAllocated`), `erp/production/src/main/kotlin/erp/production/application/OrderStockParts.kt` (`lockNeeds`, `atRelease`), `erp/production/src/main/kotlin/erp/production/domain/StockParts.kt` (`needs`), `erp/production/src/main/kotlin/erp/production/application/Ports.kt` + `JdbcStockPartOrders.kt` (`StockPartOrders.lockReleased(plant, ids)`, uma consulta `for update` em ordem de `released_at`, `number`), `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt` (`release`)
- Test: `erp/stock/src/test/kotlin/erp/stock/domain/PartStageRulesTest.kt`, `erp/app/src/test/kotlin/erp/ExcessStockFlowTest.kt`, `erp/app/src/test/kotlin/erp/CommandRacesTest.kt`, `erp/app/src/test/kotlin/erp/PortContractTest.kt`

**Interfaces:**
- Consumes: `offerable` (Task 2), `PieceMovements.stages` (Task 3), `PartDemand.receive`, `StockParts.target`/`need` (Task 6).
- Produces:
  - Na `stock-api`: `data class StageTarget(val stage: String?, val stepIndex: Int)`; `data class StockNeed(val orderId: UUID, val pieceIndex: Int, val partId: UUID, val quantity: Int, val targets: List<StageTarget>)` (alvos na ordem de preferência; as necessidades já vêm na ordem das OS); `PartDemand.lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed>` (MANDATORY: lê as liberadas e abertas com `partId` cuja rota tem a etapa e `need > 0`, trava-as por `lockReleased` e relê a necessidade; uma leitura das OS e uma dos apontamentos, `forOpenOrders`); `PartStockEntries.offer(plant: PlantId, needs: List<StockNeed>, actor: Actor): Map<UUID, List<StockPart>>`; `data class StockPartsAllocated(override val plant: PlantId, val orderId: UUID, val partId: UUID) : PlantEvent`.
  - `PartStages.allocate(offerable: Map<String?, Long>, needs: List<StockNeed>): List<Allocation>` — da primeira necessidade à última, cada uma pelos seus alvos, até a quantidade dela; o oferecível de cada etapa nunca é usado duas vezes.
  - `PartEntryService.offer`: trava as peças (`AssemblyStock.lockParts`), lê saldo e médio por etapa, `allocate`, grava `ALLOCATE` (custo = médio atual, `orderId`, ator `Actor` de sistema em constante `AUTO_RESERVATION_ACTOR`), publica `StockPartsAllocated` (não `PartMoved`, para não realimentar a oferta) e devolve as `StockPart` por OS.
  - `PartAutoReservation.offer(event: PartMoved)` — `@TransactionalEventListener(phase = AFTER_COMMIT)` com `@Transactional(propagation = REQUIRES_NEW, isolation = READ_COMMITTED)`: `PartDemand.lockNeeds` (OS) → `PartEntryService.offer` (peças) → `PartDemand.receive` de cada OS (materiais pelo `reduce`). Sem livre ou sem necessidade, não faz nada e nunca recusa. KDoc explica o depois-do-commit e o teto com `ponytail:` (queda entre o commit e a oferta deixa a peça livre até a próxima entrada ou liberação).
  - `OrderLifecycle.release`: com a OS travada e antes de `reservations.reserve`, `stockParts.atRelease(group, plant, order, actor)` monta as necessidades da OS (`StockParts.needs`: cada peça com `partId`, alvos de pronta até a primeira etapa), chama `PartStockEntries.offer`, grava as recebidas e devolve a OS; a reserva sai com as linhas já líquidas (`required − materialsToRelease`), sem `reduce` dentro da liberação.
  - `PlantChangeRelay` (Painel) já ouve todo `PlantEvent`: nada a incluir.
- `stock-api`: 196 → **201 ncloc** (`StageTarget` +1, `StockNeed` +1, `lockNeeds` +1, `offer` +1, `StockPartsAllocated` +1). `production-api`: **241**.

- [ ] **Step 1: Testes que falham**:
  - `PartStageRulesTest.allocationGoesToTheOldestUpToItsNeed`: oferecível 8, necessidades [5 (antiga), 6] → [5, 3]; oferecível 0 → vazio.
  - `PartStageRulesTest.allocationTakesTheMostAdvancedTargetFirst`: pronta 3 e Corte 4, necessidade 10 com alvos [pronta, Corte] → 3 prontas e 4 em Corte.
  - `ExcessStockFlowTest.entryIsReservedForTheOldestReleasedOrderThatStillNeedsIt`: OS-1 (liberada antes, Corte sem apontar) e OS-2; OS-3 manda 5 A·Corte ao estoque → OS-1 recebe 5 em Dobra (`fromStock 5`), Corte da OS-1 com lote − 5, reserva de material da OS-1 cai na proporção; A·Corte livre 0; histórico com `allocate` da OS-1.
  - `ExcessStockFlowTest.leftoverAfterTheOldestGoesToTheNextAndTheRestStaysFree`.
  - `ExcessStockFlowTest.orderWhoseRouteLacksTheStageIsSkipped`, `orderThatAlreadyCutEverythingIsSkipped` e `legacyOrderWithoutPartIdIsSkipped`.
  - `ExcessStockFlowTest.manualOpeningIsOfferedToo`: inventário inicial de 4 A·Corte → a OS liberada recebe 4.
  - `ExcessStockFlowTest.releaseTakesFreeStockMostAdvancedFirst`: 3 A pronta (inventário) e 4 A·Corte → OS liberada recebe 3 prontas e 4 em Dobra; a reserva de material já sai líquida.
  - `ExcessStockFlowTest.releaseNeverTakesPartsAnotherOrderCompleted`: OS-1 concluiu 10 A na última etapa (pronta 10, sem movimento) → liberar OS-2 não reserva nada.
  - `ExcessStockFlowTest.closingReoffersReturnedParts`: OS-1 encerrada devolve 2 de A·Corte → OS-2 aberta recebe as 2.
  - `CommandRacesTest.stockEntriesAndAReleaseAllocateEachPartOnce` com `@Tag("concurrency")` e `@Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}", "PUT /api/units/{plant}/production-orders/{id}/release", "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}")`: duas OS mandam 5 A·Corte cada ao estoque (apontamentos com material), um inventário de 3 e a liberação de uma OS que precisa de 8, em threads; no fim Σ `allocate` = 8, livre de A·Corte = 5, nenhum saldo negativo, nenhum deadlock.
  - `PortContractTest`: `PartDemand.lockNeeds` sem OS → vazio; sem transação → erro de propagação.
- [ ] **Step 2:** `./gradlew :erp:stock:test --tests erp.stock.domain.PartStageRulesTest` e `./gradlew :erp:app:test --tests erp.ExcessStockFlowTest` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** `ExcessStockFlowTest`, `CommandRacesTest`, `FactDiscipline`, `OrderShortageFlowTest` → PASS; `./scripts/verify.ps1 -Stage Integration` → PASS; `stock-api` 201, `production-api` 241.
- [ ] **Step 5:** commit `Peças 7: a peça que entra no estoque é reservada para a OS liberada há mais tempo`.

### Task 8: Aba Peças do Estoque por etapa

**Files:**
- Modify: `frontend/packages/shared/src/api/schema.d.ts` (`npm run api:types`), `frontend/packages/stock/src/domain/partMovements.ts`, `frontend/packages/stock/src/components/PartTable.tsx`, `frontend/packages/stock/src/components/PartMovementForm.tsx`, `frontend/packages/stock/src/components/PartStock.tsx`
- Create: `frontend/packages/stock/src/domain/partStages.ts`
- Test: `frontend/tests/domain-operations.test.ts`, `frontend/tests/stock.test.tsx`

**Interfaces:**
- Consumes: `PartStockRow.stages`/`averageCost`, `PartDetail.stageNames`, `PartMoveInput.stage`/`unitCost` (Task 3).
- Produces:
  - `stockStageLabel(stage: string | null): string` → `"pronta"` ou o nome; `partStageLabel(name, stage)` = `name + " · " + stockStageLabel(stage)`.
  - `moveLabels` ganha `gain: "Ajuste para mais"`, `excess: "Excedente da OS"`, `allocate: "Reserva automática para OS"`, `giveBack: "Devolução da OS"`; `manualMoves` exclui os três de sistema; `canReverse` só para movimento manual; `movesAt(stage)`: fora de pronta só Inventário inicial, Ajuste para mais e Perda confirmada.
  - `PartTable`: sub-linha por etapa ("Peça · Corte") com Físico / Reservado / Livre; coluna Custo médio só quando o servidor manda custo ("sem custo" quando nulo para quem vê custos).
  - `PartMovementForm`: campo **Etapa** ("Pronta" + `stageNames`) e **Custo unitário (R$)** só no inventário inicial e só com `stock.data.costs`, duas casas (`decimalRefusal`, ADR 0016).
  - Quem lança (Decisão 11): `PartStock.tsx` troca `usePermission("admin.open")` por `canMovePart` = `stock.write` ou `admin.open` (função pura em `partMovements.ts`); o formulário "Lançar movimento" e o "Estornar" aparecem para quem pode; quem só tem `stock.open` vê o saldo sem o formulário.
  - Cada componente até 200 linhas; `@erp/planning` não entra no Estoque (`package-graph.test.ts` não muda).

- [ ] **Step 1: Testes que falham**:
  - `domain-operations.test.ts`: "rótulo da peça mostra a etapa ou pronta"; "fora de pronta só há inventário, ajuste para mais e perda"; "movimentos de sistema não são estornados pela tela".
  - `stock.test.tsx`: "responsável do estoque sem administração lança e estorna peças"; "quem só consulta o estoque não vê o formulário de peças"; o teste existente "administrador lança e estorna peças; quem não é administrador só consulta" muda para "administrador e responsável do estoque lançam peças; quem só consulta não lança" (troque o nome em `docs/comportamento/estoque.md` e no inventário); "aba Peças mostra o saldo por etapa e o custo médio"; "inventário inicial por etapa envia etapa e custo"; "quem não vê custos não vê a coluna Custo médio nem o campo de custo"; "custo com três casas é recusado antes de enviar".
- [ ] **Step 2:** `npx vitest run tests/domain-operations.test.ts tests/stock.test.tsx` em `frontend/` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** → PASS; `tests/package-graph.test.ts` verde; `npm run lint` sem issue nova.
- [ ] **Step 5:** commit `Peças 8: a aba Peças do Estoque mostra o saldo por etapa e lança por etapa`.

### Task 9: Excedente e peças do estoque no kanban e na OS

**Files:**
- Modify: `frontend/packages/production/src/domain/execution.ts` (`StepProgress.excess`, `StepProgress.fromStock`, `ReportData.excess`, `excessLost`, `excessTo`), `frontend/packages/production/src/domain/kanban.ts`, `frontend/packages/production/src/domain/intents.ts` (`parseCounts` aceita `quantity + lost + excess + excessLost ≥ 1`), `frontend/packages/production/src/components/Board.tsx`, `frontend/packages/production/src/components/ReportForm.tsx`, `frontend/packages/production/src/components/useExactPlanned.ts` (envia `excess`/`excessLost`), `frontend/packages/production/src/components/ReportHistory.tsx` (histórico mostra "+ N excedente · segue/estoque"), `frontend/packages/production/src/components/OrderConsumption.tsx` (linha "Peças do estoque")
- Create: `frontend/packages/production/src/domain/excess.ts`, `frontend/packages/production/src/components/ExcessChoice.tsx`
- Test: `frontend/tests/domain-production.test.ts`, `frontend/tests/kanban.test.tsx`, `frontend/tests/production.test.tsx`, `frontend/tests/production-intents.test.ts`

**Interfaces:**
- Consumes: `StageProgress.excess`/`fromStock`, `StageCard.excess`, `ExcessDestination`, rota do previsto com `excess` (Tasks 4 a 6), `ConsumptionSummary.stockParts` (Task 6).
- Produces:
  - `splitReport(step: StepProgress, first: boolean, quantity: number, lost: number): { quantity: number; lost: number; excess: number; excessLost: number } | string` — lote primeiro (Decisão 1); devolve a mensagem em português quando não cabe (mesmos textos do servidor).
  - `cardAmount(card)`: `"100"` ou `"100 + 5 excedente"`; `fromStockNote(step)`: `"5 do estoque"` ou vazio (texto montado no front, `screenTextStaysOutOfTheBack`).
  - `ReportForm`: na primeira etapa o máximo deixa de ser o saldo (aceita excedente até o lote); com `excess > 0` fora da última etapa, `ExcessChoice` pergunta "O excedente de N peças segue para a próxima etapa ou vai para o estoque?" com **Segue para {próxima etapa}** e **Vai para o estoque**; sem escolha, não envia. Na última etapa: "O excedente de N peças vai para o estoque como peça pronta."
  - Aba Consumo: linha "Peças do estoque" com a quantidade e, quando o servidor manda, o R$ (a tela só mostra; a conta é do servidor).
  - `Board.tsx`, `StageWork.tsx`, `OrderDetail.tsx` só chamam (limite de 200 linhas).

- [ ] **Step 1: Testes que falham**:
  - `domain-production.test.ts`: "aponta o lote antes do excedente"; "na primeira etapa o que passa do lote é excedente até o lote"; "cartão mostra 100 + 5 excedente"; "peças do estoque aparecem como do estoque".
  - `kanban.test.tsx`: "apontar excedente fora da última etapa pergunta se segue ou vai para o estoque e envia a escolha"; "na última etapa o excedente vai para o estoque sem perguntar"; "o cartão da etapa seguinte mostra 5 do estoque"; "o previsto exato pede o material do excedente".
  - `production.test.tsx`: "a aba Consumo mostra as peças do estoque e o R$ só para quem vê custos".
  - `production-intents.test.ts`: "apontamento só de excedente entra na fila offline".
- [ ] **Step 2:** `npx vitest run tests/domain-production.test.ts tests/kanban.test.tsx tests/production.test.tsx tests/production-intents.test.ts` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** → PASS; `./scripts/verify.ps1 -Stage Fast` → PASS.
- [ ] **Step 5:** commit `Peças 9: o kanban aponta excedente e mostra as peças do estoque`.

### Task 10: Jornadas, documentação, retratos e verificação final do PR do 2b

**Files:**
- Modify: `frontend/e2e/production.spec.ts` (jornada: OS-1 liberada; OS-2 corta 100 + 5 e escolhe "Vai para o estoque"; OS-1 mostra "5 do estoque" na etapa seguinte e Corte com 95; o Estoque mostra "Peça · Corte" zerada e o histórico "Reserva automática para OS"; o estorno do apontamento da OS-2 é recusado com "O excedente deste apontamento já saiu do estoque"), `frontend/e2e/stock.spec.ts` (aba Peças por etapa; o responsável do estoque, sem administração, lança o inventário inicial por etapa; o administrador lança com custo; o teste "peças da Vila Natalina produzidas na OS aparecem no Estoque e o administrador lança o inventário" continua), `frontend/e2e/portrait.spec.ts` e `frontend/e2e/portrait/`
- Modify: `docs/comportamento/estoque.md` (linha "Estoque › Peças": permissão `stock.write` (ou `admin.open`) no lugar de `stock.write` + `admin.open`, com os testes novos de autorização das Tasks 3 e 8; saldo por etapa, campos `stage`/`unitCost`, tipos novos, regras e mensagens das Tasks 2, 3, 5 e 7, fato `StockPartsAllocated`, colunas de `piece_movement`, `PartStockEntries`, `PartDemand`, `StockReservations.reduce`), `docs/comportamento/producao.md` e `docs/comportamento/telas-producao.md` (excedente, pergunta, "do estoque", mensagens da Task 4, custo da entrada, devolução no encerramento, liberação líquida, previsto com excedente), `docs/comportamento/planejamento.md` (capacidade e separação só com pronta; `PartReversalCheck` saiu), `docs/comportamento/custos.md` (`StageHourlyRates`), `docs/glossario.md` (Excedente, Etapa em que a peça parou, Peça do estoque, Reserva automática de peças, Custo médio da peça; "Estoque de peças" ganha a etapa), `erp/app/src/test/resources/contract/system-portrait.txt` e `http-portrait.txt` (`SystemPortraitTest`, `HttpPortraitTest`, diferença revisada, inclusive a permissão nova da rota de movimento de peça), `frontend/packages/access/src/domain/actionLabels.ts` e `PermissionCatalog` só se o rótulo "Lançar estoque" precisar citar peças, `docs/qa/modularizacao/testes.txt`, `graphify-out/` (`graphify update .`)

- [ ] **Step 1:** escreva os passos novos das jornadas e rode `./scripts/verify.ps1 -Stage E2E` pelo painel de Terminal, esperando o `.done` → FAIL nos passos novos.
- [ ] **Step 2:** ajuste o que faltar até PASS.
- [ ] **Step 3:** documente telas, rotas, regras e fatos; atualize os retratos e revise a diferença; `python scripts/behavior_map.py` e `python scripts/inventory.py` → PASS (cada rota com prova, a rota de movimento de peça com a permissão nova e seus testes de 200/403; os comandos com `@Races`).
- [ ] **Step 4:** confira os `-api`: `production-api` ≤ 241, `stock-api` ≤ 201.
- [ ] **Step 5:** `./scripts/verify.ps1 -Stage Fast` e depois `./scripts/verify.ps1 -Stage All -Base origin/master` → PASS; `./gradlew pitest -PmutationThreshold=90` e, em `frontend/`, `npm run mutation`, um de cada vez, sozinhos na máquina → ≥ 90%. Isto fecha só o PR do 2b (o 2a tem PR e verificação próprios); se o 2a já entrou na master, rode depois do rebase sobre ela.
- [ ] **Step 6:** `graphify update .`; commit `Peças 10: jornadas, comportamento, retratos e glossário do estoque de peças`.
