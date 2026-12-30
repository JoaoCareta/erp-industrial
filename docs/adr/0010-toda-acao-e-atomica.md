# 0010: toda ação é atômica

Data: 04/12/2026. Situação: aceita.

## Contexto

Em 04/12/2026 a fábrica decidiu que nenhuma ação do sistema corre junto com outra que decide sobre os mesmos dados. A revisão achou comandos que liam o banco, decidiam e só depois gravavam, sem trava: duas publicações de ficha de produtos diferentes podiam fechar um ciclo entre fichas; a troca de unidade de um material podia passar enquanto outra transação abria a conta de estoque na unidade antiga; dois estornos da mesma compra auditavam e publicavam duas vezes; taxas das etapas e preço base comparavam com um valor que outra transação já tinha mudado; decisões de acesso operacional travavam a fábrica enquanto a administração de pessoas trava o grupo; duas criações da mesma OS publicavam `OrderCreated` duas vezes.

## Decisão

- Todo comando (`@Transactional` que grava) toma a trava do que decide **antes da primeira leitura que decide**. As escritas rodam em READ COMMITTED (`application.properties`), então cada leitura depois da trava enxerga o último commit.
- A trava é a do dono do dado, sempre a mesma para quem decide sobre ele:
  - fábrica: `PlantLock.lock`, uma linha própria desde o [ADR 0042](0042-trava-da-fabrica-em-linha-propria.md) (compras, canais, preço base, taxas das etapas, criação de OS);
  - grupo, na administração de acesso: `AdministrationGate.lockedGroup` (pessoas, perfis, equipes, setores e decisões operacionais);
  - catálogo do grupo, para salvar rascunhos, publicar fichas e mudar ou excluir cadastros: `SheetRepository.lockCatalog` (`catalog_lock`);
  - item do catálogo, ao trocar o cadastro: `CatalogRepository.lock`; a abertura de conta de estoque espera por ele pela chave estrangeira `stock_account → item`, e o preço digitado em Compras, por `StockCatalog.lockForReceipt`;
  - OS: `aggregate(..., lock = true)` / `ProductionOrders.lock`; conta de estoque, de peças e de acabados: o `lock` de cada uma.
- Quem trava mais de um dono segue a mesma ordem em todo comando: OS, peças, materiais e acabados. Dentro de uma tabela, as linhas travam todas num comando só, com `order by`, ou uma por vez, em ordem crescente, nunca dos dois jeitos: o MariaDB ordena o `uuid` pelo fim dele, e o Kotlin, pelo começo. Quem vai mexer em algumas linhas e depois em outras trava todas antes: o encerramento com perda e a chegada de peças do estoque, as contas de todos os materiais da OS; a conferência e a recontagem, o saldo do produto e o dos produtos do kit.
- Se a trava não vier (`PessimisticLockingFailureException`), por impasse ou pela espera que se esgotou, a resposta é 503 e pede para tentar de novo: nada foi gravado, e repetir é seguro. A exceção vai ao log como aviso, para uma ordem invertida nova aparecer em produção.
- Quando a trava ainda não tem linha, ela nasce travada numa instrução só (`insert ... on duplicate key update`); incluir e depois `for update` pode travar em ciclo.
- Saldo que só pode descer até zero usa `update ... where saldo >= ?` e confere a contagem de linhas.
- Uma repetição idempotente responde o que já foi gravado sem auditar nem publicar de novo (`FactDiscipline`).

## Consequências

- Comandos do mesmo dono correm um de cada vez; a espera é curta porque cada transação é curta.
- `PublicationTest.publicationsOfTheSameGroupNeverRunTogether` prova a trava do catálogo; os ensaios concorrentes de estoque, OS e compras (`concurrent*`, `serializes*`) provam as demais. Desde a volta ao 10/10, toda rota de comando tem o seu ensaio, marcado com `@Races` (o `CommandRacesTest` reúne os que não cabiam nos testes do contexto), e o `scripts/inventory.py` reprova a rota que não tem.
- O `LockOrder` lê, em toda a integração, o que cada transação executou e reprova a ordem invertida entre tabelas, a linha fora de ordem e a leitura que trava várias linhas sem `order by`; a trava compartilhada (`lock in share mode`) conta como a exclusiva. A tabela de um dono já travado e a inversão aceita ficam nas listas dele, com o motivo. Ele só confere o que os testes executam, e não vê a linha-mãe que o banco trava sozinho pela chave estrangeira.
- O impasse entre um comando que trava a fábrica e outro que abre a primeira conta de um material, de uma peça ou de um acabado acabou com a linha própria da trava ([ADR 0042](0042-trava-da-fabrica-em-linha-propria.md)). Restam dois, que o `LockOrder` não vê e o ADR 0042 descreve: a criação repetida de uma OS contra a remessa dela a terceiros, e a conta que ainda não existe quando o encerramento, a chegada de peças ou o apontamento trava as contas da OS, que uma segunda transação abre e uma terceira trava enquanto espera uma das que o comando já segura. O banco desfaz um dos dois, e a resposta é o 503 acima, seguro de repetir; se for a reserva automática de peças, que roda depois do commit da entrada, a entrada fica, e a oferta que falhou é refeita depois ([ADR 0044](0044-a-oferta-de-pecas-fica-gravada-ate-ser-feita.md)).
- Desde 30/12/2026, a espera de trava que se esgota, sem impasse (erro 1205), também responde esse 503:
  - quem a reconhece é o código do erro (`NestedPool.sqlExceptionTranslator`), porque o SQLSTATE dela é o genérico `HY000`;
  - a espera acaba em 20 s (`innodb_lock_wait_timeout`, em `connection-init-sql`), antes dos 30 s do teto da consulta (`max_statement_time`). Com o padrão de 50 s, o teto viria antes, com o erro de consulta demorada, que não diz se foi trava;
  - o banco desfaz só a instrução que esperou. Quem desfaz as anteriores é a transação do comando: a exceção sai do método `@Transactional`, e nenhum comando a captura no meio (`QueryLimitsTest`).
- Desde 30/12/2026, a linha que outra transação mudou depois do retrato desta (erro 1020) também responde esse 503:
  - o SQLSTATE é o mesmo `HY000`, e a lista de códigos do Spring não tem o 1020: ele entra pela tradução própria do mesmo tradutor (`NestedPool.sqlExceptionTranslator`), e os outros códigos continuam os da lista;
  - o banco desfaz a transação inteira, como no impasse (`WebErrorsTest`);
  - em `READ COMMITTED` ele apareceu num `insert ... select` sobre uma linha disputada, que lê num retrato anterior à espera da trava. O 503 é a rede: o comando lê antes e grava com os valores prontos ([ADR 0051](0051-total-dos-lotes-de-terceiros-ja-liberados.md)).
- "Trava antes da leitura" segue com a revisão, pela receita, passo 2: o nome do método não basta para reconhecer uma trava (`aggregate(lock = true)`), e o que o banco recebe não diz qual leitura decide.

## Justificativa na documentação

- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): as linhas lidas ficam travadas até o fim da transação, e as outras transações não conseguem alterá-las nem travá-las. É o que faz dois comandos do mesmo dono andarem um de cada vez.
- [MariaDB: níveis de isolamento](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-transaction): em `READ COMMITTED`, cada leitura cria o próprio retrato, mesmo dentro da transação; em `REPEATABLE READ`, todas usam o retrato da primeira. Por isso a leitura feita depois da trava enxerga o último commit.
- [MariaDB: INSERT ... ON DUPLICATE KEY UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update): atualiza a linha existente quando a chave já está lá, numa instrução só; é como a trava sem linha nasce.
- [MariaDB: deadlock (erro 1213)](https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1200-to-1299/e1213): o banco desfaz a transação inteira, que pode ser repetida, e a forma de evitar é toda transação acessar tabelas e linhas na mesma ordem. É a ordem das travas e a resposta que pede para tentar de novo.
- [MariaDB: tipo UUID](https://mariadb.com/docs/server/reference/data-types/string-data-types/uuid-data-type): o valor é guardado com os segmentos trocados; por isso a ordem do banco não é a do Kotlin.
- [Spring: PessimisticLockingFailureException](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/dao/PessimisticLockingFailureException.html): é o que a falha de trava vira na tradução das exceções do banco, e a página recomenda tratar ela mesma, não as subclasses.
- [MariaDB: espera de trava esgotada (erro 1205)](https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1200-to-1299/e1205): o SQLSTATE é `HY000`, e só a instrução que esperou é desfeita; a transação segue aberta, com o que já gravou.
- [MariaDB: erro 1020](https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1000-to-1099/e1020): o SQLSTATE é `HY000`, o banco desfaz a transação inteira, e a saída indicada é repeti-la desde o começo. A página só cita `REPEATABLE READ` e `SERIALIZABLE`.
- [MariaDB: variáveis do InnoDB](https://mariadb.com/docs/server/server-usage/storage-engines/innodb/innodb-system-variables): `innodb_lock_wait_timeout` vale por sessão, e o padrão é 50 s; `innodb_rollback_on_timeout`, desligada por padrão, é que desfaria a transação inteira.
- [Spring: SQLErrorCodeSQLExceptionTranslator](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/support/SQLErrorCodeSQLExceptionTranslator.html): traduz pelo código do fabricante, com o nome do banco informado, e o que não reconhece segue para o tradutor padrão.
- [Spring: AbstractFallbackSQLExceptionTranslator](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/support/AbstractFallbackSQLExceptionTranslator.html): `setCustomTranslator` vale sobre o que o tradutor acharia, e, quando devolve nulo, a tradução normal segue.
- [Spring: @Transactional](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/annotations.html): toda `RuntimeException` que sai do método desfaz a transação.
- [Spring: JdbcOperations](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/core/JdbcOperations.html): `update` devolve quantas linhas mudou, e essa contagem diz se a baixa com `where saldo >= ?` aconteceu.
