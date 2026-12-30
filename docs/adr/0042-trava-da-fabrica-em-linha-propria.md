# 0042: a trava da fábrica tem linha própria

Data: 30/12/2026. Situação: aceita. Muda a linha que o [ADR 0010](0010-toda-acao-e-atomica.md) trava para a fábrica.

## Contexto

A trava da fábrica (`PlantLock`) era a linha dela em `plant`, a linha-mãe de quase todas as tabelas. Gravar uma linha com chave estrangeira para `plant` pede uma trava compartilhada nessa linha-mãe. Por isso um comando que só abria uma conta de estoque esperava por quem travava a fábrica, e os dois podiam se esperar em círculo: a compra trava a fábrica e depois a conta do material; o encerramento com perda trava as contas da OS e depois abre a que falta. O banco desfazia um deles, e a resposta era 503. Era o impasse conhecido do ADR 0010.

## Decisão

- A trava da fábrica é uma linha de `plant_lock`, com a unidade como chave. Nenhuma tabela aponta para ela.
- `PlantLock` e os dois gatilhos de numeração (`production_order_plant_number` e `external_shipment_plant_lot_number`) travam essa linha com `insert ... on duplicate key update`. Ela nasce travada no primeiro uso, então unidade nova ou antiga não precisa de carga nem de cuidado no cadastro.
- `plant_lock` aponta para `plant` (`fk_plant_lock_plant_id`). A trava pede, antes, a compartilhada da linha-mãe. Entre dois comandos desta versão isso não gera espera, porque nenhum trava mais `plant`; diante da versão anterior, que ainda trava `plant`, é o que faz uma esperar pela outra.
- Ninguém trava a linha de `plant`, no código nem em migração: `TableOwnershipTest.nobodyLocksThePlantRow` reprova. Só a `V3` do ERP fica de fora, porque a baseline não se edita e a `V4` troca os dois gatilhos dela.

## Versão anterior e volta

- A plataforma migra antes do ERP: `plant_lock` já existe quando a `V4` do ERP troca os gatilhos.
- Os gatilhos são do banco e valem para as duas versões, então a numeração continua travando uma linha só, a mesma para todos.
- A versão anterior, no ar por instantes durante a troca ou de volta depois dela, trava `plant` e segue funcionando. As duas travas se excluem pela chave estrangeira (`CommandRacesTest.thePlantLockExcludesTheVersionThatLocksThePlantRow`). Com ela no ar, o impasse antigo ainda pode acontecer, com a mesma resposta 503.
- Ao voltar, a versão anterior acha no histórico do Flyway migrações que não conhece, e o padrão é ignorá-las.
- A `V4` troca cada gatilho com `create or replace trigger`, uma instrução só: a migração não tem um passo em que o gatilho não exista. O número é obrigatório e não tem valor padrão, então o banco recusaria uma OS ou um lote sem número.
- A conta da API lê e grava em todas as tabelas do banco do ERP: a tabela nova não pede privilégio.

## Consequências

- Abrir a primeira conta de um material, de uma peça ou de um acabado não espera mais por quem trava a fábrica. `CommandRacesTest.openingAMissingAccountNeverDeadlocks` corre o encerramento contra três compras, 20 vezes.
- A criação repetida de uma OS só lê a que achou (`OrderCreationTest`): gravar de novo travaria a OS depois da fábrica, na ordem contrária à da remessa a terceiros, que trava a OS e, no gatilho do número do lote, a fábrica.
- Resta um impasse estreito, com a mesma resposta 503, segura de repetir: a conta que ainda não existe quando o comando trava as da OS. São três transações: a primeira (o encerramento, a chegada de peças ou o apontamento, que abre a conta que falta) trava as contas que existem; a segunda abre a que falta e confirma; a terceira trava a conta recém-aberta e espera uma das que a primeira já segura. Quando a primeira vai travar a recém-aberta, as duas se esperam em círculo. Com duas transações só, a primeira apenas espera. A linha própria da fábrica não muda isso: a entrada no estoque abre conta sem travar a fábrica.
- Pelo mesmo motivo, o apontamento e o encerramento leem sem trava o custo médio do material que ainda não tem conta na fábrica: não há linha a travar, e a primeira compra dele, feita ao mesmo tempo, pode ficar fora do custo gravado.
- O `LockOrder` vê a trava do `PlantLock`, mas não a que o gatilho toma dentro do banco.

## Justificativa na documentação

- [MariaDB: INSERT ... ON DUPLICATE KEY UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update): sem a chave, inclui; com ela, atualiza a linha existente, numa instrução só. É como a trava nasce no primeiro uso.
- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): a linha fica travada até o fim da transação, e as outras não conseguem travá-la nem gravá-la. É por isso que a linha travada não pode ser a que as outras gravações precisam conferir.
- [MariaDB: chaves estrangeiras](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys): `on delete cascade` leva a mudança à tabela filha, então a trava some com a unidade. A página não descreve a trava na linha-mãe; quem a prova aqui são os dois testes citados.
- [MariaDB: deadlock (erro 1213)](https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1200-to-1299/e1213): o impasse vem de transações que travam os mesmos recursos em ordens opostas; o banco desfaz uma inteira, que pode ser repetida.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): o gatilho `BEFORE` roda a cada linha e pode trocar os valores dela com `SET NEW`. É onde a numeração trava e conta. Com `OR REPLACE`, a instrução troca o gatilho que já existe, sem `DROP TRIGGER` antes.
- [Flyway: ignoreMigrationPatterns](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-ignore-migration-patterns-setting): o padrão é `*:future`, que ignora na validação a migração mais nova que as da aplicação. É o que deixa a versão anterior voltar.
