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

## Consequências

- `TableOwnershipTest.viewsReadOtherContextsOnlyThroughPublishedViews` lê as migrações, toma a definição mais recente de cada visão e falha se ela citar tabela de outro contexto fora da lista `published`.
- Publicar uma visão nova é uma decisão explícita: entra na lista `published` do teste e neste ADR.
- O dono pode mudar suas tabelas desde que mantenha as colunas da visão publicada.
- Não se optou por um modelo de leitura alimentado por eventos: as visões já dão o resultado sem dado duplicado, e os eventos de negócio (`PlantEvent`) servem para avisar o Painel, não para reconstruir o histórico.

## Justificativa na documentação

- [MariaDB: CREATE VIEW](https://mariadb.com/docs/server/server-usage/views/create-view): a visão pode ler tabelas ou outras visões, com nomes de coluna próprios, e a definição fica congelada na criação: coluna nova na tabela não aparece nela. A visão publicada funciona assim como contrato do dono, e as visões do Painel se apoiam nela.
