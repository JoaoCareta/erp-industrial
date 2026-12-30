# 0006: uma visão do banco lê outro contexto só por visões publicadas

Data: 02/12/2026. Situação: aceita.

## Contexto

As fronteiras do código eram verificadas (`BoundariesTest`, `TableOwnershipTest`), mas as visões do banco cruzavam contextos sem ninguém ver. `shift_event` e `management_posting`, do Painel, liam tabelas de Produção, Vendas, Compras, Estoque, Engenharia e Terceirização. As visões de autoria (`stage_report_author`, `internal_receipt_author`, `kit_correction_author`) liam `account`, do Access. Mudar uma coluna de `product_sale` podia quebrar o Painel sem que nenhum teste de arquitetura avisasse.

## Decisão

- Cada contexto publica visões de leitura, que são para o banco o que a `api` é para o código (V58):
  - Access: `account_display`. Engineering: `item_label`. Production: `order_label`, `production_shift_event`.
  - Stock: `stock_reversal`. Sales: `sales_shift_event`, `sales_management_posting`.
  - Purchasing: `purchasing_shift_event`. Outsourcing: `outsourcing_management_posting`.
- Uma visão lê tabelas do próprio dono e visões publicadas dos outros, nunca tabelas alheias.
- `shift_event` e `management_posting` continuam sendo o modelo de leitura do Painel, mas só reúnem (`union all`) o que os donos publicam.
- O adaptador de persistência continua restrito às tabelas e visões do próprio contexto; as visões publicadas servem a outras visões, não a SQL de outro contexto.
- A chave estrangeira e o gatilho também atravessam, e cada um que atravessa está na tabela abaixo, com o motivo. A chave só garante que a linha citada existe; quem decide com o dado alheio continua a pedi-lo pela `api`.

### Chaves e gatilhos que alcançam outro contexto

A segunda coluna traz a tabela de onde sai a chave ou o nome do gatilho.

| Tabela alcançada | De onde | Por quê |
|---|---|---|
| `plant` | `cost_stage_rate`, `external_settled_total`, `finished_stock`, `machine`, `material_price`, `piece_account`, `product_base_price`, `product_channel_price`, `production_order`, `sales_channel`, `stock_account`, `production_order_plant_number`, `stock_account_group` | Todo dado é de uma fábrica cadastrada. Os dois gatilhos leem o grupo dela, para a linha nunca ficar com o grupo de outra. |
| `plant_lock` | `production_order_plant_number`, `external_shipment_plant_lot_number` | O número da OS e o do lote são o seguinte da fábrica, contado com a trava dela ([ADR 0042](0042-trava-da-fabrica-em-linha-propria.md)). |
| `business_group` | `catalog_lock`, `item` | O catálogo e a trava dele são do grupo. |
| `item` | `external_shipment`, `finished_stock`, `piece_account`, `product_base_price`, `product_channel_price`, `production_order`, `stock_account` | O item citado por um preço de venda, um lote, uma OS ou uma conta de estoque não sai do cadastro. |
| `item` | `material_price` | O preço digitado é do material e sai com ele: a chave apaga em cascata. O material comprado fica pela conta de estoque. |
| `publication` | `production_order` | A OS guarda a versão da ficha com que foi criada, e a versão usada fica. |
| `production_order` | `assembly_separation`, `external_shipment`, `internal_order_cost`, `external_return_settled_parts`, `external_supplement_settled_parts` | O custo, o lote e a separação são de uma OS que existe. Os dois gatilhos recusam o lançamento do terceiro numa OS cujas peças já estão no total gravado ([ADR 0045](0045-pecas-das-os-encerradas-num-total-gravado.md)). |
| `finished_kit_receipt` | `external_return` | A devolução do terceiro guarda a conferência que ela gerou. |
| `finished_kit_receipt` | `assembly_receipt` | A baixa da separação cita a conferência que a causou. |
| `piece_account` | `production_settled_part` | O total das OS encerradas é de uma peça que já tem conta no Estoque. |
| `stock_movement` | `external_return`, `material_purchase` | A compra e a devolução do terceiro citam a entrada que fizeram no estoque. |
| `finished_stock` | `product_sale` | A venda sai da conta de acabados do produto, que existe antes dela. |
| `internal_order_cost` | `internal_receipt` | O intermediário só entra no estoque com o custo da OS dele. |

## Consequências

- `TableOwnershipTest.viewsReadOtherContextsOnlyThroughPublishedViews` lê as migrações, toma a definição mais recente de cada visão e falha se ela citar tabela de outro contexto fora da lista `published`.
- `TableOwnershipTest.keysAndTriggersCrossOnlyWhereDeclared` lê as chaves e os gatilhos de `db/erp`, com o que cada migração tira ou troca, e os compara com a tabela acima, nos dois sentidos: reprova o que atravessa sem motivo escrito e a linha que não vale mais. O caso errado está no `HarnessSelfTest`.
- Publicar uma visão nova é uma decisão explícita: entra na lista `published` do teste e neste ADR.
- O dono pode mudar suas tabelas desde que mantenha as colunas da visão publicada.
- Não se optou por um modelo de leitura alimentado por eventos: as visões já dão o resultado sem dado duplicado, e os eventos de negócio (`PlantEvent`) servem para avisar o Painel, não para reconstruir o histórico.

## Justificativa na documentação

- [MariaDB: CREATE VIEW](https://mariadb.com/docs/server/server-usage/views/create-view): a visão pode ler tabelas ou outras visões, com nomes de coluna próprios, e a definição fica congelada na criação: coluna nova na tabela não aparece nela. A visão publicada funciona assim como contrato do dono, e as visões do Painel se apoiam nela.
