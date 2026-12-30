# 0045: as peças das OS encerradas ficam num total gravado

Data: 30/12/2026. Situação: aceita.

## Contexto

O saldo de uma peça soma o que as OS concluíram e montaram, os movimentos manuais e o que as separações usaram. Tudo era contado pela história inteira a cada leitura: cada apontamento, conferência, volta do terceiro e movimento de todas as OS, também das encerradas há meses. O estoque de peças, o Painel e o Planejamento ficavam mais pesados a cada OS encerrada, sem que elas mudassem de uma leitura para outra.

A OS encerrada não aponta mais, mas a história dela ainda muda: a recontagem corrige a conferência, e o lote do terceiro ainda aceita volta e reposição. Um total que não acompanhasse esses casos mostraria peça que não existe.

## Decisão

- **A OS entra no total quando se encerra.** `production_settled_part` guarda, por fábrica e peça, as concluídas (`completed`) e as montadas (`assembled`) das OS encerradas. `production_order.parts_settled_at` diz quais já entraram. A encerrada não guarda nem reserva peça, então as duas contas bastam, e o que as separações dela usaram entra em `assembled` (`assembly_separation.settled` as tira da leitura das separações).
- **Uma conta só.** A parcela da OS sai de `CompletedOrderParts.counted`, com as mesmas regras do domínio que contam as abertas. Não há segunda fórmula em SQL.
- **Um caminho só.** `SettledParts` soma no encerramento e, em `revise`, envolve toda mudança posterior: trava as peças da OS, tira do total a conta de antes, faz a mudança e soma a de depois, na mesma transação. A recontagem o chama direto; Terceiros, por `KitReceiving.revising`. O total que não cobre a parcela interrompe a operação, em vez de gravar outro número.
- **A ordem das travas é a de sempre** (ADR 0010): OS, peças em ordem, materiais, acabados. O encerramento passa a travar todas as peças que a OS soma, antes dos materiais. A leitura das telas é numa transação `REPEATABLE READ`: vê a OS aberta com a história ou encerrada com o total, nunca as duas nem nenhuma.
- **Os movimentos de peças são somados pelo banco.** `piece_movement_total` guarda a soma por peça, etapa, tipo e tipo do movimento estornado. O gatilho `piece_movement_into_total` a mantém na mesma instrução do movimento. O histórico, o custo médio e o movimento por id continuam no razão.
- **O banco recusa a mudança que pularia o caminho.** Três gatilhos recusam, na OS já somada, mudar a quantidade efetiva de uma conferência e incluir volta ou reposição de lote por etapa ou por unidade. O `revise` desfaz a marca antes de mudar, por isso passa.

Alternativas recusadas: somar no total por gatilho também as OS (a conta é regra de negócio, com roteiro, ficha antiga e separação, e ficaria escrita duas vezes); e recalcular as telas por uma tarefa periódica (o saldo ficaria velho entre uma e outra).

## O que impede o total de divergir da história

1. `BoundariesTest.partTotalsHaveOneWriter`: nenhum comando do código grava `piece_movement_total`, só o `JdbcSettledParts` grava `production_settled_part` e `parts_settled_at`, e só o `JdbcSeparations`, a marca `assembly_separation.settled`.
2. Os gatilhos de recusa valem para quem não passa pelo código novo.
3. `SettledPartsCheck`, na integração: ao fim de cada classe de teste, reconta pela história todas as OS somadas e todos os movimentos do banco, confere que a separação que usou peças está somada se, e só se, a OS dela está, e reprova a diferença. Um comando novo que mude uma OS encerrada por outro caminho reprova na classe que o exercita.

## Migração e volta

- A `V7` do ERP cria as colunas, as tabelas, os índices e os gatilhos, e preenche a soma dos movimentos. O gatilho vem antes do preenchimento, que grava a soma inteira em vez de acrescentar.
- As OS encerradas antes dela **não** são somadas pela migração: seguem contadas pela história, com o mesmo número de sempre. O peso delas fica fixo, porque nenhuma nova entra nesse grupo.
- A publicação que falha volta a API anterior sobre o banco já migrado. Ela lê tudo pela história e não conhece o total: as leituras dela continuam certas, o movimento de peça entra na soma pelo gatilho, e a OS que ela encerrar fica sem a marca, contada pela história quando a versão nova voltar.
- Na OS que a versão nova já somou, a recontagem e a volta ou reposição do terceiro pela versão anterior mudariam a história sem mudar o total. O banco as recusa: quem usa vê erro 500, nada é gravado, e o lançamento é refeito quando a versão nova voltar ([roteiro](../deploy.md#versão-anterior-de-volta-depois-da-v7-do-erp)). Foi escolhido recusar porque a alternativa, recalcular depois, deixaria um saldo errado sem aviso até alguém rodar o cálculo.

## Consequências

- Estoque de peças, detalhe da peça, etapas e montagem do Painel e Kanban leem as OS abertas e os totais. `ReadsStayFlatTest` confere que não crescem com as encerradas.
- O encerramento trava e grava uma linha por peça da OS. Recontar uma OS encerrada, ou receber dela no terceiro, conta a OS duas vezes, antes e depois.
- A OS sem apontamento nem conferência, só com trabalho de terceiro, entra no total com as peças que o terceiro devolveu. As encerradas antes da `V7` nesse caso continuam de fora da conta, como sempre estiveram.
- **Mudar a regra de `CompletedOrderParts.counted` exige uma migração que refaça o total** das OS já somadas, na mesma entrega. O total guarda a conta de quando a OS se encerrou: sem isso ele fica com a regra antiga, e o `revise` tiraria pela regra nova o que entrou pela antiga.
- O arquivo de saída de um cliente leva os totais já somados. Ele só se carrega em banco sem gatilhos, e a primeira instrução dele recusa os outros (`OffboardFileTest`).
- Uma correção feita à mão na história de uma OS encerrada tem de refazer o total junto.
- `SettledPartsFlowTest` compara o saldo antes e depois do encerramento e contra a história; `CommandRacesTest` cobre a leitura durante o encerramento e duas recontagens ao mesmo tempo.

## Justificativa na documentação

- [MariaDB: visão geral dos gatilhos](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/trigger-overview): com um mecanismo transacional, o gatilho roda na mesma transação da instrução, e o erro nele impede a instrução. É o que mantém os movimentos e a soma iguais, e o que faz a recusa não gravar nada.
- [MariaDB: SIGNAL](https://mariadb.com/docs/server/reference/sql-statements/programmatic-compound-statements/signal): `45000` é o estado recomendado para o erro próprio, e, sem tratamento, encerra a instrução.
- [MariaDB: comandos compostos fora de programas armazenados](https://mariadb.com/docs/server/reference/sql-statements/programmatic-compound-statements/using-compound-statements-outside-of-stored-programs): fora de um programa armazenado, o bloco começa por `BEGIN NOT ATOMIC`, com o delimitador trocado. É a forma da recusa no arquivo de saída.
- [MariaDB: cliente de linha de comando](https://mariadb.com/docs/server/clients-and-utilities/mariadb-client/mariadb-command-line-client): sem `--force`, o cliente para no primeiro erro; com `--binary-mode`, `DELIMITER` continua valendo. Por isso a recusa vem antes de qualquer linha gravada.
- [MariaDB: renomear um banco](https://mariadb.com/docs/server/reference/sql-statements/data-definition/renaming-databases): `mariadb-dump --no-data --no-create-info --triggers` copia só os objetos lógicos, sem recriar tabelas. É como os gatilhos são guardados e devolvidos.
- [MariaDB: forçar a ordem da junção](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/index-hints-how-to-force-query-plans): `STRAIGHT_JOIN` no `FROM` lê primeiro a tabela da esquerda. No detalhe da peça, as separações abertas vêm antes das linhas delas, e as das OS encerradas não são lidas.
- [MariaDB: INSERT ON DUPLICATE KEY UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update): `VALUES()` devolve o valor que a linha inseriria, também com várias linhas e com `select`. A mesma forma soma no comando e substitui no preenchimento.
- [MariaDB: UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/changing-deleting-data/update): as atribuições valem da esquerda para a direita. Por isso, ao encerrar, a hora do cancelamento da separação é escrita antes da marca de cancelada.
- [MariaDB: ALTER TABLE](https://mariadb.com/docs/server/reference/sql-statements/data-definition/alter/alter-table): várias mudanças numa instrução só refazem a tabela uma vez; a coluna, a restrição e os índices da OS entram juntos.
- [Spring: configuração dos `TestExecutionListener`](https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/tel-config.html): o ouvinte declarado no `META-INF/spring.factories` vale para toda classe de teste, sem anotação em cada uma. É o que faz a conferência alcançar o teste que não pensou no saldo.
- [Spring: transação declarativa](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/annotations.html): qualquer `RuntimeException` desfaz a transação. O total que não cobre a parcela lança, e nem a mudança nem o total ficam gravados.
