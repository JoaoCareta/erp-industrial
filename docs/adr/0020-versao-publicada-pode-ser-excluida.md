# 0020: a versão publicada pode ser excluída, e a OS guarda a dela

Data: 15/12/2026. Situação: aceita. Revisa a [0004](0004-publicacao-com-corpo-gravado.md).

## Contexto

Cada correção na Engenharia publica uma versão e nenhuma saía: a errada continuava em Engenharia, Nova OS, Custos e Planejamento, e "Excluir cadastro" recusava qualquer cadastro publicado, porque a ficha dele o cita. O cliente pediu para remover. A OS copia a ficha ao nascer, mas lê a versão pelo número depois (custo, separação, peças) e aponta para ela por chave estrangeira.

## Decisão

- O administrador exclui uma versão de produto, subproduto ou peça. Ela some de toda lista e de toda leitura da "última versão", e o número não volta: a próxima é a maior já usada, mais um.
- `removed_publication` guarda quem excluiu qual versão e quando. A visão `current_publication` é a `publication` sem as excluídas; a condição existe só nela. Listas e "última versão" leem a visão; a leitura de uma versão pelo número continua na tabela, porque as OS dependem dela.
- A versão que nenhuma OS usa sai do banco com o rascunho que a originou. A usada fica guardada para a OS. Quem decide é a chave estrangeira da `production_order`, não uma contagem.
- A publicação continua imutável: o gatilho `immutable_publication_delete` só deixa apagar a versão que está em `removed_publication`, e nenhuma pode ser alterada.
- A OS nova recusa a versão excluída (`ProductionCatalog.lockSheet`). A exclusão trava a linha da publicação, e a criação da OS a lê com trava compartilhada: ou a OS nasce e a versão fica para ela, ou a OS é recusada.
- A única versão de uma peça ou subproduto citado na ficha de outro cadastro não sai.
- Excluída a mais nova, a anterior volta a valer e passa de novo pela regra de quem publica: a ficha de subproduto cuja matéria-prima virou subproduto não volta, nem a de produto que fecharia um ciclo, e a exclusão é recusada.
- "Excluir cadastro" deixa de contar a própria ficha e leva junto as versões e os rascunhos, se nenhuma OS usou alguma.
- O Planejamento mantém a versão excluída, marcada "(excluída)", enquanto uma OS liberada a usa: é ali que as peças dela são separadas.

## Alternativas

- Só esconder: o cadastro publicado por engano nunca poderia sair.
- Só apagar, recusando a versão com OS: a lista continuaria crescendo com as versões mais usadas.

## Consequências

- Toda leitura nova de "última versão" ou de lista usa `current_publication`. A que lê a tabela oferece versão excluída. A consulta da Engenharia, que lê pelo número, recusa a excluída.
- As etapas com R$/hora em Custos e a sugestão de estimativa da OS de subproduto seguem a versão atual, como já seguiam quando uma versão nova mudava a etapa: a OS antiga mantém a taxa e a estimativa gravadas.
- O produto que congelou a versão excluída de uma peça fica desatualizado: a regra compara com a versão atual da peça por diferença, não por "anterior".
- Não há restauração. Para voltar ao conteúdo, publica-se uma versão nova.

## Justificativa na documentação

- [MariaDB: chaves estrangeiras](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys): com `RESTRICT`, o padrão, apagar a linha que outra tabela cita falha com o erro 1451. A chave da `production_order` decide, sem contagem, se a versão pode sair do banco.
- [MariaDB: LOCK IN SHARE MODE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/lock-in-share-mode): garante que ninguém altere a linha até o fim da transação e deixa outras sessões lerem. É como a criação da OS lê a versão.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger) e [SIGNAL](https://mariadb.com/docs/server/reference/sql-statements/programmatic-compound-statements/signal): o gatilho `BEFORE DELETE` roda antes de cada linha, com os valores antigos em `OLD`, e o `SIGNAL` levanta um erro próprio. É como o banco recusa apagar versão que não foi excluída pelo administrador.
