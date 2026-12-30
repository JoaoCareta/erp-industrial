# Plano: estoque de peças no Estoque

> **Registro.** Este plano já foi executado ou substituído, e os nomes de classe e de arquivo são os da época. O que o ERP faz hoje está no [mapa de comportamento](comportamento/), e as decisões que valem, nos [ADRs](adr/README.md); onde este texto disser outra coisa, valem eles.

> **Para quem executa:** use `superpowers:subagent-driven-development` (recomendado) ou `superpowers:executing-plans`, tarefa por tarefa. Os passos usam caixas (`- [ ]`).

**Objetivo:** o Estoque ganha a aba **Peças**. Quem tem acesso ao Estoque vê quantas peças de cada kit (por exemplo, as da Vila Natalina 2) estão em estoque, reservadas e livres, e de onde veio esse saldo. Só administradores lançam movimentos.

**Arquitetura:** o estoque de peças passa do Planejamento para o Estoque. O Estoque fica com os movimentos manuais e já guarda as separações e a trava da conta da peça (`piece_account`). As peças concluídas vêm da Produção por um SPI na `stock-api` ([ADR 0002](adr/0002-spi-na-api-do-consumidor.md)). O Planejamento passa a ler o saldo pela `stock-api`, do mesmo jeito que já lê as separações.

**Base:** branch `feature/estoque-de-pecas`, criada da `fix/volta-ao-10` em 027d728 (07/12/2026). Os nomes e as linhas citados valem nesse commit.

---

## Decisões

**Do usuário (07/12/2026):**
1. Todo mundo com `stock.open` consulta.
2. **Só administradores lançam** (`admin.open`, a mesma regra do custo do inventário inicial). Ninguém mais lança movimento de peça, nem pelo Planejamento.
3. **O Estoque vira dono do estoque de peças.**
   - Descartado: o Estoque ler por contrato, com o Planejamento como dono. Cada lançamento ficaria dividido entre dois contextos.
   - Descartado: a aba ler a rota do Planejamento. Quem tem só o Estoque receberia 403.

**Minhas, para conferir na leitura:**
- A peça entra no saldo sozinha quando passa pela última etapa do roteiro de uma OS de montagem. É a regra de hoje, `ProductionOrder.completedParts`, e não muda.
- A separação para montagem continua no Planejamento, com `planning.write`. O rótulo dessa permissão muda de "Movimentar peças" para "Separar peças para montagem".
- O Planejamento perde o formulário "Movimentar peças" e a lista de movimentos. A capacidade de montagem continua igual.
- Os lançamentos continuam os de hoje: Inventário inicial, Reserva, Liberar reserva, Montagem, Montar peças reservadas, Perda confirmada e Estorno.
- A lista mostra as peças ativas e também as inativas que têm saldo na fábrica, como já acontece com produto desativado que tem conta de acabados.
- "Usada em" vem da última versão publicada de cada produto. Ficha com `output` (subproduto) fica de fora.
- O filtro do histórico por até `SHEET_LINES` peças (`requireHistoryFilter`) sai, porque o histórico passa a ser de uma peça só.

## Como fica a tela

```
Estoque   [Matéria-prima] [Subprodutos] [Produtos] [Peças]

Produto: [Vila Natalina 2 ▾]          (padrão: Todos os produtos)

 Peça               Em estoque   Reservadas   Livres
 Chalé A Branca            120           20      100   [Ver]
 Casinha Branca            250           40      210   [Ver]

Chalé A Branca
  Produzidas nas OS 300 · Inventário e ajustes 20 · Usadas na montagem 200
  Em estoque 120 · Reservadas 20 · Livres 100
  Usada em: Vila Natalina 2 (1 por kit) · Vila Natalina 1 (2 por kit)
  Histórico: Inventário inicial · 20 · Contagem de 05/12    [Estornar movimento]   ← só administrador
  [Lançar movimento]: Operação · Quantidade de peças · Motivo                     ← só administrador
```

Conta de cada peça: em estoque = produzidas + inventário e ajustes − usadas na montagem; livres = em estoque − reservadas. Reservadas = reserva manual + separações em aberto.

## Restrições globais

- **Só depois do merge da `fix/volta-ao-10`**, porque aquele plano proíbe mudança visível. Antes da Tarefa 1:
  - rebase no master;
  - `git grep -n "PartMoveService\|PieceMovements\|completedParts\|PartBalance\|PLANNING_WRITE"` para conferir os nomes deste plano.
- **Um PR**, com um commit por tarefa e cada commit verde. Auto merge com merge commit (memória `pr-com-auto-merge`).
- **Padrão 10/10 do `AGENTS.md`:**
  - teste antes do código;
  - recusa só no `domain`, com `@Tag("unit")` e 90% de mutação;
  - até 250 linhas por arquivo Kotlin e 200 no front;
  - nunca `!!`;
  - nada de `NOSONAR` nem `eslint-disable`;
  - toda rota de comando com teste `@Tag("concurrency")` e `@Races`.
- **Sem migração.** A `piece_movement` só troca de dono no `TableOwnershipTest` e continua `GROWS`.
- **Cada tarefa atualiza, no mesmo commit, o que ela muda:**
  - `docs/openapi.json` e `npm run api:types`;
  - `erp/app/src/test/resources/contract/{http-portrait,system-portrait,domain-json}.txt`;
  - `docs/comportamento/*.md`;
  - `docs/qa/modularizacao/testes.txt`, a cada teste movido ou renomeado (`scripts/inventory.py`).
- **Estágios do `verify.ps1`:** um de cada vez. E2E e Operations rodam no painel de Terminal.
- **Plano da composição por peça** (`feature/composicao-por-peca`): os dois são independentes, e quem chegar depois faz o rebase.
  - Lá, a Fase 3.8 ("Produtos pai" vira "Usado em") pode reaproveitar o `partUses` deste plano.
  - Os dois planos reservam um ADR: cada um usa o próximo número livre.

## Foco de revisão

Casos que a pessoa vai encontrar e que nenhuma regra acima cobre sozinha. Cada um tem teste na tarefa dona:

1. **Peça desativada com saldo** continua na lista e no detalhe. Peça desativada sem saldo some. Prova: Tarefa 2, `listsEveryActivePartAndThoseWithStock`.
2. **OS antiga, sem `partId` nas linhas,** continua contando as peças concluídas no Estoque. Prova: Tarefa 1, `legacyOrderRecoversPieceIdentityFromFrozenVersion` lê o saldo pela rota nova.
3. **Lançamento do administrador e separação disputando a última peça livre:** um passa e o outro recebe 409. Prova: Tarefa 1, `aMoveAndASeparationCannotTakeTheLastFreePartTwice`.
4. **Peça usada em duas fichas** aparece nos dois produtos, só pela versão vigente. Prova: Tarefa 2, `partUsesKeepTheLatestVersionOfEachProduct`.
5. **Quem tem `stock.write` ou `planning.write` sem `admin.open`** não lança, e quem tem só `stock.open` consulta. Prova: Tarefa 1, `onlyAdministratorsMovePartsAndStockReadersSeeThem`.

---

## Tarefa 1: o Estoque passa a ser dono do estoque de peças

Muda o dono, a rota de lançamento (agora só para administradores) e a leitura do histórico. O Planejamento perde o formulário e a lista. A aba nova do Estoque vem na Tarefa 3, então entre os dois commits não há tela de lançamento.

**Arquivos:**
- **Criar** `erp/stock-api/src/main/kotlin/erp/stock/api/PartStockApi.kt`. O `StockApi.kt` já tem 220 linhas.
- **Dividir** `erp/planning/src/main/kotlin/erp/planning/domain/Parts.kt`:
  - saldo e livro-razão (`PartMoveKind`, `PartEvent`, `PartEntry`, `PartMove`, `PartLedger`, `MOVE_CONFLICT`, `counted`) vão para `erp/stock/src/main/kotlin/erp/stock/domain/Parts.kt`;
  - a capacidade (`PartCapacity`, `Capacity`, `KitPart`, `capacity`) fica em `erp/planning/.../domain/Capacity.kt`;
  - `requireHistoryFilter` é apagado.
- **Mover (`git mv`):**
  - `erp/planning/.../application/PartMoveService.kt` → `erp/stock/src/main/kotlin/erp/stock/application/PartStockService.kt`;
  - `erp/planning/.../adapters/persistence/JdbcPieceMovements.kt` → `erp/stock/src/main/kotlin/erp/stock/adapters/persistence/JdbcPieceMovements.kt`.
- **Criar** `erp/stock/src/main/kotlin/erp/stock/adapters/web/PartStockController.kt`. O `StockController.kt` é das rotas de material.
- **Modificar, Planejamento:**
  - `PlanningServices.kt:29-41,64-65`: sai a interface `PieceMovements`, e `balances` delega a `PartStock`;
  - `SeparationServices.kt:38,65`;
  - `PlanningController.kt`: saem `GET /movements` e `PUT /movements/{key}`;
  - `erp/planning-api/.../`: sai `PartMoved`.
- **Modificar, Produção:**
  - `erp/production-api/.../ProductionApi.kt:176-178`: sai `completedParts` de `ProductionOrders`;
  - `erp/production/.../application/OrderService.kt:47-57`: passa a implementar `CompletedParts`.
- **Modificar, permissões e porta:**
  - `erp/stock/.../application/Ports.kt`: recebe a porta `PieceMovements`;
  - `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt:57`: `piece_movement` passa para `stock`;
  - `platform/access/src/main/kotlin/erp/access/domain/PermissionCatalog.kt:65` e `frontend/packages/access/src/domain/actionLabels.ts:22`: o rótulo passa a "Separar peças para montagem".
- **Front do Planejamento:**
  - apagar `frontend/packages/planning/src/components/PieceMovements.tsx`;
  - `git mv frontend/packages/planning/src/domain/pieceMovements.ts frontend/packages/stock/src/domain/partMovements.ts`;
  - em `planning/src/api.ts`, saem `movements` e `movePieces`;
  - em `PlanningPage.tsx`, saem as linhas 8, 66 e 69, e o que ficar sem uso (`movesRevision`, `partsOf`).
- **Testes:**
  - criar `erp/stock/src/test/kotlin/erp/stock/domain/PartStockRulesTest.kt` e `erp/app/src/test/kotlin/erp/PartStockTest.kt`;
  - modificar `PlanningRulesTest.kt`, de onde saem os testes de peças listados em 1.1 (`capacityIsLimitedByTheScarcestPart` e os de separação e reposição ficam), `ProductionOrderTest.kt` (1567, 2577, 2919 e quem usa `planning/movements`), `StockLedgerRegressionTest.kt:196`, `CommandRacesTest.kt:337-360`, `PortContractTest`, `frontend/e2e/assembly.spec.ts:55`, `frontend/tests/industrial.test.tsx:255` (e o teste "planejamento exige OS para simular, explica o movimento…") e `frontend/tests/domain-operations.test.ts:28`.

**Interfaces que esta tarefa produz:**

```kotlin
// erp/stock-api/.../PartStockApi.kt
/** Saldo de uma peça na fábrica: físico e a parte reservada (manual mais separações em aberto). */
data class PartBalance(val physical: Long = 0, val reserved: Long = 0) { val free: Long get() = physical - reserved }

/** Implementado pela Produção: peças que passaram pela última etapa do roteiro, por peça cadastrada. */
fun interface CompletedParts { fun completed(group: GroupId, plant: PlantId): Map<UUID, Long> }

/** Saldo de peças lido pelo Planejamento para a capacidade e a separação; com [parts], só o delas. */
fun interface PartStock { fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance> }

/** Um lançamento manual alterou o saldo ou a reserva de uma peça. */
data class PartMoved(override val plant: PlantId, val partId: UUID) : PlantEvent
```

```kotlin
// erp/stock/.../domain/Parts.kt: as regras de PartBalance.of/all saem do companion e viram
object PartBalances {
    fun of(completed: Long?, manual: PartBalance?, used: Long?, separating: Long?): PartBalance
    fun all(completed: Map<UUID, Long>, manual: Map<UUID, PartBalance>, separations: Map<UUID, AssemblyEffect>, parts: Set<UUID>?): Map<UUID, PartBalance>
}
/** Saldo de uma peça com a origem do físico e uma página do histórico de lançamentos. */
data class PartDetail(
    val partId: UUID, val code: String, val name: String,
    val produced: Long, val adjusted: Long, val assembled: Long,
    val physical: Long, val reserved: Long, val free: Long,
    val history: Page<PartEntry>,
)
```

```kotlin
// erp/stock/.../application/Ports.kt: a porta muda de módulo, agora com uma peça por página
interface PieceMovements {
    fun forMove(plant: PlantId, id: UUID, part: UUID): List<PartEvent>
    fun page(plant: PlantId, part: UUID, cursor: String?): Page<PartEntry>
    fun totals(plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>
    fun insert(plant: PlantId, event: PartEvent, actor: Actor)
}

// erp/stock/.../application/PartStockService.kt
@Service class PartStockService(...) : PartStock {
    override fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>?): Map<UUID, PartBalance>
    fun detail(group: GroupId, plant: PlantId, part: UUID, cursor: String?): PartDetail  // readOnly, REPEATABLE_READ
    fun move(group: GroupId, plant: PlantId, part: UUID, move: PartMove, actor: Actor): PartDetail  // READ_COMMITTED
}
```

`move`, nesta ordem:
1. `catalog.part`: uma peça de fora do grupo recebe 404 "Cadastro ausente".
2. Trava `piece_account` com o `lockParts` do Estoque.
3. Lê o saldo e chama o `PartLedger`.
4. Grava, publica `PartMoved` só quando grava e devolve `detail(…, cursor = null)`.

Na repetição com a mesma chave, devolve o detalhe sem gravar nem publicar.

**Rotas** (`@UnitRoutes(UnitModule.STOCK)`, base `/api/units/{plant}/stock/parts`):

| Rota | Autorização | Corpo / resposta |
|---|---|---|
| `GET /{partId}?after=` | `@RequiresAction(Permission.STOCK_OPEN)`, como `GET /stock/materials/{id}` | `PartDetail` |
| `PUT /{partId}/movements/{key}` | `@ScopedProjection` + `@RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)`, como `opening-cost` | `{kind, quantity, reason, origin?}` com a validação de hoje (`integerAtLeast(1)` e `Reason.of`); devolve `PartDetail` |

Saem `GET` e `PUT /api/units/{plant}/planning/movements…`.

- [ ] **1.1 Testes que falham.**
  - **`PartStockRulesTest`** (`@Tag("unit")`):
    - move do `PlanningRulesTest`, com o mesmo nome, `aPartBalanceAddsTheRoutingAndManualMovesAndTakesWhatSeparationsUsed`, `theBalancesJoinEveryReading`, `movesApplyTheirEffectWithinFreeAndManualReserve`, `replaysAndReversalsAreExact`, `partHistoryTravelsWithEachEffectAndTheReversalMark` e `pieceMovesExplainWhichBalanceIsMissing`, trocando `PartBalance.of/all` por `PartBalances.of/all`;
    - apaga `theHistoryFiltersUpToTheLinesOfASheet`.
  - **`PartStockTest`** (integração, na fábrica e na Vila Natalina dos testes de Produção):
    - `onlyAdministratorsMovePartsAndStockReadersSeeThem`:
      - `PUT …/stock/parts/{chalé}/movements/{key}` com `{kind:"opening", quantity:20, reason:"Contagem"}` recebe 403 para quem tem `stock.open`+`stock.write` sem `admin.open`;
      - recebe 403 para quem tem `planning.open`+`planning.write`;
      - recebe 200 para o administrador, com `physical == 20` e `free == 20`;
      - `GET …/stock/parts/{chalé}` como leitor só com `stock.open` recebe 200 com `physical == 20`.
    - `aPartDetailSplitsProducedAdjustedAndAssembled`:
      - preparação: 30 Chalés apontados na última etapa de uma OS de montagem, inventário inicial de 20 e uma separação de 10 kits (1 Chalé por kit);
      - espera `produced == 30`, `adjusted == 20`, `physical == 50`, `reserved == 10` e `free == 40`.
    - `historyIsPagedAndMarksReversals`: vem de `ProductionOrderTest#partHistoryIsPagedFilteredAndMarksReversals`, agora por peça e sem o filtro.
    - `replayingAMoveAnswersTheSameAndPublishesOnce(events)`: a mesma chave duas vezes dá dois 200 iguais e um único `PartMoved`.
  - **`CommandRacesTest`:**
    - `rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce` passa a usar `PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}` como administrador;
    - novo `aMoveAndASeparationCannotTakeTheLastFreePartTwice`: `@Races` da rota acima e de `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}`. Com 1 peça livre, a separação de 1 kit e a `assembly` de 1 peça dão `[200, 409]`.
  - **`ProductionOrderTest`:**
    - `legacyOrderRecoversPieceIdentityFromFrozenVersion` passa a ler `GET …/stock/parts/{part}` e espera `produced` igual ao que lê hoje;
    - `pieceMovementsProtectHeldStockAndTraceReversals` e os outros que lançam por `planning/movements` trocam de rota e de usuário (administrador).
- [ ] **1.2** Rodar `./gradlew :erp:stock:test`. Esperado: FAIL, porque `PartBalances` não existe.
- [ ] **1.3 Implementar.** A ordem dos passos:
  1. o contrato;
  2. a Produção implementa `CompletedParts` (`completed` = o corpo atual de `completedParts`) e sai o método de `ProductionOrders`;
  3. o `git mv` do domínio, do serviço e da persistência, com `page` por peça;
  4. o `PartStockController`;
  5. o Planejamento injeta `PartStock`, e `PartPlanning.balances` vira `parts.balances(group, plant, parts)`. `capacity`, `assembly` e `SeparationServices` não mudam de regra;
  6. a dependência `:erp:production-api` do Planejamento continua, porque as separações usam `ProductionOrders`;
  7. o `TableOwnershipTest` (se `planning` ficar sem tabela, a entrada sai do mapa ou fica `emptySet()`, como o teste aceitar) e os rótulos;
  8. o front do Planejamento.
- [ ] **1.4 Contratos e documentos desta tarefa:**
  - `openapi.json` (duas rotas saem e duas entram) e `npm run api:types`;
  - `PortContractTest` com `CompletedParts` e `PartStock`;
  - `domain-json.txt`, `http-portrait.txt` e `system-portrait.txt`;
  - `testes.txt`;
  - `docs/comportamento/estoque.md`: rotas, as regras de peças que vêm do planejamento e o fato `PartMoved`;
  - `docs/comportamento/planejamento.md`: saem as linhas 18-20, 31-32, 46, 51 e 67, e a linha 53 passa a citar `PartStock`;
  - `docs/comportamento/acesso.md:115` e `docs/comportamento/producao.md`, onde cita `completedParts`.
- [ ] **1.5 Verificar:**
  - `./gradlew :erp:stock:test :erp:planning:test :erp:production:test`;
  - `./scripts/verify.ps1 -Stage Fast`;
  - `./scripts/verify.ps1 -Stage Integration`.

  Esperado: tudo verde, e o retrato HTTP só muda nas quatro rotas.
- [ ] **1.6 Commit** "Estoque de peças, 1: o Estoque passa a ser dono do estoque de peças".

## Tarefa 2: a lista de peças mostra o saldo e onde cada peça é usada

**Arquivos:**
- **Modificar** `erp/engineering-api/.../EngineeringApi.kt`, em `StockCatalog`, perto da linha 84, e `erp/engineering/.../application/EngineeringServices.kt:266`, ao lado de `finishedProducts`.
- **Modificar** `erp/stock/.../domain/Parts.kt`. Passando de 250 linhas, criar `PartUses.kt` ao lado.
- **Modificar** `PartStockService.kt` e `PartStockController.kt`.
- **Testes:** `PartStockRulesTest` e `PartStockTest`.

**Interfaces:**

```kotlin
// StockCatalog (engineering-api)
/** Peças ativas do grupo, mais as de [accounts], ativas ou não. */
fun parts(group: GroupId, accounts: Set<UUID>): List<StockItemReference>

// erp/stock/.../domain
/** Produto cuja ficha vigente usa a peça, com quantas entram num kit. */
data class PartUse(val productId: UUID, val productName: String, val perKit: Int)
/** Por peça: a última versão de cada produto, sem fichas com `output` nem linhas sem `partId`, ordenado pelo nome do produto. */
fun partUses(sheets: List<ProductionSheet>): Map<UUID, List<PartUse>>
/** Linha da aba Peças. */
data class PartStockRow(val partId: UUID, val code: String, val name: String, val physical: Long, val reserved: Long, val free: Long, val usedIn: List<PartUse>)
// PartDetail ganha `val usedIn: List<PartUse>`.

// PartStockService
fun list(group: GroupId, plant: PlantId): List<PartStockRow>  // readOnly, REPEATABLE_READ, ordenada por nome e depois id
```

`list`, cada leitura uma vez:
1. `balances(group, plant)`;
2. `catalog.parts(group, balances.keys)`;
3. `sheets.sheets(group)` (`ProductionCatalog`);
4. `partUses`.

Nada de leitura por peça: o `QueryChecks` reprova.

Rota: `GET /api/units/{plant}/stock/parts`, `@RequiresAction(Permission.STOCK_OPEN)`, devolve `List<PartStockRow>`. O catálogo é `BOUNDED`, por isso a rota não pagina, como `GET /stock/materials`.

- [ ] **2.1 Testes que falham.**
  - **`PartStockRulesTest.partUsesKeepTheLatestVersionOfEachProduct`**, com as fichas:
    - Vila Natalina 1 v1 (Chalé 2);
    - Vila Natalina 1 v2 (Chalé 1, Casinha 2);
    - Vila Natalina 2 v1 (Chalé 1);
    - uma ficha de subproduto (`output`) com Chalé;
    - uma linha antiga sem `partId`.

    Espera `partUses[chalé] == [PartUse(vila1, "Vila Natalina 1", 1), PartUse(vila2, "Vila Natalina 2", 1)]`, `partUses[casinha] == [PartUse(vila1, "Vila Natalina 1", 2)]` e nenhuma outra chave.
  - **`PartStockTest.listsEveryActivePartAndThoseWithStock`:**
    - peça ativa sem movimento aparece com `physical == 0`;
    - peça desativada com inventário de 5 aparece com `physical == 5`;
    - peça desativada sem saldo não aparece;
    - o Chalé traz `usedIn == [{productName:"Vila Natalina 2", perKit:1}]`.
  - **`PartStockTest.aPartDetailSplitsProducedAdjustedAndAssembled`** passa a conferir também `usedIn`.
- [ ] **2.2** Rodar `./gradlew :erp:stock:test`. Esperado: FAIL, porque `partUses` não existe.
- [ ] **2.3 Implementar** `StockCatalog.parts`, que lê do mesmo jeito que `finishedProducts` com `Kind.PART`, depois `partUses`, `list` e a rota.
- [ ] **2.4 Contratos e documentos desta tarefa:** `openapi.json` e `api:types`, `PortContractTest` (`StockCatalog.parts`), `domain-json.txt`, `http-portrait.txt`, `testes.txt` e a linha da rota em `docs/comportamento/estoque.md`.
- [ ] **2.5 Verificar:** `./gradlew :erp:stock:test :erp:engineering:test`, depois os estágios `Fast` e `Integration`. Esperado: verde.
- [ ] **2.6 Commit** "Estoque de peças, 2: a lista de peças mostra o saldo e onde cada uma é usada".

## Tarefa 3: aba Peças no Estoque

**Arquivos:**
- **Modificar** em `frontend/packages/stock/src/`:
  - `domain/movements.ts`: `StockCategory` ganha `"part"`;
  - `domain/categories.ts`:
    - `"part"` entra por último em `stockCategories`;
    - rótulos "Peças" e "Peça";
    - `relationLabels.part = ["Usada nos produtos", "Nenhuma ficha vigente usa esta peça."]`;
  - `api.ts`: `parts`, `part(id)` e `movePart`;
  - `components/StockPage.tsx`:
    - a aba `part` lê `stockPaths.parts` e mostra a `PartTable` no lugar do `ItemPicker`;
    - `registrationKinds.part = "part"`, e `registeredTab` reconhece `kind === "part"`.
- **Criar:**
  - `components/PartTable.tsx`: filtro **Produto** ("Todos os produtos", depois cada produto de algum `usedIn`), a tabela Peça / Em estoque / Reservadas / Livres e o botão **Ver**, que escolhe a peça;
  - `components/PartStock.tsx`: a origem do saldo, os totais, "Usada em", o histórico paginado (`usePagedRead`) e **Estornar movimento** só com `usePermission("admin.open")`;
  - `components/PartMovementForm.tsx`: o `EntryForm` de hoje com `command="stock.parts"`, rótulo "Lançar movimento" e campos Operação, Quantidade de peças e Motivo, com a prévia de `describeMove` e `currentPlace` (`domain/partMovements.ts`). Só aparece com `admin.open`.
- **Teste:** `frontend/tests/stock.test.tsx`, mais os testes de navegação de abas que contam três abas.

**Interfaces:**

```ts
// api.ts
export const movePart = (api: ApiClient, partId: string, key: string, body: PartMoveBody) =>
  api<PartDetail>(urlPath("stock", "parts", partId, "movements", key), "PUT", body);
```

Os tipos `PartStockRow` e `PartDetail` vêm de `schema.d.ts`, gerado nas Tarefas 1 e 2.

- [ ] **3.1 Testes que falham** em `stock.test.tsx`:
  - **"aba Peças filtra pelo produto e mostra em estoque, reservadas e livres":**
    - dados: Chalé e Casinha usados na Vila Natalina 2 e Roda usada no Carrinho;
    - com "Vila Natalina 2" escolhida, só Chalé e Casinha aparecem;
    - a linha do Chalé mostra 120, 20 e 100.
  - **"administrador lança e estorna peças; quem não é administrador só consulta":**
    - com `admin.open`, "Lançar movimento" envia `PUT stock/parts/{chalé}/movements/{uuid}` com `{kind:"opening", quantity:20, reason:"Contagem"}`;
    - "Estornar movimento" envia `kind:"reversal"` com `origin`;
    - com `stock.write` e sem `admin.open`, nenhum dos dois botões aparece.
  - **As setas e Home/End** passam a percorrer quatro abas, e End cai em "Peças".
- [ ] **3.2** Rodar `cd frontend; npx vitest run tests/stock.test.tsx`. Esperado: FAIL.
- [ ] **3.3 Implementar** os três componentes e as mudanças acima, com no máximo 200 linhas por arquivo.
- [ ] **3.4 Verificar:** `cd frontend; npm run lint; npm run typecheck; npm test`, depois `npm run mutation`, sozinho na máquina, porque o domínio do front mudou. Esperado: verde e mutação ≥ 90%.
- [ ] **3.5 Documentos:** as linhas da aba Peças na tabela "Telas e ações" de `docs/comportamento/estoque.md`, cada uma com a sua prova, e `python scripts/behavior_map.py` verde.
- [ ] **3.6 Commit** "Estoque de peças, 3: aba Peças no Estoque".

## Tarefa 4: jornada, ADR e fechamento

- [ ] **4.1 E2E em `frontend/e2e/stock.spec.ts`:** "peças da Vila Natalina produzidas na OS aparecem no Estoque e o administrador lança o inventário".
  - Reusa o `prepareVillage` de `production.spec.ts:11`. Se ele não for exportado, mover para um arquivo de apoio do `e2e/`.
  - Passos:
    1. OS da Vila Natalina 2;
    2. apontar 10 Chalés na última etapa;
    3. Estoque › Peças › Produto "Vila Natalina 2";
    4. o Chalé mostra 10 em estoque;
    5. Ver › Lançar movimento: Inventário inicial, 5;
    6. o Chalé passa a 15.
- [ ] **4.2 Retrato das telas:** atualizar o `frontend/e2e/portrait.spec.ts` com a aba nova e revisar a diferença.
- [ ] **4.3 ADR** `docs/adr/00NN-estoque-de-pecas-no-estoque.md`, no próximo número livre:
  - o Estoque é dono do saldo e dos lançamentos de peças;
  - a Produção informa as peças concluídas por `CompletedParts`;
  - o Planejamento lê por `PartStock`;
  - só `admin.open` lança.

  Também entra no índice `docs/adr/README.md`.
- [ ] **4.4 Glossário:**
  - a linha 28 passa para Stock (`PartMove`, `PartLedger`, `PartStockService`);
  - termos novos "Estoque de peças" (`PartStock`, `PartStockRow`) e "Usada em" (`PartUse`).
- [ ] **4.5 Grafo:** `graphify update .` e commit de `graphify-out/`.
- [ ] **4.6 Verificação completa,** um estágio de cada vez:
  - `./scripts/verify.ps1 -Stage Fast`;
  - `-Stage Integration`;
  - `-Stage E2E` e `-Stage Operations`, no painel de Terminal;
  - `python scripts/inventory.py`.

  Esperado: tudo verde e nenhum teste sumido nem pulado.
- [ ] **4.7 Commit** "Estoque de peças, 4: jornada, ADR e grafo". Abrir o PR pelo template, com auto merge e merge commit. O deploy fica com o usuário, depois do merge.

## Ordem e tamanho

| Tarefa | Tamanho | Depende de |
|---|---|---|
| 1. Mudança de dono e lançamento só de administrador | G | merge da `fix/volta-ao-10` |
| 2. Lista com "Usada em" | P | 1 |
| 3. Aba Peças | M | 1 e 2 (tipos gerados) |
| 4. Jornada, ADR e fechamento | P | 3 |
