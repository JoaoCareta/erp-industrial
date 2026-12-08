# Compras

Compras de matéria-prima por fábrica: cada compra gera uma entrada no estoque, pode ser estornada uma única vez e alimenta o preço usado em Custos. Código: `erp/purchasing/src/main/kotlin/erp/purchasing/**` e `frontend/packages/purchasing/src/**`. Módulo de rota `UnitModule.PURCHASES`.

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|
| Compras | Abre o menu "Compras": materiais e histórico | `GET /api/units/{plant}/purchases/materials`; `GET /api/units/{plant}/purchases` | `purchases.open` | `industrial.test.tsx › mostra módulos liberados no menu do posto`; `unit-field-projections.test.tsx › compras exibe fornecedores, materiais e quantidades quando o gasto está oculto` |
| Compras | Abre uma compra pelo painel (link com a compra): histórico só dela | `GET /api/units/{plant}/purchases` com `id` | `purchases.open` | `industrial.test.tsx › a origem de um estorno no painel abre a compra correspondente`; `shift-navigation.test.tsx › compra aberta pelo painel mantém a origem, permite voltar ao histórico e repetir o resumo` |
| Compras | "Ver todas as compras" | `GET /api/units/{plant}/purchases` | `purchases.open` | `industrial.test.tsx › a origem de um estorno no painel abre a compra correspondente`; `shift-navigation.test.tsx › compra aberta pelo painel mantém a origem, permite voltar ao histórico e repetir o resumo` |
| Compras › Registrar compra | Preenche "Matéria-prima" (só materiais que aceitam entrada), "Fornecedor", "Data da compra", "Quantidade comprada", "Valor total (R$)" e clica "Registrar compra" | `PUT /api/units/{plant}/purchases/{id}` | `purchases.write` (interface: `purchases.write.unit` ou legado `purchases.write`) | `industrial.test.tsx › compras filtram período e fornecedor e estornam pela origem` |
| Compras › Registrar compra | "Reenviar registrar compra" após resposta perdida (mesma chave) | `PUT /api/units/{plant}/purchases/{id}` | `purchases.write` | `purchases.test.tsx › a compra com resposta perdida é reenviada com a mesma chave e os mesmos dados` |
| Compras › Histórico de compras | Filtros "Material", "Pesquisar fornecedor", "Data inicial", "Data final" | `GET /api/units/{plant}/purchases` com `materialId`, `supplier`, `from`, `until` | `purchases.open` | `industrial.test.tsx › compras filtram período e fornecedor e estornam pela origem` |
| Compras › Histórico de compras | Escolhe "Material": mostra Quantidade e, com preços, Gasto, Último preço e Custo médio em reais | `GET /api/units/{plant}/purchases/summary` | `purchases.open` (valores só com `purchases.data.prices`) | `industrial.test.tsx › compras filtram período e fornecedor e estornam pela origem`; `purchases-summary.test.tsx › o resumo de compras mostra último preço e custo médio em reais`; `unit-field-projections.test.tsx › compras exibe fornecedores, materiais e quantidades quando o gasto está oculto` |
| Compras › Histórico de compras | "Tentar novamente" quando o resumo falha | `GET /api/units/{plant}/purchases/summary` | `purchases.open` | `shift-navigation.test.tsx › compra aberta pelo painel mantém a origem, permite voltar ao histórico e repetir o resumo` |
| Compras › Histórico de compras | "Estornar compra" e "Confirmar estorno" numa compra não estornada | `PUT /api/units/{plant}/purchases/{id}/reversal` | `purchases.write` | `industrial.test.tsx › compras filtram período e fornecedor e estornam pela origem` |
| Compras › Histórico de compras | "Mais antigos" / "Mais recentes" | `GET /api/units/{plant}/purchases` com `after` | `purchases.open` | `purchases.test.tsx › o histórico de compras anda para as mais antigas pelo cursor e volta às mais recentes` |
| Compras | "Tentar novamente" quando materiais ou histórico não carregam | `GET /api/units/{plant}/purchases/materials`; `GET /api/units/{plant}/purchases` | `purchases.open` | `industrial.test.tsx › %s permite repetir uma consulta indisponível` |

Sem `purchases.write` a tela não mostra o formulário nem "Estornar compra" (`shift-navigation.test.tsx › compra aberta pelo painel mantém a origem, permite voltar ao histórico e repetir o resumo`).

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/purchases` | `purchases.open`; `amount` só com `purchases.data.prices` | Página do histórico (mais recente primeiro) com marca `reversed`; filtros `id`, `materialId`, `supplier` (trecho, até 100 caracteres), `from`, `until`, cursor `after`. Período invertido ou cursor inválido: 400. | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `UnitFieldProjectionTest#receiptAndVendorLotKeepQuantitiesWhenTheirFinancialFieldsAreHidden()` |
| `GET /api/units/{plant}/purchases/materials` | `purchases.open` | Materiais do estoque da fábrica com `canReceive` (mesma leitura de `MaterialStock.list`). | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |
| `GET /api/units/{plant}/purchases/summary` | `purchases.open`; `amount`, `average`, `last` só com `purchases.data.prices` | Quantidade, gasto, preço médio ponderado e último preço das compras não estornadas de `materialId`; sem datas vale o último ano até hoje; período de no máximo 1 ano; `supplier` filtra por trecho, limpo por `Search.of` como no histórico (até 100 caracteres). | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()`; `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `UnitFieldProjectionTest#operationalReadsRemainAvailableWithoutMoneyAndSectorGrantsDoNotExposePlantWideRecords()` |
| `PUT /api/units/{plant}/purchases/{id}` | `purchases.open` + `purchases.write`; sem `@ScopedProjection` (unidade inteira e todos os campos do módulo) | Registra a compra sob a trava da fábrica, gera a entrada no estoque e publica `PurchaseRecorded`; repetir a chave com os mesmos dados devolve a compra gravada. | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()`; `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `EntryIntegrityTest#absurdValuesAreRefusedWithAClearMessage()`, `CommandRacesTest#aRepeatedPurchaseIsRecordedAndReversedOnce()` |
| `PUT /api/units/{plant}/purchases/{id}/reversal` | `purchases.open` + `purchases.write`; sem `@ScopedProjection` | Estorna a entrada da compra no estoque uma única vez, audita `purchasing.reverse` e publica `PurchaseReversed`; repetir devolve a compra já estornada sem novo efeito. | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()`; `IndustrialCostingTest#quotesFrozenVersionsUsingEffectiveWeightedPurchases()`, `CommandRacesTest#aRepeatedPurchaseIsRecordedAndReversedOnce()` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Fornecedor obrigatório até 160 caracteres e valor em reais com até 2 casas, até R$ 100 bilhões | 400 "Confira o fornecedor e o valor da compra (até R$ 100 bilhões)" | `PurchasingRulesTest#purchasePricesUseTheNewestOrTheWeightedAverage()`; `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |
| Data da compra entre 01/01/2000 e hoje da fábrica | 400 "Informe uma data entre 01/01/2000 e hoje" | `EntryIntegrityTest#absurdValuesAreRefusedWithAClearMessage()`; `KernelInputsTest#businessDatesStayBetween2000AndToday()` |
| Quantidade em texto decimal positiva com até 6 casas | 400 "Informe uma quantidade com até seis casas decimais" / "Informe uma quantidade positiva" (zero ou negativo; corrigido F0-B1); número JSON recusado (400) | `ProductionOrderTest#purchaseQuantityIsAPositiveDecimalWithUpToSixPlaces()` |
| Chave da compra só se repete com os mesmos dados (material, unidade, quantidade, valor, data, fornecedor) | 409 "Chave de compra já utilizada" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()`; `PurchasingRulesTest#purchasePricesUseTheNewestOrTheWeightedAverage()` |
| A entrada segue as regras do Estoque (material ativo na unidade da conta, unidade igual) | 409/400 com as mensagens do Estoque | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()` |
| Estorno só de compra da fábrica | 404 "Compra ausente nesta fábrica" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |
| Estorno não deixa o disponível do material negativo | 409 "Saldo disponível insuficiente" (do Estoque); a compra continua sem estorno | `ProductionOrderTest#purchaseReversalCannotTakeStockAlreadyReservedForAnOrder()` |
| Período de consulta com início até o fim | 400 "Confira o período" | `ProductionOrderTest#filtersPurchasesAndCalculatesReplenishmentFromActualMovements()` |
| Resumo em período de até 1 ano, entre 2000 e 2100 | 400 "O período máximo é de 1 ano" / "Informe um período entre 2000 e 2100" | `KernelInputsTest#businessDatesStayBetween2000AndToday()` |
| Busca de fornecedor no histórico com até 100 caracteres | 400 "Busque com até 100 caracteres" | `ProductionOrderTest#purchaseHistorySearchesSuppliersWithUpTo100Characters()` |
| Preço médio ponderado = gasto total / quantidade; último preço = compra mais recente; compras estornadas ficam fora | — | `PurchasingRulesTest#purchasePricesUseTheNewestOrTheWeightedAverage()`; `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()` |
| Custo unitário para Custos pela última compra ou pela média, só com compras efetivas | — | `PurchasingRulesTest#purchasePricesUseTheNewestOrTheWeightedAverage()`; `IndustrialCostingTest#quotesFrozenVersionsUsingEffectiveWeightedPurchases()`; `ProductionOrderTest#costsApplyEachStageRateAndChannelPercentages()` |
| Sem `purchases.data.prices` a compra sai sem `amount` e o resumo só com a quantidade | — | `UnitFieldProjectionTest#receiptAndVendorLotKeepQuantitiesWhenTheirFinancialFieldsAreHidden()`; `UnitFieldProjectionTest#operationalReadsRemainAvailableWithoutMoneyAndSectorGrantsDoNotExposePlantWideRecords()` |

## Fatos publicados

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `PurchaseRecorded(plant, purchaseId)` | Compra nova gravada (repetição não publica) | `PlantChangeRelay` (painel), depois do commit | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()` |
| `PurchaseReversed(plant, purchaseId)` | Primeiro estorno da compra | `PlantChangeRelay` (painel), depois do commit | `ProductionOrderTest#purchasesRemainLinkedToPhysicalReceiptsAndReversals()` |

A entrada e o estorno no estoque também publicam `MaterialPosted` (ver [estoque](estoque.md)).

## Dados

Tabela: `material_purchase` (gatilhos `material_purchase_append_only_delete` e `material_purchase_append_only_update`, "Lançamento só aceita inclusão; corrija por estorno"; `AuditTrailTest#historyAndLedgersOnlyAcceptNewRows()`). Visão publicada: `purchasing_shift_event` (compras e estornos para o painel do turno; lê `item_label` e `stock_reversal`).

## Integrações e configuração

- Publica `PurchasePrices` em `erp.purchasing.api`, usado por Custos.
- Consome `MaterialStock` do Estoque (lista, entrada, estorno e marca de estornados), `PlantLock`, `PlantDirectory` (data de hoje da fábrica) e `OperationAudit` (`purchasing.reverse`).
- Registrar e estornar não têm `@ScopedProjection`: conta gerenciada precisa de `purchases.open` na unidade inteira e todos os campos do módulo (só `purchases.data.prices`); a interface recebe isso como `purchases.write.unit` (`PermissionRulesTest#writingPurchasesAndOutsourcingNeedsOnlyTheRemainingFields()`).
- O filtro `supplier` do resumo passa por `Search.of`, como o do histórico, e a tela manda o resumo com o mesmo atraso de digitação da lista (`purchases-summary.test.tsx › o resumo de compras espera a digitação do fornecedor, como a lista`).
- O filtro "Material" vale para o histórico (`materialId`) e para o resumo (`purchases-summary.test.tsx › o resumo de compras mostra último preço e custo médio em reais`).
- No resumo, "Gasto", "Último preço" e "Custo médio" saem em reais com `money` (`purchases-summary.test.tsx › o resumo de compras mostra último preço e custo médio em reais`).

## Lacunas

Nenhuma: as lacunas do rascunho ganharam teste de caracterização na Tarefa 0.6. O estranho F0-B1 (quantidade negativa recebia a mensagem de formato) foi corrigido; ver [estranhezas](../qa/modularizacao/estranhezas.md).
