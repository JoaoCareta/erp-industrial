# Terceiros

Envio de peças ou kits de uma OS a terceiros (remessa/lote), devoluções e perdas, complementos que repõem perdas, saldo com o terceiro e o valor do serviço reconhecido. Código: `src/main/kotlin/erp/outsourcing/**` e `frontend/src/outsourcing/**`.

A interface libera os formulários com `outsourcing.write.unit` (conta gerenciada, ação anunciada quando a escrita vale na unidade inteira e a conta vê todos os campos do módulo; `PermissionRulesTest#outsourcingWriteUnitNeedsTheWholeUnitAndEveryOutsourcingField()`) ou `outsourcing.write` (concessão antiga). O preço unitário e o serviço reconhecido só aparecem com `outsourcing.data.costs` e `outsourcing.data.prices` juntos.

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|
| Terceiros | Bloco **Serviços de terceiros**: lotes, Planejado, Entregue, Perdas, A entregar por kit e por peça | `GET /api/units/{plant}/outsourcing/summary` | `outsourcing.open` | `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno`; `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()` |
| Terceiros | Lista **Lotes de terceiros** (botões "Lote N · peça · terceiro"), paginada | `GET /api/units/{plant}/outsourcing` | escopo `outsourcing.open` | `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Terceiros | **Pesquisar OS, peça ou terceiro** (busca no servidor, com espera) | `GET /api/units/{plant}/outsourcing` (`?q=`) | escopo `outsourcing.open` | `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Terceiros | Abre o lote indicado por outra tela (Painel) mesmo fora da página | `GET /api/units/{plant}/outsourcing/{key}` | escopo `outsourcing.open` | `industrial.test.tsx › abre o lote indicado no painel, discrimina a unidade e repõe perdas antes da entrega final`; `outsourcing.spec.ts › lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez` |
| Terceiros | **Detalhe do lote**: envio, preço por kit/peça (se visível), semana ISO, % concluído, Entregas recebidas, Complementos enviados, texto de pagamento (dados já lidos) | — | `outsourcing.open` | `industrial.test.tsx › terceiros somam as perdas do lote e mostram datas no formato brasileiro`; `unit-field-projections.test.tsx › remessa sem valores conserva lotes e histórico físico`; `unit-field-projections.test.tsx › lote liberado mantém a data de liberação com preço oculto` |
| Terceiros | Carrega o seletor **OS e serviço** (kit da OS ou cada peça ligada ao cadastro) para quem escreve; as peças sem vínculo ficam fora e aparecem no aviso "Peças da OS sem vínculo com o cadastro não vão a terceiros" | `GET /api/units/{plant}/outsourcing/orders` | `outsourcing.open` + `outsourcing.write` | `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Terceiros | **Nova remessa** → **OS e serviço**, **Terceiro**, **Data de envio**, **Quantidade enviada**, **Valor unitário do serviço** → **Registrar remessa** | `PUT /api/units/{plant}/outsourcing/{key}` | `outsourcing.open` + `outsourcing.write` (unidade inteira com todos os campos de `outsourcing`) | `outsourcing.spec.ts › lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez`; `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Terceiros | **Registrar retorno ou perda · N com o terceiro** → **Data do retorno**, **Devolvidas**, **Perda confirmada**, **Observação** → **Registrar retorno ou perda** (e **Reenviar registrar retorno ou perda** com a mesma chave) | `PUT /api/units/{plant}/outsourcing/{key}/returns/{event}` | `outsourcing.open` + `outsourcing.write` (unidade inteira com todos os campos) | `outsourcing.spec.ts › lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez`; `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Terceiros | **Repor perdas do lote N** → **Data do complemento**, **Quantidade de reposição**, **Motivo do complemento** → **Registrar complemento** | `PUT /api/units/{plant}/outsourcing/{key}/supplements/{event}` | `outsourcing.open` + `outsourcing.write` (unidade inteira com todos os campos) | `outsourcing.spec.ts › lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez`; `industrial.test.tsx › abre o lote indicado no painel, discrimina a unidade e repõe perdas antes da entrega final` |

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/outsourcing/orders` | `outsourcing.open` + `outsourcing.write` | OS liberadas e abertas com número, produto e peças, para escolher o serviço; cada peça diz se está ligada a uma peça cadastrada (`registered`) | `ProductionOrderTest#returnsToSupplierLedgerLeaveFortyPiecesOutstanding()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| `GET /api/units/{plant}/outsourcing` | escopo `outsourcing.open` | Página de lotes do envio mais recente para o mais antigo; busca `q` por OS (rótulo `OS-0000`), número do lote, peça/produto ou terceiro gravados no envio; cursor `after` (inválido → 400); sem `outsourcing.data.costs` e `outsourcing.data.prices` juntos, `unitPrice` e `serviceOnReturned` vêm nulos | `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()`; `UnitFieldProjectionTest#receiptAndVendorLotKeepQuantitiesWhenTheirFinancialFieldsAreHidden()`; `TenantIsolationTest#aTokenOfOneClientReachesNoPlantOfTheOther()` |
| `GET /api/units/{plant}/outsourcing/{key}` | escopo `outsourcing.open` | Um lote pelo id, com a mesma projeção de valores; ausente → 404 "Lote não encontrado" | `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()` |
| `GET /api/units/{plant}/outsourcing/summary` | `outsourcing.open` | Totais de todos os lotes por unidade de contrato (lotes, planejado, entregue, pendente, perdas), sem valores | `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()` |
| `PUT /api/units/{plant}/outsourcing/{key}` | `outsourcing.open` + `outsourcing.write`; sem projeção: unidade inteira com `outsourcing.data.costs` e `outsourcing.data.prices` | Registra a remessa de peças (`contractUnit=piece`, com `pieceIndex`) ou kits (`kit`) da OS; bloqueia a OS; fixa o material homônimo que recebe as peças devolvidas (sem ele, 409); repetição só com os mesmos dados; publica `LotDispatched` | `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()`; `ProductionOrderTest#returnsToSupplierLedgerLeaveFortyPiecesOutstanding()`; `ProductionOrderTest#kitServiceReleasesFullContractOnlyAfterTheLastDelivery()`; `WorkbookCommercialTest#partialExternalServiceHasAValueWhileTheContractAwaitsCompletion()` |
| `PUT /api/units/{plant}/outsourcing/{key}/returns/{event}` | `outsourcing.open` + `outsourcing.write`; sem projeção: unidade inteira com todos os campos | Registra devolução e perda; peças devolvidas entram no estoque do material fixado (`MaterialStock.receive`); kits devolvidos entram como conferência externa da OS (`KitReceiving.receiveExternal`); a última devolução de contrato por conclusão grava a data de liberação; repetição idêntica não grava; o lote devolvido traz o saldo com o terceiro só em `withPartner`; publica `LotReturned` | `ProductionOrderTest#returnsToSupplierLedgerLeaveFortyPiecesOutstanding()`; `ProductionOrderTest#kitServiceReleasesFullContractOnlyAfterTheLastDelivery()`; `ProductionOrderTest#backdatedKitDeliveryReconcilesDailySupplierStockBeforeRecognizingTheWholeLot()`; `ProductionOrderTest#returnedIntermediateCreditsSixExactlyOnceAndLossCreditsNothing()`; `ProductionOrderTest#simultaneousFinalDeliveriesAndDispatchCancellationUseEachBalanceOnce()` |
| `PUT /api/units/{plant}/outsourcing/{key}/supplements/{event}` | `outsourcing.open` + `outsourcing.write`; sem projeção: unidade inteira com todos os campos | Envia complemento que repõe perdas de lote com contrato por conclusão; repetição idêntica não grava; publica `LotSupplemented` | `ProductionOrderTest#returnsToSupplierLedgerLeaveFortyPiecesOutstanding()`; `ProductionOrderTest#migratedPieceLotsRetainTheirOriginalLossAndSettlementMethod()`; `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Unidade de contrato é `piece` ou `kit` | 400 "Unidade de contrato inválida" | `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Contrato por peça exige a peça; em kits `pieceIndex` vira −1 | 400 "Selecione a peça"; 400 "Peça ausente da OS" | `OutsourcingRulesTest#dispatchFitsTheReleasedOrderCapacity()`; `DomainRulesTest#dispatchValidatesPartnerPriceAndPiece()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Terceiro com 1 a 160 caracteres e preço com até 2 casas, até R$ 1 bilhão | 400 "Confira o terceiro e o preço unitário (até R$ 1 bilhão)" | `OutsourcingRulesTest#dispatchFitsTheReleasedOrderCapacity()`; `DomainRulesTest#dispatchValidatesPartnerPriceAndPiece()` |
| Remessa só de OS liberada, até a capacidade: peças = lote × por kit − peças com terceiros; kits = a conferir − kits com terceiros; OS de intermediário não envia kits | 409 "Confira a remessa, a data e a quantidade pendente" | `OutsourcingRulesTest#dispatchFitsTheReleasedOrderCapacity()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Repetição da remessa só com os mesmos dados | 409 "Confira a remessa, a data e a quantidade pendente" | `OutsourcingRulesTest#aRepeatedDispatchMustCarryTheSameData()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Só vai a terceiros a peça da OS ligada a uma peça cadastrada (`partId`) e cadastrada como material: as devolvidas vão ao único material de mesmo nome (sem diferenciar maiúsculas); sem vínculo ou sem homônimo o envio é recusado | 409 "A peça {peça} desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros"; 409 "Cadastre o material {peça} antes de enviar a peça ao terceiro: é ele que recebe as peças devolvidas"; 409 "Há materiais homônimos para esta peça" | `OutsourcingRulesTest#returnedPiecesGoToTheSingleHomonymMaterial()`; `OutsourcingRulesTest#onlyAnOrderPieceLinkedToTheCatalogGoesToAPartner()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()`; `domain-operations.test.ts › rótulos e serviços`; `industrial.test.tsx › terceiros exibem remessa parcial e lançam o retorno` |
| Devolução precisa de observação (1 a `Limits.NOTE`) e devolvidas + perdidas > 0 | 400 "Informe a observação e a quantidade devolvida ou perdida" | `OutsourcingRulesTest#deliveriesAndSupplementsNeedANoteAndAQuantity()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Devolução não antes do envio e sem deixar o físico com o terceiro negativo em nenhum dia | 409 "Confira a remessa, a data e a quantidade pendente" | `OutsourcingRulesTest#returnsAreReplayedOrAcceptedWithinThePhysicalBalanceOfEachDay()`; `DomainRulesTest#externalLotKeepsPhysicalBalanceOnEveryDayAndReleasesOnCompletion()` |
| Devolução e complemento só se repetem com os mesmos dados | 409 "Confira a remessa, a data e a quantidade pendente" | `DomainRulesTest#externalLotReplaysOnlyIdenticalRecords()`; `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Remessa de outra fábrica ou inexistente | 404 "Remessa ausente nesta fábrica" | `ProductionOrderTest#externalShipmentRejectsExcessAndConflictingReplays()` |
| Complemento exige observação e quantidade ≥ 1; só em contrato por conclusão, não antes do envio e até as perdas ainda a repor | 400 "Informe a observação e a quantidade complementada"; 409 "Confira a remessa, a data e a quantidade pendente" | `OutsourcingRulesTest#supplementsOnlyReplaceLossesOfCompletionContracts()`; `ProductionOrderTest#returnsToSupplierLedgerLeaveFortyPiecesOutstanding()`; `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()` |
| Saldos: entregue = devolvidas; com o terceiro = enviado − devolvidas − perdas + complementos; pendente = enviado − devolvidas no contrato por conclusão, senão igual ao saldo com o terceiro; serviço = preço × devolvidas | — | `OutsourcingRulesTest#balancesFollowReturnsLossesAndSupplements()`; `DomainRulesTest#externalLotKeepsPhysicalBalanceOnEveryDayAndReleasesOnCompletion()` |
| A última devolução do contrato por conclusão libera o lote na data da devolução mais recente | — | `OutsourcingRulesTest#theLastReturnCompletesTheContractOnTheLatestReturnDate()`; `OutsourcingRulesTest#completionUsesTheLatestOfAllEarlierReturns()`; `ProductionOrderTest#kitServiceReleasesFullContractOnlyAfterTheLastDelivery()` |
| Contrato antigo por peça (`release_on_completion=false`) fecha pelo saldo físico, sem complemento nem pagamento por conclusão | 409 no complemento | `ProductionOrderTest#legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment()`; `ProductionOrderTest#migratedPieceLotsRetainTheirOriginalLossAndSettlementMethod()` |
| Kits devolvidos entram como conferência externa dentro do saldo da OS, sem o limite do roteiro interno | 409 da Produção | `ProductionRulesTest#kitReceiptsStayWithinTheBatchAndLeaveRoomForPartners()`; `ProductionOrderTest#mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce()` |
| Kits ainda com terceiros impedem encerrar a OS e conferir internamente esse saldo | 409 da Produção | `ProductionOrderTest#kitServiceReleasesFullContractOnlyAfterTheLastDelivery()` |

## Fatos publicados

O único ouvinte é `PlantChangeRelay` (Painel), `@TransactionalEventListener(AFTER_COMMIT)`, que acorda `GET /api/units/{plant}/dashboard/changes`.

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `LotDispatched(plant, shipmentId, orderId, quantity)` | Remessa nova | `PlantChangeRelay` | **sem prova** |
| `LotReturned(plant, shipmentId, returned, lost)` | Devolução ou perda nova (também a de kits, que não publica `KitsReceived`) | `PlantChangeRelay` | **sem prova** |
| `LotSupplemented(plant, shipmentId, quantity)` | Complemento novo | `PlantChangeRelay` | **sem prova** |

## Dados

- Tabelas: `external_shipment`, `external_return`, `external_supplement`.
- Visões: `external_lot_balance` (saldos por lote), `outsourcing_management_posting` (publicada, lida pelo Painel gerencial).
- Gatilhos: `external_shipment_plant_lot_number` (número do lote por fábrica); `external_shipment_append_only_update` (só a liberação muda) e `_delete`; `external_return_append_only_update`/`_delete`; `external_supplement_append_only_update`/`_delete`. Mensagem: "Lançamento só aceita inclusão; corrija por estorno".

## Integrações e configuração

- Produção: `ProductionOrders` (OS liberadas, bloqueio, número), `KitReceiving` (saldo de kits e conferência externa); a Terceirização implementa `ExternalKitBacklog` (`OutsourcedKits`) para a Produção.
- Engenharia: `StockCatalog` (materiais homônimos da peça).
- Estoque: `MaterialStock.receive` (entrada das peças devolvidas).
- Painel: `PendingServices` (`PendingServiceQuery`, lotes pendentes por terceiro e unidade) e a visão `outsourcing_management_posting`.
- Acesso: `Authorizer.unitScope` (projeção de valores), `PlantDirectory.today` (data de negócio das remessas, devoluções e complementos).
- As três gravações (`PUT …/outsourcing/{key}`, `…/returns/{event}`, `…/supplements/{event}`) não têm `@ScopedProjection`: para conta gerenciada não administradora o `UnitProjectionGuard` exige `outsourcing.open` na unidade inteira com `outsourcing.data.costs` e `outsourcing.data.prices`. A tela usa a mesma régua: só mostra os formulários com `outsourcing.write.unit` (`PermissionRulesTest#outsourcingWriteUnitNeedsTheWholeUnitAndEveryOutsourcingField()`).

## Lacunas

- Fato `LotDispatched`: publicação não verificada por teste.
- Fato `LotReturned`: publicação não verificada por teste.
- Fato `LotSupplemented`: publicação não verificada por teste.
- Exigência dos campos de `outsourcing` nas gravações para conta gerenciada sem esses campos: sem teste.
