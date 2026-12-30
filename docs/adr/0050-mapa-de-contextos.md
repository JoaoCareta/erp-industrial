# 0050: o conceito de mais de um contexto diz quem decide, quem guarda e quem consome

Data: 30/12/2026. Situação: aceita.

## Contexto

Cada termo do [glossário](../glossario.md) tem um contexto dono, mas alguns conceitos cruzam módulos: um contexto toma a decisão, outro grava o resultado e um terceiro o lê. Dois nomes na coluna do dono não dizem qual papel é de quem, e a regra nova corre o risco de nascer no módulo errado.

## Decisão

- **Quem decide** tem a regra: é nele que ela muda. **Quem guarda** é o dono da tabela (`TableOwnershipTest`), e só ele a grava. **Quem consome** lê pelo `-api` do dono, por uma SPI ([ADR 0002](0002-spi-na-api-do-consumidor.md)) ou por uma visão publicada ([ADR 0006](0006-visoes-publicadas.md)).
- O termo do glossário com mais de um contexto dono tem uma linha completa no mapa abaixo, com o mesmo nome. Os outros conceitos que cruzam módulos entram quando os papéis não são óbvios.
- O mapa acompanha o código: a linha nova ou mudada entra aqui, no mesmo PR.

## Mapa

| Conceito | Quem decide | Quem guarda | Quem consome |
|---|---|---|---|
| Separação para montagem | Planejamento (`SeparationService`, `AssemblyRules`) | Estoque (`assembly_separation`, `assembly_component`) | Produção (roteiro do produto, conferência e encerramento, por `AssemblyStock`) |
| Separação de kit | Planejamento (`SeparationService`) | Estoque (`assembly_separation`, `bundle_component`) | Produção (roteiro do kit, conferência e encerramento, por `AssemblyStock`) |
| Separados para kit / Usados em kits | Planejamento separa; Produção usa, na conferência | Estoque (`finished_stock`) | Vendas e Planejamento (`KitBalance`) |
| Em disputa por recontagem | Produção (`RecountStock`) | Estoque (`finished_stock.disputed`) | Vendas e Planejamento (`KitBalance`) |
| Reserva | Produção, ao liberar a OS; Estoque, na cobertura da falta | Estoque (`stock_reservation`) | Produção (`StockReservations`) e Planejamento (`MaterialBalances`) |
| Cobertura da falta | Estoque (`ShortageCoverage`), na ordem das OS que a Produção informa (`WaitingOrders`) | Estoque (`stock_reservation`) | Produção (a falta que resta na OS) |
| Baixa automática | Produção (`MaterialUse`) | Estoque (`stock_movement`); a Produção guarda o previsto e o real (`production_report_material`) | Planejamento (consumo, por `MaterialBalances`) |
| Estoque negativo | Estoque, na baixa que a Produção pede | Estoque (`stock_account`, `stock_movement`) | Painel (`NegativeStock`) |
| Sobra | Produção (perda informada no encerramento) | Estoque (`stock_reservation`) | Produção (as OS com falta, pela cobertura) |
| Sobra da OS | Produção (`ProductionOrder.leftoverParts`) | Estoque (`piece_movement`) | Produção (as outras OS, pela reserva automática) e Planejamento (`PartStock`) |
| Peça guardada pela OS | Produção (`ProductionOrder.heldParts`, `HeldParts`) | Produção (`production_order`, os apontamentos e as conferências) | Estoque (`CompletedParts`) e Planejamento (`SeparableOrder`) |
| Intermediário | Produção (conferência da OS) | Estoque (`internal_receipt`, `internal_consumption`) | Custos e Planejamento (`InternalProductionStock`) |
| OS de produto intermediário | Engenharia, o que ela produz e leva; Produção, a OS | Produção (`production_order`) | Custos (estimativa e custo final) e Planejamento (em produção) |
| Ficha técnica / versão publicada | Engenharia | Engenharia (`publication`); a OS copia a versão | Produção, Planejamento, Custos e Estoque (`ProductionCatalog`) e Produtividade (`StageTimes`) |
| Etapa do roteiro | Engenharia | Engenharia (`publication`); a OS copia (`production_order`) | Produção (Kanban e apontamento), Terceiros (etapa mandada) e Painel (`StageLocator`) |
| Setor da etapa | Engenharia escolhe entre os setores da Fábrica; Produção resolve a etapa sem setor (`StageSectors`) | Engenharia (`publication`); a OS copia (`production_order`) | Produção, Painel (`StageLocator`) e Produtividade (`StageOutput`) |
| Parâmetro da etapa | Engenharia | Engenharia (`publication`); a OS copia (`production_order`) | Produção (previsão do cartão) e, pelos minutos e materiais, Custos (`CompositionCatalog`) e Produtividade (`StageTimes`) |
| Parâmetro do setor | Fábrica | Fábrica (`sector.parameters`) | Engenharia (`PlantSectors`) |
| A cada / ciclo | Kernel (`minutesEach`) | Engenharia (`publication`) | Custos (`CompositionCatalog`) e Produtividade (`StageTimes`) |
| Roteiro do produto | Engenharia | Engenharia (`publication`); a OS copia (`production_order.product_steps`) | Produção, Planejamento (`SeparationRoute`) e Terceiros (`ProductionOrders`) |
| Produto do kit | Engenharia | Engenharia (`publication`); a OS copia (`production_order.bundle_lines`) | Produção, Planejamento (separação e quinzena) e Custos (`CompositionCatalog`) |
| Usado em (material) | Engenharia (fichas em vigor) | Engenharia (`publication`) | Estoque (`StockCatalog.materialUses`) |
| Etapa feita por terceiro / no terceiro | Terceiros (remessa, devolução e perda) | Terceiros (`external_shipment`, `external_return`) | Produção (`ExternalKitBacklog.partnerSteps`) |
| Tempo medido | Produção, com os trechos de trabalho da Fábrica (`SectorShifts`) | Produção (`production_stage_report.worked_minutes`) | Produtividade (`StageOutput`) |
| Condições de venda do canal | Custos | Custos (`sales_channel`, `product_channel_price`, `product_base_price`) | Vendas (`SalesChannelDirectory`) |
| Preço em uso | Compras | Compras (`material_purchase`, `material_price`) | Custos (`PurchasePrices`) e Estoque (`PricesInUse`) |
| Venda, expedição, devolução | Vendas | Vendas (`product_sale`, `sale_dispatch`, `sale_return_event`); o saldo fica no Estoque (`finished_stock`) | Planejamento (`SalesHistory`) e Painel (`sales_management_posting`, `sales_shift_event`) |

## Consequências

- Quem muda uma regra começa pela coluna "Quem decide"; quem muda uma tabela, pela "Quem guarda".
- Um termo novo com dois donos custa uma linha a mais no mesmo PR.
- `scripts/documentation.py` reprova o termo com mais de um dono sem linha, a linha incompleta e a de termo que não está no glossário; os casos errados estão no `test_documentation.py`. O conteúdo da linha fica com a revisão.

## Justificativa na documentação

A divisão dos papéis é decisão do projeto. A documentação sustenta o mecanismo que a cumpre.

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): a dependência `api` aparece na compilação de quem consome, e a `implementation` não vaza para ela. É o que separa os papéis no código: quem consome compila com o contrato `-api` e não alcança a regra de quem decide nem a tabela de quem guarda.
