# 0053: os movimentos do período partem da fábrica e da data

Data: 30/12/2026. Situação: aceita. Completa o [ADR 0006](0006-visoes-publicadas.md), das visões publicadas, com a regra de leitura delas.

## Contexto

O Painel lê os movimentos de um período por uma visão, `shift_event`, que reúne as visões de Produção, Vendas e Compras. Cada ramo tem a própria data: a da criação da OS, a do apontamento, a do estorno, a da conferência, a da correção, a da venda, a da compra. O plano da consulta, medido com o volume de um ano, mostrou duas coisas:

- O banco leva o filtro de fábrica, tipo e período para dentro de cada ramo, também na visão que lê outra visão.
- Em três ramos não havia índice que atendesse a data: a criação da OS, o estorno do apontamento e o estorno da compra. Neles, o período de um dia lia todas as OS da fábrica e todos os lançamentos de material. A correção de unidades tinha índice só pelo estado, e lia todas as que valem.

A conferência das leituras não via essa consulta, porque ela começa por `set statement max_statement_time`.

## Decisão

- **Todo ramo de uma visão lida por período tem um índice que começa pela fábrica e pela data.** A `V11` cria os que faltavam: `production_order (plant_id, created_at)` e `production_report_reversal (plant_id, occurred_at)`.
- **A data que sai de uma conta vira coluna.** A correção de unidades vale desde a decisão ou, sem ela, desde o registro. `kit_correction.applied_at` guarda essa data, calculada pelo banco e nula enquanto a correção não vale, com o índice `(plant_id, applied_at)`.
- **O apontamento é lido antes da OS dele.** A visão fixa essa ordem com `straight_join`: num período de 30 dias, conforme a estimativa do momento, o banco partia de todas as OS e relia os apontamentos de cada uma. Entre o índice da data e a tabela inteira, quem escolhe continua sendo o banco: num período que é boa parte da história, ler a tabela de uma vez custa menos.
- **O estorno parte do próprio lançamento, e não do que ele desfaz.** O da compra sai de `stock_reversal` pelo tipo `reversal` e pela data, com o índice `(plant_id, kind, occurred_at)` do [ADR 0046](0046-saldo-de-material-gravado-na-conta.md), e só então acha a compra. A visão `stock_reversal` passa a publicar o tipo. A devolução de uma baixa (`return`) nunca desfaz uma compra: a baixa que ela desfaz não é entrada.
- **A conferência vê a consulta com limite de tempo**, e o comando que ela não reconhece reprova ([ADR 0013](0013-harness-confere-o-comportamento.md)).

As linhas, os valores e a ordem das respostas não mudam.

### Alternativas recusadas

- **Uma consulta por ramo na API, sem a visão.** O filtro já chega a cada ramo. Trocar a visão por sete consultas traria para o Painel as tabelas dos outros contextos, que o ADR 0006 tirou dali.
- **Uma tabela de movimentos, gravada por gatilho.** Duplicaria a história inteira para resolver o que um índice resolve.

## Migração e volta

A `V11` só acrescenta índices e uma coluna calculada e troca três visões. A coluna gravada refaz a tabela `kit_correction` inteira, e quem grava ou resolve uma recontagem nesse momento pode esperar a cópia acabar; a tabela tem uma linha por recontagem, e a cópia é curta. A versão anterior da API roda sobre o esquema novo: lê as mesmas visões pelas mesmas colunas e não grava a coluna calculada, que nenhuma instrução precisa citar.

## Consequências

- O período de um dia não cresce com as OS encerradas (`ReadsStayFlatTest.closedOrdersNeverMakeAReadHeavier`); a medida está em [Leituras com o volume de um ano](../qa/leituras-volume-de-um-ano-2026-12-30.md).
- Cada OS, cada estorno de apontamento e cada correção gravam também um índice.
- Um ramo novo sem índice por data reprova na integração (`readsUseAKey`), na classe que o exercita.
- O período longo continua lendo e mandando todas as linhas dele, até o limite de um ano, e o tempo dele quase não muda.

## Justificativa na documentação

- [MariaDB: condição levada para a tabela derivada](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/optimizations-for-derived-tables/condition-pushdown-into-derived-table-optimization): a condição de fora entra na tabela derivada ou na visão que não pode ser juntada à consulta, e isso vem ligado. A página não fala de `union`; que o filtro chega a cada ramo foi conferido no plano.
- [MariaDB: forçar o plano da consulta](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/index-hints-how-to-force-query-plans): `select straight_join` lê as tabelas na ordem escrita no `from`.
- [MariaDB: colunas geradas](https://mariadb.com/docs/server/reference/sql-statements/data-definition/create/generated-columns): a coluna gravada aceita índice, a expressão tem de ser determinística, e o modo estrito recusa valor informado nela.
- [MariaDB: CREATE VIEW](https://mariadb.com/docs/server/server-usage/views/create-view): `or replace` troca a visão que já existe, e a definição fica congelada na criação. Por isso a coluna nova de `stock_reversal` só existe depois de a visão ser recriada.
- [MariaDB: ANALYZE FORMAT=JSON](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain-format-json): o plano em JSON mostra a condição de cada tabela e as partes da chave usadas, e o `analyze` acrescenta os números da execução. Foi assim que se conferiu cada ramo.
