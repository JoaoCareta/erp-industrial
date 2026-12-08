# Planejamento

Capacidade de montagem por ficha publicada, movimentos manuais de peças (inventário, reserva, perda, montagem, estorno), separação de peças para OS de montagem, resumo semanal de consumo e simulação de reposição de matéria-prima. Código: `erp/planning/src/main/kotlin/erp/planning/**` e `frontend/packages/planning/src/**`.

A interface testa `planning.write` e, para a reposição, `stock.unit` (conta gerenciada) ou `stock.read` (concessão antiga, traduzida para `stock.open`).

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|
| Planejamento | Carrega o seletor **Ficha publicada** | `GET /api/units/{plant}/planning/products` | `planning.open` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição`; `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| Planejamento | Escolhe a ficha (ou chega pelo Painel com produto e versão): **Capacidade de montagem**, **Componente limitante** e tabela Componente/Reservadas/Livres | `GET /api/units/{plant}/planning/products/{product}/versions/{version}/capacity` | `planning.open` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição`; `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS` |
| Planejamento | Carrega o seletor **OS da montagem** ("OS-0000 · N kits a separar") | `GET /api/units/{plant}/planning/products/{product}/versions/{version}/orders` | `planning.open` | `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante`; `industrial.test.tsx › consulta de montagem recupera as OS e permite conferir uma separação cancelada em modo leitura` |
| Planejamento | **Kits para simular** → **Simular separação** / **Limpar simulação** (cálculo local, sem gravação) | — | `planning.open` | `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante`; `industrial.test.tsx › planejamento exige OS para simular, explica o movimento e mostra a reposição antes do resumo` |
| Planejamento | **Confirmar separação** (kits simulados que cabem na capacidade e na OS) | `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}` | `planning.open` + `planning.write` | `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS`; `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante` |
| Planejamento | **Cancelar separação** (separação ativa com saldo não conferido) | `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation` | `planning.open` + `planning.write` | `assembly.spec.ts › painel abre a ficha de montagem, simula um kit e confirma a separação pela OS`; `industrial.test.tsx › ficha aberta pelo painel simula, separa componentes pela OS e libera o restante` |
| Planejamento | **Abrir conferências da OS** (navega para a OS; visível com `orders.open`) | — | `orders.open` | `industrial.test.tsx › consulta de montagem recupera as OS e permite conferir uma separação cancelada em modo leitura` |
| Planejamento | Lista de movimentos de peças (filtrada pelas peças da ficha escolhida, paginada) | `GET /api/units/{plant}/planning/movements` (`?parts=`) | `planning.open` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição` |
| Planejamento | **Peça**, **Operação** (Inventário inicial, Reserva, Liberar reserva, Montagem, Montar peças reservadas, Perda confirmada), **Quantidade de peças**, **Motivo** (prévia "De: … → Para: …") → **Movimentar peças** | `PUT /api/units/{plant}/planning/movements/{key}` | `planning.open` + `planning.write` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição`; `industrial.test.tsx › planejamento exige OS para simular, explica o movimento e mostra a reposição antes do resumo` |
| Planejamento | **Estornar movimento** → **Motivo do estorno** → **Confirmar estorno** (só movimento ainda não estornado e que não é estorno) | `PUT /api/units/{plant}/planning/movements/{key}` (`kind=reversal`, `origin`) | `planning.open` + `planning.write` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição`; `domain-operations.test.ts › estorno uma única vez e nunca de estorno` |
| Planejamento (Reposição de matéria-prima) | Carrega o seletor **Material** (rota do contexto Estoque) | `GET /api/units/{plant}/stock/materials` (ver [estoque](estoque.md)) | `stock.open` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição` |
| Planejamento (Reposição de matéria-prima) | **Material**, **De**, **Até**, **Saldo de referência** (Disponível/Físico), **Limite na unidade do material** → **Simular reposição** ("Repor" ou "Acima do limite") | `GET /api/units/{plant}/planning/replenishment` | `planning.open` + `stock.open` | `industrial.test.tsx › planejamento mostra o gargalo, movimenta peças, estorna e simula reposição`; `industrial.test.tsx › reposição recupera a consulta e mostra saldo acima do consumo` |
| Planejamento (Resumo semanal de reposição) | Tabela Material/Físico/Reservado/Livre/Consumo das últimas 168 horas, relida a cada minuto, no foco e quando a primeira baixa sai da janela | `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | `industrial.test.tsx › resumo de reposição atualiza quando a primeira baixa sai da janela sem outra operação` |
| Planejamento (Resumo semanal de reposição) | **Atualizar resumo** | `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | `industrial.test.tsx › atualizar resumo relê o consumo da semana` |

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/planning/products` | `planning.open` | Produtos com ficha publicada no grupo | `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| `GET /api/units/{plant}/planning/movements` | `planning.open` | Histórico de movimentos manuais, mais novos primeiro, cursor `after`, filtro `parts` (até `SHEET_LINES` peças); cada linha diz se já foi estornada | `ProductionOrderTest#partHistoryIsPagedFilteredAndMarksReversals()` |
| `PUT /api/units/{plant}/planning/movements/{key}` | `planning.open` + `planning.write` | Registra movimento manual de peça cadastrada (bloqueia a conta da peça); repetição idêntica devolve o mesmo evento; publica `PartMoved` só quando grava | `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()`; `ProductionOrderTest#partHistoryIsPagedFilteredAndMarksReversals()`, `CommandRacesTest#rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce()` |
| `GET /api/units/{plant}/planning/products/{product}/versions/{version}/capacity` | `planning.open` | Kits montáveis com o saldo livre: por peça da ficha, prontas (concluídas na última etapa + movimentos − montadas), reservadas, livres e kits; vale a peça mais escassa | `ProductionOrderTest#capacityUsesFreePartsAndIgnoresReplayedAssembly()`; `ProductionOrderTest#capacityUsesEveryMandatoryPartIncludingAnEmptyBin()`; `WorkbookOperationsTest#materializedCapacityMatchesTheFiveZeroBinsInTheSource()` |
| `GET /api/units/{plant}/planning/weekly` | `planning.open` + `stock.open` | Consumo real de materiais no intervalo (agora − 168 h, agora], saldo físico/reservado/livre e `expiresAt` da baixa mais antiga | `ProductionOrderTest#currentDashboardExplainsStagesAndRollingMaterialShortages()`; `StockLedgerRegressionTest#rollingReplenishmentUsesTheLast168HoursAtTheEvaluationInstant()`; `ProductionOrderTest#rollingWeekUsesExactInstantsAndTheCurrentReservation()` |
| `GET /api/units/{plant}/planning/replenishment` | `planning.open` + `stock.open` | Para um `material` e período `from`..`until` (dias inteiros no fuso `offset` em minutos ou, sem ele, no calendário da fábrica, como o Painel), compara o saldo `physical` ou `available` (`basis`) com o consumo do período ou com `threshold`; `reorder` quando o saldo ≤ referência | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `ProductionOrderTest#replenishmentCountsActualConsumptionInTheSelectedInterval()`; `ProductionOrderTest#replenishmentWithoutOffsetUsesTheFactoryCalendar()`; `WorkbookOperationsTest#suppliedPurchaseMatchesStockAndZeroBinsDistinguishTheApprovedAlertRule()` |
| `GET /api/units/{plant}/planning/products/{product}/versions/{version}/orders` | `planning.open` | OS liberadas e abertas da versão (sem intermediário), com kits ainda a separar (lote − conferidos − separação ativa não consumida) e as separações | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#recountPreservesQuantityReceivedBeforeTheFirstSeparation()` |
| `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}` | `planning.open` + `planning.write` | Separa peças livres para `quantity` kits da OS (bloqueia a OS e depois as peças); repetição com a mesma quantidade devolve a separação; publica `KitsSeparated` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`; `ProductionOrderTest#legacyOrderRecoversPieceIdentityFromFrozenVersion()`; `WorkbookOperationsTest#completingFiveSourceCardsMatchesTheRecalculatedBottleneckUntilASeparation()` |
| `PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation` | `planning.open` + `planning.write` | Cancela a separação e devolve ao saldo livre o que não foi conferido; repetição devolve a cancelada sem gravar; auditoria `SEPARATION_CANCEL` e fato `SeparationCancelled` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#cancellingAPartialSeparationPreservesUsedPiecesUntilRecount()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`, `CommandRacesTest#rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce()` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Tipo de movimento é uma das chaves `opening`, `reserve`, `release`, `loss`, `assembly`, `assembleReserved`, `reversal` | 400 "Tipo de movimento inválido" | `PlanningRulesTest#movesApplyTheirEffectWithinFreeAndManualReserve()`; `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| Quantidade inteira ≥ 1; motivo pela validação de motivo (`Reason.of`: `Text.clean`, de 1 a 500 caracteres), então um motivo só de caracteres invisíveis é recusado (FC1 corrigido, [estranhezas](../qa/modularizacao/estranhezas.md)) | 400 "Informe um motivo de até … caracteres" | `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()`; `ProductionOrderTest#pieceMoveRefusesAReasonMadeOnlyOfInvisibleCharacters()` |
| Inventário inicial uma única vez por peça | 409 "O inventário inicial desta peça já foi registrado" | `PlanningRulesTest#pieceMovesExplainWhichBalanceIsMissing()`; `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| O livre nunca fica negativo | 409 "Saldo livre insuficiente: N livres, M pedidas" | `PlanningRulesTest#movesApplyTheirEffectWithinFreeAndManualReserve()`; `PlanningRulesTest#pieceMovesExplainWhichBalanceIsMissing()` |
| A reserva manual nunca fica negativa | 409 "Reserva manual insuficiente: N reservadas, M pedidas" | `PlanningRulesTest#movesApplyTheirEffectWithinFreeAndManualReserve()`; `PlanningRulesTest#pieceMovesExplainWhichBalanceIsMissing()` |
| Origem só no estorno; estorno devolve exatamente o efeito da origem, uma vez, e não se estorna estorno | 400 "Informe a origem somente no estorno"; 409 "Confira o saldo, a origem e os dados do movimento" | `PlanningRulesTest#replaysAndReversalsAreExact()`; `ProductionOrderTest#partHistoryIsPagedFilteredAndMarksReversals()` |
| Chave de movimento só se repete com os mesmos dados | 409 "Confira o saldo, a origem e os dados do movimento" | `PlanningRulesTest#replaysAndReversalsAreExact()`; `ProductionOrderTest#pieceMovementsProtectHeldStockAndTraceReversals()` |
| Filtro do histórico com até `SHEET_LINES` peças | 400 "Filtre até … peças" | `ProductionOrderTest#partHistoryIsPagedFilteredAndMarksReversals()` |
| Capacidade limitada pela peça mais escassa (livre ÷ por kit) | — | `PlanningRulesTest#capacityIsLimitedByTheScarcestPart()` |
| Saldo de peça = concluídas na última etapa das OS de montagem + movimentos − efeito das separações | — | `ProductionOrderTest#capacityUsesFreePartsAndIgnoresReplayedAssembly()`; `ProductionOrderTest#mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce()` |
| Separação só em OS liberada, de montagem, até os kits a separar | 409 "Confira o saldo a separar da OS" | `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()`; `ProductionOrderTest#checksPartialInternalProductionAndReconcilesTheConsumedPlatesAtClosure()` |
| Separação exige livre suficiente de cada peça do kit | 409 "Saldo livre insuficiente para {peça}" | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |
| Chave de separação só se repete com a mesma quantidade; quantidade inteira ≥ 1 | 409 "Chave já utilizada para outra quantidade"; 400 | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`; `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()` |
| Cancelar separação inexistente | 404 "Separação ausente nesta OS" | `ProductionOrderTest#concurrentAssemblyOrdersCannotSeparateTheLastKitTwice()` |
| Reposição: `from` ≤ `until`, `basis` em `physical`/`available`, `threshold` ≥ 0, `offset` em ±1080 min, período dentro do limite de `BusinessDate.period` | 400 "Confira o período, a base e o limite da reposição" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |
| Reposição de material fora da fábrica | 404 "Material ausente nesta fábrica" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |

## Fatos publicados

O único ouvinte é `PlantChangeRelay` (Painel), `@TransactionalEventListener(AFTER_COMMIT)`, que acorda `GET /api/units/{plant}/dashboard/changes`.

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `PartMoved(plant, partId)` | Movimento manual novo | `PlantChangeRelay` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |
| `KitsSeparated(plant, orderId, kits)` | Separação nova (a repetição não publica) | `PlantChangeRelay` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |
| `SeparationCancelled(plant, orderId)` | Cancelamento efetivo de separação | `PlantChangeRelay` | `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()` |

## Dados

- Tabela: `piece_movement` (dono único do Planejamento).
- Gatilhos: `piece_movement_append_only_update`, `piece_movement_append_only_delete` ("Lançamento só aceita inclusão; corrija por estorno").
- Separações e saldos de montagem (`assembly_separation`, `assembly_separation_balance`, `piece_account`…) pertencem ao Estoque e são usados por `AssemblyStock`.

## Integrações e configuração

- Produção: `ProductionOrders` (OS liberadas, bloqueio, kits conferidos, peças concluídas).
- Engenharia: `ProductionCatalog` (fichas) e `CatalogLookup.part` (peça existe no grupo).
- Estoque: `AssemblyStock` (bloqueio de peças, separações, efeitos), `MaterialBalances` (consumo e saldos por janela).
- Acesso: `OperationAudit` (`SEPARATION_CANCEL`).
- Publica `PlanningQueries` (`week`, `assembly`) para o Painel.
- Janela semanal fixa de 168 horas; sem `offset`, a reposição usa o fuso do calendário da fábrica (`plant_calendar`, padrão `America/Sao_Paulo`), o mesmo do Painel e do período padrão da tela; `MAX_OFFSET_MINUTES = 1080`.

## Lacunas

Nenhuma. A auditoria `planning.separation.cancel` é lida por `ProductionOrderTest#separationMovesSharedCapacityAndReceiptConsumesItOnce()`.
