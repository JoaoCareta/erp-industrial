# 0051: o total dos lotes de terceiros já liberados fica somado

Data: 30/12/2026. Situação: aceita. Acrescenta uma trava à ordem do [ADR 0010](0010-toda-acao-e-atomica.md); a migração segue o [ADR 0011](0011-migracoes-por-modulo.md).

## Contexto

O resumo de Terceiros mostra os totais de todos os lotes da fábrica, e o Painel, os que ainda têm algo a voltar. As duas leituras refaziam a conta lote a lote, com os retornos de cada um. O lote liberado não muda mais, mas continuava na conta: a leitura crescia com a história da fábrica, e o número era o mesmo.

## Decisão

- `external_settled_total` guarda, por fábrica e unidade de contrato, a soma dos lotes já liberados: quantos são, o planejado, o entregue e o perdido. O pendente deles é zero.
- `JdbcExternalLots.release` libera o lote, grava `external_shipment.settled_at` e soma o lote no total, na mesma transação. Passam por ele a última devolução e o encerramento com a perda. O `update` só pega o lote ainda não liberado, então cada um entra uma vez.
- O resumo é um `select` só: o total mais os lotes sem `settled_at`, um a um. O Painel lê só estes. O resumo por terceiro lê estes e, dos somados, só os do período pedido, pelo índice da liberação ou do envio; o nome de cada terceiro vem do último lote dele, pelo índice `(plant_id, partner, plant_lot_number)`.
- As três consultas indicam o índice `(plant_id, settled_at)` com `force index`. O lote que acaba de ser somado deixa no índice uma entrada velha, que o banco apaga depois. Até lá ela entra na estimativa, e o otimizador troca o índice pela chave primária, que lê todos os lotes da fábrica. Medido no CI, com um lote em aberto e 35 somados: 37 linhas pela chave primária e 3 pelo índice; 3 segundos depois o plano se corrigia sozinho.
- O lote sem `settled_at` é sempre contado. O caminho que liberar um lote sem passar pelo total custa linhas lidas, e o número continua certo.
- O banco guarda o lote somado: a restrição `ck_external_shipment_settled_released` só aceita `settled_at` no lote liberado, e os gatilhos `*_settled_lot` recusam retorno e complemento nele e a mudança de `settled_at`.
- O total é a **última trava** do comando, depois da ordem do ADR 0010: OS, peças, materiais, acabados, total. A linha dele é de todos os lotes da fábrica, e comandos de OS diferentes só se encontram nela. Nada é travado depois, então ela não fecha um ciclo.
- A soma do lote é lida num comando e gravada em outro, com os valores prontos. Num `insert ... select`, o retrato do `select` é tirado antes da espera pela linha do total; quando outro lote a muda nesse meio tempo, o banco recusa com o erro 1020. `lotsOfTwoOrdersThatEndTogetherAreBothInTheTotal` pegou isso no CI, em `READ COMMITTED`.

### Alternativa recusada

Um índice de cobertura em `external_shipment` e `external_return` tiraria a ida à tabela, mas o resumo ainda leria uma entrada por lote e por retorno. A leitura ficaria mais barata e continuaria crescendo.

## Lotes antigos

A migração não preenche `settled_at` nem o total. Pela M6 do ADR 0011, esquema e dados não vão juntos, e aqui o dado não faz falta: os lotes liberados antes da `V9` seguem contados um a um, com o mesmo resultado. São um custo fixo, que não cresce. Se ele pesar, o preenchimento é uma migração própria.

## Versão anterior e volta

A versão anterior, no ar durante a troca ou de volta depois dela, não conhece a coluna nem a tabela:

- ela conta todos os lotes, somados ou não, e mostra os mesmos números;
- o lote que ela libera fica sem `settled_at` e fora do total. Quando esta versão volta, ele é contado um a um;
- a liberação dela só pega lote sem `release_event`, então não toca num lote já somado; o retorno e o complemento num lote liberado ela já recusa.

## Conferir e refazer o total

Esta consulta compara o total com a visão que soma lote a lote. Sem linhas, os dois são iguais. `HistoryReadsTest` a roda depois de cada caminho.

```sql
select plant_id, contract_unit, sum(lots) more_lots, sum(planned) more_planned, sum(delivered) more_delivered,
       sum(lost) more_lost
from (select plant_id, contract_unit, lots, planned, delivered, lost from external_settled_total
      union all
      select b.plant_id, b.contract_unit, -1, -b.quantity, -b.delivered, -b.lost
      from external_lot_balance b join external_shipment s on s.plant_id = b.plant_id and s.id = b.id
      where s.settled_at is not null) d
group by plant_id, contract_unit
having more_lots <> 0 or more_planned <> 0 or more_delivered <> 0 or more_lost <> 0;
```

Para refazer, com a API parada e numa transação só (sem ela, o cliente confirma cada comando sozinho), apague as linhas do total e inclua a soma dos lotes com `settled_at`:

```sql
start transaction;
delete from external_settled_total;
insert into external_settled_total (plant_id, contract_unit, lots, planned, delivered, lost)
select b.plant_id, b.contract_unit, count(*), sum(b.quantity), sum(b.delivered), sum(b.lost)
from external_lot_balance b join external_shipment s on s.plant_id = b.plant_id and s.id = b.id
where s.settled_at is not null
group by b.plant_id, b.contract_unit;
commit;
```

## Consequências

- O resumo e o Painel leem os lotes em aberto, os antigos e uma linha por unidade de contrato. O resumo por terceiro lê também os somados do período: com o período aberto nas duas pontas, são todos.
- Duas liberações da mesma fábrica e unidade de contrato esperam uma pela outra na linha do total, do fim do comando até o commit.
- O banco não confere a soma: quem gravar `settled_at` sem somar tira o lote das leituras. Por isso só `release` grava a coluna, e a consulta acima mostra a diferença.
- `HistoryReadsTest` protege a decisão: `settledLotsNeverMakeTheReadsOfPartnersHeavier`, `aLotIsSettledOnceByEveryPathThatClosesIt`, `aLotReleasedOutsideTheTotalIsStillCounted`, `nothingReopensASettledLot`, `aReturnAndASupplementTogetherNeverLoseAnOpenLot` e `lotsOfTwoOrdersThatEndTogetherAreBothInTheTotal`.

## Justificativa na documentação

- [MariaDB: INSERT ... ON DUPLICATE KEY UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update): sem a chave, inclui; com ela, atualiza a linha que existe, e `VALUES()` dá o valor que seria incluído. É como o total nasce e cresce com a mesma instrução.
- [MariaDB: erro 1020](https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1000-to-1099/e1020): com `innodb_snapshot_isolation`, ligada por padrão no 11.8, o banco recusa mudar a linha que outra transação mudou depois do retrato. A página só cita `REPEATABLE READ` e `SERIALIZABLE`; no `insert ... select`, o CI mostrou o mesmo erro em `READ COMMITTED`.
- [MariaDB: CHECK](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): a restrição é avaliada antes de incluir ou atualizar a linha, e, se der falso, a linha não é gravada. É o que impede somar um lote em aberto ou desfazer a liberação de um somado.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): pode haver vários gatilhos para o mesmo momento e evento, e o novo roda por último. Os da `V9` convivem com os que já existiam.
- [MariaDB: limpeza do InnoDB](https://mariadb.com/docs/server/server-usage/storage-engines/innodb/innodb-purge): mudar uma coluna indexada cria uma entrada nova no índice e marca a velha, que as threads de limpeza apagam depois. A página não fala da estimativa; quem a mostrou foi a medida acima.
- [MariaDB: MIN/MAX com GROUP BY](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizer/minmax-optimization): o banco salta de um grupo ao outro no índice quando as colunas do `group by` são as do começo dele, na ordem, e o `max` é da coluna seguinte. Por isso o `group by` dos nomes de terceiros repete a fábrica: sem ela, a CI mediu uma linha lida por lote.
- [MariaDB: FORCE INDEX](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/force-index): só os índices indicados são considerados, e a leitura da tabela inteira passa a contar como muito cara.
- [MariaDB: EXPLAIN](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain): `Using index` diz que só o índice foi lido, sem a linha da tabela. Não diz que menos entradas foram lidas, e é por isso que o índice de cobertura não resolve.
- [MariaDB: níveis de isolamento](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-transaction): em `READ COMMITTED`, cada leitura tem o próprio retrato. O total e os lotes em aberto precisam sair do mesmo retrato, por isso o resumo é um `select` só.
