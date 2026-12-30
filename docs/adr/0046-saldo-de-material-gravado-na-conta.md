# 0046: o saldo de material fica gravado na conta

Data: 30/12/2026. Situação: aceita.

## Contexto

O físico de um material era a soma do razão inteiro dele (`stock_movement`) a cada leitura, e o reservado, a soma de todas as reservas, inclusive as das OS encerradas. A lista do estoque, os alertas do Painel, a quinzena e cada baixa do Kanban ficavam mais pesados a cada OS produzida, sem que o saldo mostrado dependesse das antigas. O razão só cresce: ninguém apaga lançamento.

## Decisão

- **O físico fica na conta.** `stock_account.physical decimal(18,6)`, a mesma precisão do lançamento, então a soma não arredonda.
- **Quem soma é o banco.** O gatilho `stock_movement_physical`, depois de cada inclusão no razão, soma a quantidade na conta. É a mesma instrução e a mesma transação do lançamento: os dois são gravados, ou nenhum. Vale para toda linha, venha da API, de um script ou da versão anterior. No código há um só ponto que grava o razão, `JdbcMaterialAccounts.append`, e ele não precisa saber da soma.
- **A ordem das travas não muda.** Todo comando já trava a conta antes de lançar (ADR 0010), e o gatilho grava essa mesma linha.
- **O que resta da reserva é uma coluna calculada.** `stock_reservation.remaining` (`quantity - consumed - relinquished`), gravada pelo banco, com o índice `(plant_id, remaining, material_id)`: a leitura do reservado busca só as que ainda prendem algo.
- **A janela de consumo começa pela data.** Com o índice `(plant_id, kind, occurred_at)`, as baixas vêm do intervalo, e a devolução de cada uma é buscada pela baixa que ela desfez (`source_id`). A regra é a de antes: a devolução desconta no instante da baixa, mesmo que o estorno tenha sido depois do intervalo, e o estorno de uma baixa anterior a ele não conta.
- **A OS do alerta vem pelo extrato do material.** A última baixa sem devolução de cada material negativo é buscada pelo índice `stock_movement_page` (`plant_id, material_id, sequence_id`), dirigido com `force index`. Sem isso o banco preferia a chave primária, que já dá a ordem, e percorria o razão de todas as fábricas até achar uma baixa daquele material.
- **Ninguém mais grava o físico.** `BoundariesTest.onlyTheLedgerMovesTheBalance` reprova o comando do código que o escreva: contaria duas vezes, ou sem lançamento.

Alternativa recusada: somar no repositório, num segundo comando ao lado do lançamento. Seria atômico, mas a versão anterior da API, que volta quando uma publicação falha, lançaria sem somar, e o saldo ficaria errado sem aviso.

## Migração e volta

- A `V8` do ERP cria a coluna com zero, cria o gatilho e depois grava em cada conta a soma do razão. A conta sem lançamento fica em zero. Lançamento sem conta não existe: a chave estrangeira recusa. A soma que não coubesse na coluna pararia a migração.
- A API migra ao subir, antes de atender. Com o gatilho antes do preenchimento, que grava a soma inteira em vez de acrescentar, um lançamento da versão anterior no meio da troca não fica de fora.
- A versão anterior roda sobre o esquema novo: não conhece as colunas, segue somando o razão, e o gatilho mantém a conta em dia.
- Carga com o razão e a conta juntos, num banco que já tem o gatilho, soma duas vezes: a conta vem somada, e cada lançamento soma de novo. A cópia inteira do `mariadb-dump` não passa por isso, porque cria os gatilhos de cada tabela depois das linhas dela. O arquivo de saída de um cliente (`offboard_tenant.py`) leva só linhas, para um banco que pode ter os gatilhos ou não; por isso termina refazendo o físico pela soma do razão nas fábricas do grupo, o que dá certo nos dois casos. Qualquer outra carga parcial faz o mesmo no fim.
- A consulta que compara a conta com o razão está em [deploy.md](../deploy.md#conferir-o-físico-dos-materiais), para depois da entrega da `V8`, de uma restauração e de uma carga.

## Consequências

- O peso dessas leituras acompanha as contas da fábrica, as reservas em aberto e as baixas do intervalo, não o histórico.
- Um custo ainda cresce com o histórico: `movementCount` conta os lançamentos do material a cada entrada, estorno e abertura do extrato. É a contagem de um material só, pelo índice, e não a da fábrica.
- Cada lançamento grava uma linha a mais, que a transação já tinha travado.
- Uma correção feita à mão no razão, com os gatilhos retirados, tem de corrigir a conta junto.
- `StockLedgerRegressionTest.theAccountBalanceMatchesTheLedger` confere a conta contra o razão depois de cada comando, e a classe inteira confere de novo ao fim de cada teste. `MaterialBalanceTest` compara as leituras com o cálculo anterior e conta as linhas que o banco lê com pouco e com muito histórico. `RecentUpgradeTest.theStoredBalanceMatchesTheLedgerAfterTheUpgrade` confere o preenchimento sobre um razão gravado pela versão anterior.

## Justificativa na documentação

- [MariaDB: FORCE INDEX](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/force-index): limita a escolha do banco aos índices citados. A página não fala de `order by`; que a ordem também passa a vir do índice foi visto no plano do 11.8, e `MaterialBalanceTest.readingsNeverWalkTheLedger` guarda isso.
- [MariaDB: visão geral dos gatilhos](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/trigger-overview): com um mecanismo transacional, o gatilho roda na mesma transação da instrução que o disparou, e o erro nele impede a instrução. É o que mantém o razão e a conta iguais.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): o gatilho de inclusão dispara a cada linha nova, e `NEW` dá os valores dela.
- [MariaDB: colunas geradas](https://mariadb.com/docs/server/reference/sql-statements/data-definition/create/generated-columns): a coluna gravada é recalculada quando a linha é incluída ou alterada, aceita índice, e não aceita valor informado; a expressão não pode ter subconsulta nem função não determinística. A de `remaining` só subtrai colunas da mesma linha.
- [MariaDB: DECIMAL](https://mariadb.com/docs/server/reference/data-types/numeric-data-types/decimal): é um número exato, e no modo estrito, que é o padrão, o valor que não cabe dá erro. Por isso a soma não arredonda, e a que não coubesse pararia a migração.
- [MariaDB: chaves estrangeiras](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys): cada linha da tabela filha tem de achar a linha-mãe, e a que não acha é recusada. É o que garante que todo lançamento tem conta.
- [MariaDB: ALTER TABLE](https://mariadb.com/docs/server/reference/sql-statements/data-definition/alter/alter-table): várias mudanças numa instrução só refazem a tabela uma vez, e é assim que a coluna da reserva e o índice dela entram.
- [MariaDB: EXISTS transformado em IN](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/subquery-optimizations/exists-to-in-optimization): ligada por padrão, a troca deixa o banco materializar a subconsulta, que aqui seria o razão. Por isso a leitura que diz se a conta tem lançamento busca uma linha por conta, com `limit 1`, em vez de `exists`.
