# Etapas do roteiro — plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a etapa do roteiro deixa de ser texto e vira registro (nome, setor, parâmetros), a ficha ganha um roteiro do produto, e o editor permite excluir etapa.

**Architecture:** um tipo `RouteStep` no kernel trafega da ficha (Engenharia) para a publicação, a OS e o kanban (Produção). Os JSON antigos (etapa em texto) continuam legíveis por um desserializador no `ValueJson`; toda gravação usa o formato novo. Na OS, o roteiro do produto vira um trecho a mais depois das peças, com índice de peça `pieces.size`, de modo que saldo, apontamento e kanban reaproveitam a regra das peças.

**Tech Stack:** Kotlin + Spring Boot + Jackson 3 (`tools.jackson`), MySQL/Flyway, React + TypeScript (pacotes npm por contexto), JUnit 5, Vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-08-etapas-do-roteiro-design.md`

## Global Constraints

- Siga `AGENTS.md` e a receita `docs/como-criar-feature.md`. Teste primeiro; regra de negócio no domínio com `@Tag("unit")`.
- Nunca `!!` no Kotlin nem `!` de não nulo no TypeScript; use `checkNotNull` com mensagem.
- Teste de aceite sem `@Autowired` em parâmetro de método de teste.
- Contratos e arquivos até 250 linhas (Kotlin) e 200 linhas (componente do front); separe arquivo novo quando passar.
- Limites com nome; números do SQL com nome (`sqlNumbersHaveNames`).
- Quantidades no `-api` são `Quantity`, nunca `BigDecimal`.
- Nome da etapa: até `Limits.STEP_NAME` (80), `Text.clean(name) == name`, sem repetir no mesmo roteiro.
- Parâmetros por etapa: até `SheetLimits.PARAMETERS = 20`. Tempo: minutos por kit, positivo, até `SheetLimits.MINUTES`, 6 casas. Material: quantidade por kit pelas regras de `fitsMaterialLedger()`. Informativo: texto limpo, 1 a `SheetLimits.INFO = 80` caracteres.
- Roteiro do produto: 0 a `SheetLimits.STEPS` (50) etapas.
- Material pode se repetir entre etapas e com a lista do produto; não se repete dentro de uma etapa nem dentro da lista do produto.
- Ao mudar JSON do domínio: apague `contract/domain-json.txt` e rode `DomainJsonContractTest`; ao mudar rotas/esquemas: atualize `docs/openapi.json` (o `ContractTest` aponta a diferença) e rode `npm run api:types` em `frontend/`.
- Verificação por estágio: `./scripts/verify.ps1 -Stage Fast`, depois `Integration`, depois `E2E` (E2E pelo painel de Terminal, esperando o arquivo `.done`).

## Review Focus

1. **OS criada antes da mudança** (JSON com `steps: ["Corte", ...]`) aberta no kanban, apontada, no histórico e no painel do turno: tudo continua igual. Teste na Tarefa 4.
2. **Ficha antiga com `stageMinutes`** editada e republicada: o tempo continua o mesmo (vira parâmetro "Tempo da etapa" no editor) e o custo não muda. Testes nas Tarefas 2 e 8.
3. **Setor excluído ou de outra fábrica do grupo**: `sectorId` que a fábrica não conhece cai na regra do nome; sem casar, a etapa só aparece para quem vê a fábrica inteira, sem erro. Teste na Tarefa 6.
4. **Roteiro do produto com perda**: kits perdidos na Embalagem não entram no estoque de acabados, e o recebimento para no concluído da última etapa do produto. Teste na Tarefa 5.
5. **Mesmo material em duas etapas e na lista do produto**: a OS reserva a soma; a liberação não reserva duas vezes nem perde uma parte. Teste na Tarefa 2 e na Tarefa 4.

---

### Task 1: Tipo da etapa e leitura dos dois formatos

**Files:**
- Create: `platform/kernel/src/main/kotlin/erp/shared/kernel/Route.kt`
- Modify: `platform/web/src/main/kotlin/erp/shared/web/ValueJson.kt`
- Test: `erp/app/src/test/kotlin/erp/RouteStepJsonTest.kt` (`@Tag("unit")`)

**Interfaces:**
- Produces:
  - `data class RouteStep(val name: String, val sectorId: String? = null, val parameters: List<StepParameter> = emptyList())`
  - `enum class ParameterKind(override val key: String) : Keyed { TIME("time"), MATERIAL("material"), INFO("info") }` (siga o padrão de enum com chave do kernel)
  - `data class StepParameter(val kind: ParameterKind, val name: String, val minutes: BigDecimal? = null, val materialId: UUID? = null, val unitId: UUID? = null, val quantity: BigDecimal? = null, val text: String? = null)`
  - `fun RouteStep.minutes(): BigDecimal` — soma dos `TIME`.
  - `fun RouteStep.materials(): List<StepParameter>` — só os `MATERIAL`.
  - No `ValueJson`: desserializador de `RouteStep` que aceita string (`RouteStep(name)`) ou objeto.

- [ ] **Step 1: Teste que falha** — `readsLegacyStringStepsAndNewRecords`: lê `["Corte",{"name":"Pintura","sectorId":"pintura","parameters":[{"kind":"time","name":"Cura","minutes":4}]}]` como `List<RouteStep>` com o mapper do `ValueJson`; espera `RouteStep("Corte")` e `RouteStep("Pintura","pintura",listOf(StepParameter(TIME,"Cura",minutes=BigDecimal("4"))))`. `writesStepsAsRecords`: escrever `RouteStep("Corte")` gera objeto com `"name":"Corte"`.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.RouteStepJsonTest` → FAIL (tipo inexistente).
- [ ] **Step 3:** crie os tipos e registre o desserializador no módulo do `ValueJson` (mesmo lugar do `keyedEnums()`).
- [ ] **Step 4:** rode o teste → PASS.
- [ ] **Step 5:** commit `Etapas 1: a etapa do roteiro vira registro e lê o formato antigo`.

### Task 2: Ficha com etapas, parâmetros, roteiro do produto e materiais somados

**Files:**
- Modify: `erp/engineering/src/main/kotlin/erp/engineering/domain/Sheet.kt`, `erp/engineering/src/main/kotlin/erp/engineering/domain/Publication.kt`
- Create (se `Sheet.kt` passar de 250 linhas): `erp/engineering/src/main/kotlin/erp/engineering/domain/RouteRules.kt` com a validação de etapa e parâmetro
- Test: `erp/engineering/src/test/kotlin/erp/SheetTest.kt`, `erp/engineering/src/test/kotlin/erp/EngineeringRulesTest.kt`, `erp/engineering/src/test/kotlin/erp/PublishedBodyTest.kt`

**Interfaces:**
- Consumes: `RouteStep`, `StepParameter`, `ParameterKind` (Tarefa 1).
- Produces:
  - `PieceLine.steps: List<RouteStep>` (o resto de `PieceLine` igual; `stageMinutes` continua aceito para fichas antigas).
  - `Sheet(pieces, materials, output, productSteps: List<RouteStep> = emptyList())`.
  - `PieceLine.minutesPerKit(): Map<String, BigDecimal>` = `stageMinutes[name]` (legado) + `step.minutes()`; o corte continua substituindo a etapa de corte.
  - `Sheet.materialTotals(): List<MaterialLine>` — lista do produto + materiais das etapas (peças, depois produto), somados por `materialId`, na ordem da primeira aparição.
  - `Sheet.requireSectors(known: (RouteStep) -> Boolean)` — conflito "Escolha o setor da etapa {nome}" para a primeira etapa sem setor conhecido.
  - `PublicationSnapshot.materials` alinhado a `sheet.materialTotals()`; `PublicationSnapshot.stageMinutes()` inclui `productSteps` (`step.minutes()` por nome).
  - `SheetLimits.PARAMETERS = 20`, `SheetLimits.INFO = 80`.

- [ ] **Step 1: Testes que falham** (em `SheetTest`):
  - `timeParametersAddToTheStageAndCuttingStillWins`: peça com `RouteStep("Solda", parameters=[TIME 4, TIME 1.5])` → `minutesPerKit()["Solda"] == 5.5`; etapa de corte com parâmetros de corte continua com o tempo calculado de hoje.
  - `legacyStageMinutesStillCount`: `PieceLine(steps=[RouteStep("Pintura")], stageMinutes={"Pintura":3})` → 3.
  - `sameMaterialInTwoStepsAndTheProductListIsSummed`: tinta 0.1 na Pintura da peça A, 0.2 na Pintura da peça B, 0.05 na lista do produto → `materialTotals()` tem uma linha de tinta com 0.35.
  - `parameterRules`: rejeita (com mensagem) material repetido dentro da mesma etapa, 21 parâmetros, tempo zero ou negativo, informativo vazio ou com 81 caracteres, material sem quantidade, e etapa do produto com nome repetido.
  - `productStepsFollowTheSameNameRules`.
  - `stepMaterialsJoinReferencesAndTheCycleCheck`: `references()` inclui material e unidade da etapa; `Composition.requireAcyclic` recusa ficha cuja etapa consome a própria saída.
  - `requireSectorsNamesTheFirstStepWithout`.
- [ ] **Step 2:** `./gradlew :erp:engineering:test` → FAIL.
- [ ] **Step 3:** implemente; em `PublicationSnapshot.of`, valide unidade e cadastro de cada linha de `materialTotals()` (mensagem atual "Material {n}: confira a unidade"); atualize os JSON literais de `EngineeringRulesTest:241` e `PublishedBodyTest:22` só se o teste for de escrita (os de leitura continuam com texto, provando o legado).
- [ ] **Step 4:** `./gradlew :erp:engineering:test` → PASS; `./gradlew pitest -PmutationThreshold=90` no módulo continua ≥ 90%.
- [ ] **Step 5:** commit `Etapas 2: a ficha leva parâmetros, roteiro do produto e soma os materiais`.

### Task 3: Publicação, contrato publicado e setores para o editor

**Files:**
- Modify: `erp/engineering-api/src/main/kotlin/erp/engineering/api/EngineeringApi.kt`, `erp/engineering/src/main/kotlin/erp/engineering/application/EngineeringServices.kt`, `erp/engineering/src/main/kotlin/erp/engineering/application/RouteSteps.kt`, `erp/engineering/src/main/kotlin/erp/engineering/domain/Sheet.kt` (`Routing.sectorSteps`), `erp/engineering/src/main/kotlin/erp/engineering/adapters/web/EngineeringControllers.kt`, `docs/openapi.json`, `erp/app/src/test/resources/contract/domain-json.txt`
- Test: `erp/app/src/test/kotlin/erp/EngineeringTest.kt`, `erp/app/src/test/kotlin/erp/UserAdministrationTest.kt:295`

**Interfaces:**
- Consumes: Tarefa 2.
- Produces:
  - `PublishedPiece(name, perKit, steps: List<RouteStep>, partId)`.
  - `ProductionSheet(..., productSteps: List<RouteStep> = emptyList())`; `steps()` = nomes das peças e depois do produto, sem repetir; `materials` vem de `materialTotals()`.
  - `data class RouteSector(val id: String, val name: String)`; `GET /api/units/{plant}/route-steps` devolve `List<RouteSector>` (setores com `productionStep`, ordem pt-BR).
  - Publicar (`POST .../drafts/{id}/publication`) chama `sheet.requireSectors { it.sectorId in ids || resolve(name) != null }` com os setores da fábrica da rota.

- [ ] **Step 1: Testes que falham** em `EngineeringTest`:
  - `publishesStepsWithSectorParametersAndProductRoute`: publica ficha com `Pintura` (setor `pintura`, TIME 2, MATERIAL tinta 0.1) e `productSteps=[Embalagem (setor expedicao)]`; a versão lida traz os registros, `ProductionSheet.stageMinutes["Embalagem"]` e a tinta somada em `materials`.
  - `refusesToPublishAStepWithoutAKnownSector`: etapa "Furação" sem `sectorId` e sem setor com esse nome → 409 "Escolha o setor da etapa Furação".
  - `legacyStepNamedAfterASectorStillPublishes`.
  - Em `UserAdministrationTest:295`: `route-steps` devolve `[{id,name}]`.
  - Em `IndustrialCostingTest`: `costCountsStepTimesProductStepsAndStepMaterials` — a simulação pede R$/hora de "Embalagem", soma o tempo dos parâmetros e o custo da tinta somada das etapas.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.EngineeringTest` → FAIL.
- [ ] **Step 3:** implemente; atualize `docs/openapi.json` e o retrato `domain-json.txt`.
- [ ] **Step 4:** testes → PASS; `ContractTest` e `DomainJsonContractTest` → PASS.
- [ ] **Step 5:** commit `Etapas 3: a ficha publicada leva as etapas novas e o editor recebe os setores`.

### Task 4: OS guarda o roteiro do produto e lê os dois formatos

**Files:**
- Create: `erp/app/src/main/resources/db/erp/V11__production_order_product_steps.sql` (coluna `product_steps longtext NULL CHECK (json_valid(product_steps))` em `production_order`), `erp/app/src/main/resources/db/erp/V12__stage_names_from_records.sql` (recria `production_shift_event`)
- Modify: `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt` (`OrderPiece`), `erp/production/src/main/kotlin/erp/production/domain/ProductionOrder.kt`, `erp/production/src/main/kotlin/erp/production/application/OrderLifecycle.kt:52-58`, `erp/production/src/main/kotlin/erp/production/application/Ports.kt:30`, `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcOrders.kt`, `erp/production/src/main/kotlin/erp/production/adapters/persistence/JdbcStageReports.kt:63-110`, `erp/production-api/.../ProductionApi.kt:213` (`StageLocator`)
- Test: `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`

**Interfaces:**
- Consumes: Tarefa 3 (`ProductionSheet.productSteps`).
- Produces:
  - `OrderPiece(name, perKit, steps: List<RouteStep>, partId)`.
  - `ProductionOrder.productSteps: List<RouteStep>` (copiado na criação, como as peças) e `NewOrder.productSteps`.
  - `fun ProductionOrder.route(pieceIndex: Int): List<RouteStep>?` — peça pelo índice; `pieces.size` é o roteiro do produto (vazio = inexistente); fora disso, nulo.
  - `data class StageRef(val name: String, val sectorId: String?)`; `StageLocator.reportStages(...)` devolve `Map<Pair<UUID,UUID>, StageRef>`.
  - SQL do nome da etapa (histórico, `stageNames` e a visão V7): `coalesce` de `$[i].steps[j].name`, `$[i].steps[j]` (texto antigo) e, quando `piece_index = json_length(pieces)`, `product_steps[j].name`; o setor de `$..sectorId` ou nulo. Dê nome ao trecho repetido numa visão ou função SQL única, sem número solto.

- [ ] **Step 1: Testes que falham** em `ProductionOrderTest`:
  - `ordersCreatedWithTextStepsStillReportAndShowTheirStages`: insere uma OS com `pieces` no formato antigo (texto) direto no banco, aponta, lê histórico (`stage == "Corte"`), kanban e painel do turno.
  - `orderCopiesProductStepsAndSummedMaterials`: ficha com tinta em duas etapas + lista do produto e `Embalagem` no produto → OS com `productSteps` e reserva da soma na liberação.
  - `reportHistoryNamesProductSteps`.
- [ ] **Step 2:** `./gradlew :erp:app:test --tests erp.ProductionOrderTest` → FAIL.
- [ ] **Step 3:** implemente; `stageNames` devolve `StageRef`.
- [ ] **Step 4:** → PASS; `TableOwnershipTest` e `QueryChecks` verdes.
- [ ] **Step 5:** commit `Etapas 4: a OS guarda o roteiro do produto e lê as etapas antigas`.

### Task 5: Saldo, apontamento e kanban com o roteiro do produto

**Files:**
- Modify: `erp/production/src/main/kotlin/erp/production/domain/Routing.kt`, `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt` (`StageProgress`, `PieceProgress`, `StageCard`, `StageTotal`)
- Test: `erp/production/src/test/kotlin/erp/RoutingRulesTest.kt`, `erp/production/src/test/kotlin/erp/ProductionRulesTest.kt`

**Interfaces:**
- Consumes: `ProductionOrder.productSteps`, `route()` (Tarefa 4).
- Produces:
  - `StageProgress` ganha `sectorId: String?` e `parameters: List<StepParameter>`.
  - `PieceProgress` ganha `product: Boolean = false`; o roteiro do produto entra em `Execution.pieces` por último, com `pieceIndex = pieces.size`, `name = productName`, `total = quantity`.
  - `StageCard` ganha `product: Boolean = false`; `StageTotal` ganha `product: Boolean = false`.
  - `RoutingProgress.finished(order, reports)`: com `productSteps`, concluído da última etapa do produto; sem, igual a hoje.
  - `RoutingProgress.columns(board)`: colunas por `(product, name)`, peças antes do produto; com roteiro do produto, a coluna final só recebe os kits da última etapa do produto, e a última etapa da peça não gera cartão final.

- [ ] **Step 1: Testes que falham** em `RoutingRulesTest`:
  - `productRouteReceivesTheKitsThePiecesCompleted`: peça A (perKit 2) e B (perKit 1), lote 10; A conclui 8 e B 5 na última etapa → Limpeza tem 4 disponíveis.
  - `finishedFollowsTheLastProductStepWithLosses`: Limpeza conclui 4, Embalagem conclui 3 e perde 1 → `finished == 3`.
  - `acceptsProductStepReportsWithinBalance` e recusa acima do saldo com a mensagem de hoje.
  - `productColumnsComeAfterPiecesEvenWithTheSameName`: "Pintura" de peça e "Pintura" do produto viram duas colunas, a do produto depois.
  - `finalColumnHoldsOnlyFinishedKitsWhenThereIsAProductRoute`.
  - `sameStepWithDifferentSectorsSharesOneColumn`.
- [ ] **Step 2:** `./gradlew :erp:production:test` → FAIL.
- [ ] **Step 3:** implemente pondo o roteiro do produto como trecho final em `balances()` (recebe `finished` das peças, `perKit = 1`).
- [ ] **Step 4:** → PASS; ajuste `ProductionRulesTest` (`kitReceiptsStopAtWhatTheLastStepFinished` ganha o caso com roteiro do produto); mutação ≥ 90%.
- [ ] **Step 5:** commit `Etapas 5: o roteiro do produto entra no saldo, no apontamento e no kanban`.

### Task 6: Setor gravado na etapa decide visibilidade e apontamento

**Files:**
- Modify: `erp/production-api/src/main/kotlin/erp/production/api/ProductionApi.kt:201` (`StageSectors`), `erp/production/src/main/kotlin/erp/production/domain/StageProjection.kt`, `erp/production/src/main/kotlin/erp/production/application/ProductionVisibility.kt`, `erp/dashboard/src/main/kotlin/erp/dashboard/application/DashboardQueries.kt:163-211`, `erp/dashboard/src/main/kotlin/erp/dashboard/domain/Dashboard.kt:95-98`
- Test: `erp/production/src/test/kotlin/erp/StageProjectionTest.kt`, `erp/dashboard/src/test/kotlin/erp/dashboard/domain/DashboardRulesTest.kt`, `erp/app/src/test/kotlin/erp/ProductionOrderTest.kt`

**Interfaces:**
- Consumes: `StageProgress.sectorId`, `StageRef`, `StageCard` (Tarefas 4 e 5).
- Produces:
  - `StageSectors.resolve(stage: String, sectorId: String? = null): String?` — `sectorId` conhecido na fábrica vence; senão, a regra de hoje pelo nome.
  - `StageSectors.allows(stage, sectorId, allowed)`.
  - `StageProjection` e o painel passam o `sectorId` da etapa em todo ponto que hoje passa só o nome; a coluna do painel aparece se algum cartão dela for de setor permitido, e só com esses cartões.

- [ ] **Step 1: Testes que falham**:
  - `StageProjectionTest.recordedSectorWinsOverTheName`: etapa "Furação" com `sectorId = "usinagem"` aparece e pode ser apontada por quem tem só Usinagem.
  - `StageProjectionTest.unknownSectorFallsBackToTheName` e `...andWithoutMatchOnlyWholePlantSees`.
  - `DashboardRulesTest.columnsShowOnlyCardsOfPermittedSectors`.
  - `ProductionOrderTest.sectorTeamReportsStepsNamedDifferentlyFromTheSector` (integração: operador da Usinagem aponta "Furação" e "Fresa").
- [ ] **Step 2:** `./gradlew :erp:production:test :erp:dashboard:test` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** → PASS; `./scripts/verify.ps1 -Stage Integration` → PASS.
- [ ] **Step 5:** commit `Etapas 6: o setor gravado na etapa decide quem vê e aponta`.

### Task 7: Editor do roteiro na Engenharia

**Files:**
- Modify: `frontend/packages/shared/src/api/schema.d.ts` (`npm run api:types`), `frontend/packages/engineering/src/domain/sheet.ts`, `frontend/packages/engineering/src/domain/cutting.ts`, `frontend/packages/engineering/src/domain/laserPlan.ts`, `frontend/packages/engineering/src/api.ts:9`, `frontend/packages/engineering/src/components/SectorSteps.ts`, `frontend/packages/engineering/src/components/RouteEditor.tsx`, `frontend/packages/engineering/src/components/PieceRouteFields.tsx`, `frontend/packages/engineering/src/components/PublishedSheet.tsx`, a tela da ficha que monta as peças (inclua a seção "Roteiro do produto")
- Create: `frontend/packages/engineering/src/components/StepCard.tsx` (nome, setor, parâmetros, "Excluir etapa"), `frontend/packages/engineering/src/components/StepParameters.tsx`
- Test: `frontend/tests/domain-engineering.test.ts`, `frontend/tests/engineering-editor.test.tsx`

**Interfaces:**
- Consumes: contrato das Tarefas 3 (`RouteSector`, `RouteStep`, `productSteps`).
- Produces:
  - `type RouteStep = components["schemas"]["RouteStep"]`; `Piece.steps: RouteStep[]`; `Draft.productSteps: RouteStep[]`.
  - `normalizeSteps(steps: (string | RouteStep)[], stageMinutes?: Record<string, number>, sectors: RouteSector[]): RouteStep[]` em `sheet.ts` — texto vira registro; `stageMinutes[name]` vira `TIME` "Tempo da etapa"; `sectorId` pelo nome quando casar. `editPublishedSheet` e a abertura de rascunho usam essa função e enviam `stageMinutes` vazio.
  - `SectorSteps` passa a `createContext<RouteSector[]>([])`.
  - Funções de corte recebem `RouteStep[]` e comparam por `name`.

- [ ] **Step 1: Testes que falham**:
  - `domain-engineering.test.ts`: "normaliza etapas antigas, leva o tempo para parâmetro e acha o setor pelo nome"; "material repetido entre etapas soma no total previsto".
  - `engineering-editor.test.tsx`: "Excluir etapa tira a etapa digitada errada do roteiro e da tela"; "a etapa nova pede setor e a ficha só publica com setor"; "inclui parâmetros de tempo, material e informativo e envia no rascunho"; "o roteiro do produto aceita Limpeza e Embalagem depois das peças"; o teste da linha 149 passa a usar `route-steps` com `[{id,name}]`.
- [ ] **Step 2:** `npx vitest run tests/domain-engineering.test.ts tests/engineering-editor.test.tsx` em `frontend/` → FAIL.
- [ ] **Step 3:** implemente; cada componente até 200 linhas.
- [ ] **Step 4:** → PASS; `npm run lint` sem issue nova.
- [ ] **Step 5:** commit `Etapas 7: o editor monta etapas com setor, parâmetros e roteiro do produto`.

### Task 8: Kanban, apontamento e impressão da OS

**Files:**
- Modify: `frontend/packages/production/src/domain/order.ts:33`, `frontend/packages/production/src/domain/execution.ts`, `frontend/packages/production/src/domain/kanban.ts`, `frontend/packages/production/src/components/Board.tsx`, `frontend/packages/production/src/components/StageWork.tsx`, `frontend/packages/production/src/components/OrderPieces.tsx`, `frontend/packages/dashboard/src/components/CurrentSituation.tsx`
- Create: `frontend/packages/production/src/components/StepParametersView.tsx`
- Test: `frontend/tests/domain-production.test.ts`, `frontend/tests/kanban.test.tsx`, `frontend/tests/production.test.tsx`

**Interfaces:**
- Consumes: `StageProgress.parameters`, `PieceProgress.product`, `StageTotal.product` (Tarefa 5).
- Produces:
  - `laneKey` inclui `product`; raias do produto depois das peças; "Concluído" segue o servidor.
  - `plannedMaterial(param, cardQuantity, perKit): number` em `execution.ts` = `quantity × cardQuantity ÷ perKit` (produto: `perKit = 1`); nome e unidade do material vêm de `execution.materials`.

- [ ] **Step 1: Testes que falham**:
  - `domain-production.test.ts`: "raias do produto vêm depois das peças mesmo com o mesmo nome"; "material previsto do cartão segue a quantidade do cartão".
  - `kanban.test.tsx`: "o cartão do produto mostra o nome do produto"; "o apontamento mostra tempo, material previsto e informativos da etapa".
  - `production.test.tsx`: "a OS impressa lista o roteiro do produto depois das peças" e lê etapa antiga em texto.
- [ ] **Step 2:** `npx vitest run tests/domain-production.test.ts tests/kanban.test.tsx tests/production.test.tsx` → FAIL.
- [ ] **Step 3:** implemente.
- [ ] **Step 4:** → PASS; `./scripts/verify.ps1 -Stage Fast` → PASS.
- [ ] **Step 5:** commit `Etapas 8: o kanban mostra o roteiro do produto e os parâmetros da etapa`.

### Task 9: Jornada, documentação e verificação final

**Files:**
- Modify: `frontend/e2e/engineering.spec.ts` (jornada: etapa com setor e parâmetros, exclusão, roteiro do produto, publicação); `frontend/e2e/production.spec.ts` (aponta Limpeza e Embalagem e recebe os kits); helpers de e2e que postam `steps: [...]` continuam em texto (provam o legado); `docs/comportamento/engenharia.md`, `docs/comportamento/telas-producao.md`, `docs/glossario.md` (Etapa, Parâmetro da etapa, Roteiro do produto, Setor da etapa); retratos (`SystemPortraitTest`, `HttpPortraitTest`, `frontend/e2e/portrait`).

- [ ] **Step 1:** escreva os passos novos das jornadas e rode `./scripts/verify.ps1 -Stage E2E` pelo painel de Terminal → FAIL nos passos novos.
- [ ] **Step 2:** ajuste o que faltar até PASS.
- [ ] **Step 3:** documente telas, rotas e regras novas; `python scripts/behavior_map.py` e `python scripts/inventory.py` → PASS.
- [ ] **Step 4:** `./scripts/verify.ps1` completo → PASS; `./gradlew pitest -PmutationThreshold=90` e `npm run mutation` (um de cada vez) ≥ 90%.
- [ ] **Step 5:** commit `Etapas 9: jornadas, comportamento e glossário das etapas novas`.
