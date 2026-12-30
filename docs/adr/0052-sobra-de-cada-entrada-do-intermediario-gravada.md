# 0052: a sobra de cada entrada do intermediário fica gravada

Data: 30/12/2026. Situação: aceita. Aplica à entrada do intermediário o que o [ADR 0046](0046-saldo-de-material-gravado-na-conta.md) fez com o físico da conta.

## Contexto

A baixa de um produto intermediário usa as entradas dele na ordem em que chegaram, e por isso pergunta quanto resta de cada uma. A resposta saía da história: todas as entradas do material, com todas as baixas de cada uma e o estorno de cada baixa. A entrada já usada inteira continuava na conta, e a leitura crescia com o uso. No CI, 500 entradas usadas a mais levaram a leitura de 39 para 4.731 linhas, com o mesmo resultado: nenhuma sobra.

## Decisão

- `internal_receipt.consumed` guarda quanto as baixas em pé usaram da entrada. `internal_receipt.remaining` (`accepted - consumed`) é calculada pelo banco, com o índice `(plant_id, material_id, remaining)`. A leitura (`JdbcInternalLots.remaining`) busca só as que têm sobra, na ordem do extrato, e indica o índice com `force index`.
- **Quem soma é o banco**, na mesma instrução e na mesma transação. `internal_consumption_uses_lot` soma cada baixa na entrada; `stock_movement_returns_lots` devolve a cada entrada o que a baixa estornada tinha dado.
- A restrição `ck_internal_receipt_consumed` mantém o usado entre zero e o aceito.
- A conferência continua só com inclusão: `internal_receipt_append_only_update` recusa a mudança de qualquer outra coluna (`StockLedgerRegressionTest.anInternalReceiptOnlyChangesWhatItsConsumptionsUsed`).
- A ordem das travas não muda. Quem baixa ou estorna já travou a conta do material (ADR 0010), e as entradas são dela.

### Alternativas recusadas

- **Ler só o que tem sobra, sem coluna nova.** Se a entrada tem sobra depende das baixas e dos estornos, que estão em outras tabelas. Nenhum índice responde a isso, e a leitura teria de abrir cada entrada.
- **A marca `settled_at` do [ADR 0051](0051-total-dos-lotes-de-terceiros-ja-liberados.md).** O lote de terceiros liberado não volta a abrir; a entrada usada volta, quando a baixa é estornada. A versão anterior da API estornaria sem limpar a marca, e a sobra sumiria da leitura. A quantidade mantida pelo gatilho acompanha as duas versões.

## Migração e volta

A `V10` do ERP cria as colunas com zero, cria os gatilhos, grava em toda entrada a soma inteira das baixas sem estorno e só então cria a restrição. Se a versão anterior atende durante a migração, a baixa ou o estorno que ela grava no meio não é recusado, e a soma inteira o inclui. A versão anterior roda sobre o esquema novo: não conhece as colunas, segue lendo a história, e os gatilhos mantêm a sobra em dia.

A consulta que compara o gravado com as baixas está em [deploy.md](../deploy.md#conferir-a-sobra-das-entradas-do-intermediário).

## Consequências

- O peso da baixa acompanha as entradas com sobra, e não a história do material.
- Cada baixa grava também as entradas que usou, e cada estorno, as que devolveu.
- O comando `insert ... select` que grava baixas não pode ler `internal_receipt`, porque o gatilho muda essa tabela. A API grava uma baixa por vez, com os valores prontos.
- Protegem a decisão: `HistoryReadsTest.spentLotsNeverMakeTheConsumptionHeavier` (as linhas lidas e a volta da sobra no estorno), `SettledPartsCheck` (refaz a soma ao fim de cada classe da integração), `BoundariesTest.partTotalsHaveOneWriter` (nenhum comando do código grava `consumed`) e `RecentUpgradeTest.theLotKeepsWhatItsConsumptionsUsedAfterTheUpgrade` (o preenchimento).

## Justificativa na documentação

- [MariaDB: colunas geradas](https://mariadb.com/docs/server/reference/sql-statements/data-definition/create/generated-columns): a coluna gravada aceita índice e não aceita valor informado, e a expressão não pode ter subconsulta. Por isso o usado é uma coluna comum, mantida por gatilho, e só a subtração é gerada.
- [MariaDB: visão geral dos gatilhos](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/trigger-overview): com um mecanismo transacional, o gatilho roda na mesma transação da instrução que o disparou, e o erro nele impede a instrução.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): `or replace` troca o gatilho que já existe, e pode haver vários para o mesmo momento e evento. O do estorno convive com o que soma o físico da conta.
- [MariaDB: CHECK](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): a restrição é avaliada antes de incluir ou atualizar a linha, e, se der falso, a linha não é gravada.
- [MariaDB: FORCE INDEX](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/force-index): só os índices indicados são considerados, e a leitura da tabela inteira passa a contar como muito cara.
