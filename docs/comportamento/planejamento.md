# Planejamento

Capacidade de montagem por ficha publicada (com o saldo de peças do Estoque, ver [estoque](estoque.md)), separação de peças para OS de montagem, resumo semanal de consumo e simulação de reposição de matéria-prima. Código: `erp/planning/src/main/kotlin/erp/planning/**` e `frontend/packages/planning/src/**`.

A interface testa `planning.write` e, para a reposição, `stock.unit` (conta gerenciada) ou `stock.read` (concessão antiga, traduzida para `stock.open`).

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|
| Planejamento | Carrega o seletor **Ficha publicada** | `GET /api/units/{plant}/planning/products` | `planning.open` | `industrial.test.tsx › planejamento mostra o gargalo e simula reposição`; `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| Planejamento | Escolhe a ficha (ou chega pelo Painel com produto e versão): **Capacidade de montagem**, **Componente limitante** e tabela Componente/Reservadas/Livres; o componente com físico ou livre negativo traz o aviso "Saldo negativo em {peças}. Confira as conferências, as separações e as perdas." | `GET /api/units/{plant}/planning/products/{product}/versions/{version}/capacity` | `planning.open` | `industrial.test.tsx › planejamento mostra o gargalo e simula reposição`; `planning.test.tsx › o componente com saldo negativo traz o aviso no detalhe da montagem`; `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS` |
| Planejamento | Ficha aberta por link que não existe (produto ou versão): o motivo do servidor ("Ficha publicada ausente"; id malformado, "Dados inválidos") aparece junto de **Ficha publicada**, e o resto da tela continua, sem "Tentar novamente" | `GET /api/units/{plant}/planning/products/{product}/versions/{version}/capacity` | `planning.open` | `planning.test.tsx › a ficha aberta por um link que não existe mostra o motivo do servidor, e o Planejamento fica de pé` |
| Planejamento | Carrega o seletor **OS da montagem** ("OS-0000 · N kits a separar") | `GET /api/units/{plant}/planning/products/{product}/versions/{version}/orders` | `planning.open` | `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante`; `industrial.test.tsx › consulta de montagem recupera as OS e permite conferir uma separação cancelada em modo leitura` |
| Planejamento | **Kits para simular** (inteiro de 1 até o teto de 1.000.000 kits; acima dele, "Informe de 1 a 1.000.000 kits.") → **Simular separação** / **Limpar simulação** (cálculo local, sem gravação) | — | `planning.open` | `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante`; `industrial.test.tsx › planejamento exige OS para simular e mostra a reposição antes do resumo`; `planning.test.tsx › Kits para simular vai até o teto de 1.000.000 kits e diz o limite em kits` |
| Planejamento | **Confirmar separação** (kits simulados que cabem na capacidade e na OS) | `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}` | `planning.open` + `planning.write` | `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS`; `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante` |
| Planejamento | **Cancelar separação** (separação ativa com saldo não conferido) | `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation` | `planning.open` + `planning.write` | `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS`; `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante` |
| Planejamento | **Abrir conferências da OS** (navega para a OS; visível com `orders.open`) | — | `orders.open` | `industrial.test.tsx › consulta de montagem recupera as OS e permite conferir uma separação cancelada em modo leitura` |
| Planejamento (Reposição de matéria-prima) | Carrega o seletor **Material** (rota do contexto Estoque) | `GET /api/units/{plant}/stock/materials` (ver [estoque](estoque.md)) | `stock.open` | `industrial.test.tsx › planejamento mostra o gargalo e simula reposição` |
| Planejamento (Reposição de matéria-prima) | **Material**, **De**, **Até**, **Saldo de referência** (Disponível/Físico), **Limite na unidade do material** (com vírgula, a 3ª casa cortada enquanto se digita) → **Simular reposição**: "Consumo no período: 0,39 C-L · Físico: 1,61 C-L · Disponível: 1,57 C-L · Repor" (ou "Acima do limite"), com vírgula e a unidade do material | `GET /api/units/{plant}/planning/replenishment` | `planning.open` + `stock.open` | `industrial.test.tsx › planejamento mostra o gargalo e simula reposição`; `industrial.test.tsx › reposição recupera a consulta e mostra saldo acima do consumo`; `planning.test.tsx › o resultado da reposição mostra as quantidades com vírgula e a unidade do material` |
| Planejamento (Reposição de matéria-prima) | Simulação recusada pelo servidor (período invertido, acima de 1 ano): o motivo ("Confira o período, a base e o limite da reposição") aparece junto do formulário, que fica com o que foi digitado, sem "Tentar novamente" | `GET /api/units/{plant}/planning/replenishment` | `planning.open` + `stock.open` | `planning.test.tsx › a reposição recusada mostra o motivo do servidor junto do formulário, e o Planejamento fica de pé` |
| Planejamento (Resumo semanal de reposição) | Tabela Material/Físico/Reservado/Livre/Consumo das últimas 168 horas, relida a cada minuto, no foco e quando a primeira baixa sai da janela | `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | `industrial.test.tsx › resumo de reposição atualiza quando a primeira baixa sai da janela sem outra operação` |
| Planejamento (Resumo semanal de reposição) | **Atualizar resumo** | `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | `industrial.test.tsx › atualizar resumo relê o consumo da semana` |

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/planning/products` | `planning.open` | Produtos com ficha de kit publicada no grupo: a ficha com destino (subproduto ou intermediário antigo) fica de fora, e a capacidade dela responde 404 "Ficha de kit ausente" (composição, 6.1) | `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()`; `PlanningRulesTest#planningListsOnlyKitSheets()`; `SubproductOrderFlowTest#theSubproductSheetOpensAnOrderThatProducesTheSubproduct()` |
| `GET /api/units/{plant}/planning/products/{product}/versions/{version}/capacity` | `planning.open` | Kits montáveis com o saldo livre: por peça da ficha, prontas (concluídas na última etapa + movimentos − montadas), reservadas, livres e kits; vale a peça mais escassa | `ProductionOrderTest#capacityUsesFreePartsAndIgnoresReplayedAssembly()`; `ProductionOrderTest#capacityUsesEveryMandatoryPartIncludingAnEmptyBin()`; `WorkbookOperationsTest#materializedCapacityMatchesTheFiveZeroBinsInTheSource()` |
| `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | Consumo real de materiais no intervalo (agora − 168 h, agora], saldo físico/reservado/livre e `expiresAt` da baixa mais antiga | `ProductionOrderTest#currentDashboardExplainsStagesAndRollingMaterialShortages()`; `StockLedgerRegressionTest#rollingReplenishmentUsesTheLast168HoursAtTheEvaluationInstant()`; `ProductionOrderTest#rollingWeekUsesExactInstantsAndTheCurrentReservation()` |
| `GET /api/units/{plant}/planning/replenishment` | `planning.open` + `stock.open` | Para um `material` e período `from`..`until` (dias inteiros no fuso `offset` em minutos ou, sem ele, no calendário da fábrica, como o Painel), compara o saldo `physical` ou `available` (`basis`) com o consumo do período ou com `threshold`; `reorder` quando o saldo ≤ referência | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `ProductionOrderTest#replenishmentCountsActualConsumptionInTheSelectedInterval()`; `ProductionOrderTest#replenishmentWithoutOffsetUsesTheFactoryCalendar()`; `WorkbookOperationsTest#suppliedPurchaseMatchesStockAndZeroBinsDistinguishTheApprovedAlertRule()` |
| `GET /api/units/{plant}/planning/products/{product}/versions/{version}/orders` | `planning.open` | OS liberadas e abertas da versão (sem intermediário), com kits ainda a separar (lote − conferidos − separação ativa não consumida) e as separações | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#recountPreservesQuantityReceivedBeforeTheFirstSeparation()` |
| `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}` | `planning.open` + `planning.write` | Separa peças livres para `quantity` kits da OS (bloqueia a OS e depois as peças); repetição com a mesma quantidade devolve a separação; publica `KitsSeparated` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`; `ProductionOrderTest#legacyOrderRecoversPieceIdentityFromFrozenVersion()`; `WorkbookOperationsTest#completingFiveSourceCardsMatchesTheRecalculatedBottleneckUntilASeparation()`; `CommandRacesTest#aMoveAndASeparationCannotTakeTheLastFreePartTwice()` |
| `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation` | `planning.open` + `planning.write` | Cancela a separação e devolve ao saldo livre o que não foi conferido; repetição devolve a cancelada sem gravar; auditoria `SEPARATION_CANCEL` e fato `SeparationCancelled` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#cancellingAPartialSeparationPreservesUsedPiecesUntilRecount()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`, `CommandRacesTest#rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce()` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Capacidade limitada pela peça mais escassa (livre ÷ por kit) | — | `PlanningRulesTest#capacityIsLimitedByTheScarcestPart()` |
| Saldo de peça vem do Estoque (`PartStock`): concluídas na última etapa das OS de montagem + lançamentos manuais − efeito das separações − as dos kits que o roteiro da própria OS montou, conferidos ou embalados na última etapa do roteiro do produto (a conferência corrigida para menos não as devolve à capacidade); a capacidade e a separação só veem a peça pronta (o movimento antigo sem etapa é pronto), nunca as paradas numa etapa (ADR 0017); a conferência do estorno, que antes morava aqui (`PartReversalCheck`), saiu para o Estoque | — | `PartStageStockTest#capacityIgnoresPartsStoppedAtOtherStages()`; `PartStageStockTest#oldMovementsWithoutStageStayReady()`; `ProductionOrderTest#capacityUsesFreePartsAndIgnoresReplayedAssembly()`; `ProductionOrderTest#mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce()`; `PartStockTest#finishedKitsKeepTheirPartsWhenTheConferenceIsCorrectedDown()` |
| Separação só em OS liberada, de montagem, até os kits a separar | 409 "Confira o saldo a separar da OS" | `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`; `ProductionOrderTest#checksPartialInternalProductionAndReconcilesTheConsumedPlatesAtClosure()` |
| Estorno da última etapa da peça (Economia; desde o estoque de peças, pelo Estoque, `PartStockEntries.reverse`): na transação do estorno, depois da trava da OS, trava as peças e exige livre que cubra o que sai das concluídas, com o excedente pronto contado uma vez | 409 "As peças deste apontamento já seguiram no roteiro" | `PartStageRulesTest#aReversalTakesOnlyFreeCompletedParts()`; `PortContractTest#reversingPartsWithoutFreeBalanceIsAConflict()`; `ProductionOrderTest#reversalRacingTheSeparationNeverTakesSeparatedParts()`; `ExcessStockFlowTest#reversingTheLastStepCountsReadyOnce()` |
| Separação exige livre suficiente de cada peça do kit | 409 "Saldo livre insuficiente para {peça}" | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |
| Chave de separação só se repete com a mesma quantidade; quantidade inteira ≥ 1 | 409 "Chave já utilizada para outra quantidade"; 400 | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()` |
| Cancelar separação inexistente | 404 "Separação ausente nesta OS" | `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()` |
| Reposição: `from` ≤ `until`, `basis` em `physical`/`available`, `threshold` ≥ 0 com até duas casas (ADR 0016; na tela, a 3ª casa é cortada enquanto se digita), `offset` em ±1080 min, período dentro do limite de `BusinessDate.period` | 400 "Confira o período, a base e o limite da reposição" / "Informe no máximo 2 casas decimais" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `ProductionOrderTest#replenishmentCountsActualConsumptionInTheSelectedInterval()`; `PlanningRulesTest#theRestockQueryChecksTheRequestAndComparesTheChosenBalance()`; `industrial.test.tsx › planejamento mostra o gargalo e simula reposição` |
| Reposição de material fora da fábrica | 404 "Material ausente nesta fábrica" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |

## Fatos publicados

O único ouvinte é `PlantChangeRelay` (Painel), `@TransactionalEventListener(AFTER_COMMIT)`, que acorda `GET /api/units/{plant}/dashboard/changes`.

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `KitsSeparated(plant, orderId, kits)` | Separação nova (a repetição não publica) | `PlantChangeRelay` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |
| `SeparationCancelled(plant, orderId)` | Cancelamento efetivo de separação | `PlantChangeRelay` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |

## Dados

- Sem tabela própria: os lançamentos manuais de peças (`piece_movement`) são do Estoque.
- Separações e saldos de montagem (`assembly_separation`, `assembly_separation_balance`, `piece_account`…) pertencem ao Estoque e são usados por `AssemblyStock`.

## Integrações e configuração

- Produção: `ProductionOrders` (OS liberadas, bloqueio, kits conferidos).
- Engenharia: `ProductionCatalog` (fichas).
- Estoque: `PartStock` (saldo de peças, só o pronto), `AssemblyStock` (bloqueio de peças, separações, efeitos), `MaterialBalances` (consumo e saldos por janela).
- Acesso: `OperationAudit` (`SEPARATION_CANCEL`).
- Publica `PlanningQueries` (`week`, `assembly`) para o Painel.
- Janela semanal fixa de 168 horas; sem `offset`, a reposição usa o fuso do calendário da fábrica (`plant_calendar`, padrão `America/Sao_Paulo`), o mesmo do Painel e do período padrão da tela; `MAX_OFFSET_MINUTES = 1080`.

## Lacunas

Nenhuma. A auditoria `planning.separation.cancel` é lida por `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`.
