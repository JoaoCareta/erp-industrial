# Como criar uma feature

Este guia é para quem vai criar a primeira feature no ERP. Primeiro vem o caminho mais curto. Depois, cada passo com os detalhes e as regras que o conferem.

O exemplo é o **cadastro de máquinas**, da Produtividade: uma tela, uma tabela, um `GET`, um `PUT` e um `DELETE`. Todo arquivo citado existe: abra-o e copie a forma dele.

- [O caminho mais curto](#o-caminho-mais-curto)
- [Antes de começar](#antes-de-começar)
- Passos: [1. Domínio](#1-domínio) · [2. Serviço e porta](#2-serviço-e-porta) · [3. Migração e repositório](#3-migração-e-repositório) · [4. Controller](#4-controller) · [5. Contrato](#5-contrato) · [6. Tela](#6-tela) · [7. Testes de integração](#7-testes-de-integração) · [8. Documentação e retratos](#8-documentação-e-retratos)
- [Regras que valem em qualquer arquivo](#regras-que-valem-em-qualquer-arquivo)
- Só quando a feature pede: [Permissão nova](#permissão-nova) · [Dado de outro contexto](#dado-de-outro-contexto) · [Contexto novo](#contexto-novo) · [Exportação para planilha](#exportação-para-planilha)

## O caminho mais curto

`<contexto>` é o nome em inglês do contexto dono (`productivity`, `sales`, `stock`...). Nos caminhos do back, `…` é `src/main/kotlin/erp/<contexto>`.

| # | Crie ou mude | Rode | Espere |
|---|---|---|---|
| 1 | O teste da regra, `erp/<contexto>/src/test/kotlin/erp/<Nome>Test.kt`, com `@Tag("unit")` | `./gradlew :erp:<contexto>:test` | Falha: a regra ainda não existe |
| 2 | A regra, em `erp/<contexto>/…/domain/` | o mesmo | Passa |
| 3 | O serviço e a porta (a interface do repositório), em `erp/<contexto>/…/application/` | `./gradlew :erp:<contexto>:compileKotlin` | Compila |
| 4 | A migração, em `erp/app/src/main/resources/db/erp/`, e o repositório, em `erp/<contexto>/…/adapters/persistence/`. Tabela nova entra no `TableOwnershipTest` | `./gradlew :erp:app:test '-PtestSuite=architecture'` | Passa |
| 5 | O controller, em `erp/<contexto>/…/adapters/web/` | o mesmo | Passa |
| 6 | A rota e os esquemas, em `docs/openapi.json` | em `frontend/`: `npm run api:types` | `packages/shared/src/api/schema.d.ts` muda |
| 7 | O teste de integração, com a corrida de cada rota de comando, em `erp/app/src/test/kotlin/erp/<Nome>FlowTest.kt` | `python scripts/test_inventory.py` | Passa: toda rota de comando tem corrida |
| 8 | A tela, em `frontend/packages/<contexto>/src/`, e o teste dela, em `frontend/tests/` | em `frontend/`: `npm run lint`, `npm run typecheck` e `npx vitest run tests/<arquivo>.test.tsx` | Passam |
| 9 | O termo em `docs/glossario.md` e as linhas em `docs/comportamento/<contexto>.md` | `python scripts/documentation.py --base <base>` ([qual base](#8-documentação-e-retratos)) | A lista dos tópicos que o PR precisa anotar |
| 10 | — | `./scripts/verify.ps1 -Stage Fast` | Passa. É o que o gancho do push roda |
| 11 | Os retratos | `./scripts/verify.ps1 -Stage Integration` e depois `./scripts/verify.ps1 -Stage Portraits -Update` (os dois com Docker) | A diferença no git mostra só o que você criou |

Sem Docker, pare no 10 e veja [Sem Docker](#sem-docker). Se o Gradle também não pode rodar na sua máquina, veja [Sem Gradle](#sem-gradle).

**Mudanças menores usam parte dos passos:**

| Mudança | Passos |
|---|---|
| Regra ou mensagem que já existe | 1, 2, 8 se a tela mostra o texto, 10 |
| Campo novo num cadastro que já existe | Todos. A migração só acrescenta a coluna (`V5__erp_add_revision.sql`), e a corrida da rota já existe |
| Leitura nova, sem gravar | Todos, sem a trava e sem a corrida. A migração só entra se faltar índice |
| Só a tela | 8, 9 (a linha no mapa), 10, 11 |

## Antes de começar

1. **Branch:** saia da `master` atualizada, numa branch sua. O PR volta para a `master`.
2. **Ferramentas:** PowerShell 7, JDK 25, Node 24, Python 3 e Docker. A lista completa está no [README](../README.md#executar-a-partir-de-um-checkout-limpo).
3. **Preparo da pasta:** `./scripts/setup.ps1`, com o Docker ligado. Sem Docker: `npm ci` em `frontend/`, `./gradlew testClasses` e `git config core.hooksPath .githooks`. O `git config` vale para o clone e todos os worktrees: rode uma vez. Os outros dois rodam em cada worktree novo.
4. **Contexto dono:** é quem decide a regra. Procure o termo no [glossário](glossario.md), coluna "Contexto dono". **Termo que ainda não existe:** ache o termo mais próximo e pergunte quem decide a regra do novo. Uma ferramenta de setor fica com a Máquina, na Produtividade. Se dois contextos servem, pergunte a quem pediu a feature antes de criar arquivo, e escreva a escolha no PR. Se um decide e outro guarda, o termo tem dois donos e entra no mapa do [ADR 0050](adr/0050-mapa-de-contextos.md). A pasta é `erp/<contexto>`; o Acesso e a Fábrica ficam em `platform/access` e `platform/plant`.
5. **Documentação oficial:** antes de escrever, leia a página de cada recurso que vai usar ([ADR 0030](adr/0030-documentacao-oficial-em-cada-mudanca.md)). Para saber quais são, abra os arquivos do exemplo que vai copiar e procure no [sumário](documentacao.md) os `import` e as anotações deles. O script do passo 9 só lista os tópicos depois do código escrito: use-o para conferir se faltou algum.
6. **Teste primeiro:** cada passo começa pelo teste que mostra o comportamento.

O código é em inglês. A tela, as mensagens, os comentários e a documentação são em português.

**Onde cada coisa mora** ([ADR 0012](adr/0012-modulos-por-contexto.md)):

| Pasta | O que tem |
|---|---|
| `erp/<contexto>/…/domain` | A regra. Não conhece Spring, SQL, JSON nem HTTP |
| `erp/<contexto>/…/application` | O serviço (transação, trava, chamada da regra) e as portas |
| `erp/<contexto>/…/adapters/persistence` | O SQL |
| `erp/<contexto>/…/adapters/web` | O HTTP |
| `erp/<contexto>-api` | Só o que outro contexto usa |
| `erp/app` | As migrações do ERP, os testes de integração e as regras de arquitetura |
| `platform/kernel` | Tipos e funções comuns: `Money`, `Quantity`, `Text`, `Limits`, `ensure` |
| `frontend/packages/<contexto>` | A tela |

**Como ler as tabelas de regras.** Os nomes sem arquivo são testes de `BoundariesTest`. Procure o nome no código para ver a regra inteira. Uma regra que atrapalha muda por um ADR novo, para todos; não há lista de exceções ([ADR 0013](adr/0013-harness-confere-o-comportamento.md)).

## 1. Domínio

**Exemplo:** `erp/productivity/src/main/kotlin/erp/productivity/domain/Machinery.kt`. **Teste:** `erp/productivity/src/test/kotlin/erp/MachineryTest.kt`.

- `Machine.of(...)` recebe o que foi digitado, confere e devolve o objeto válido. É o único jeito de criar um a partir da tela.
- A recusa usa as funções do kernel: `ensure` (400), `ensureNoConflict` (409), `notFound` (404), `forbidden` (403). A mensagem é a que a tela mostra.
- Texto digitado passa por `Text.of(texto, Limits.NAME) { "mensagem" }`. O tamanho vem de `Limits`, e o teto de valor, de `Caps`. Nome de cadastro usa `Limits.NAME` (160), se ninguém pediu outro tamanho. Se pediram, crie em `Limits` uma constante com o nome do conceito e um comentário, como `SALE_CHANNEL`. Não use a de outro conceito só porque o número é igual. A coluna do banco e o `maxLength` do contrato têm o mesmo tamanho, e a tabela do `TextLimitsTest` ganha a coluna e o campo. O teto de um inteiro digitado segue o mesmo caminho, com o `maximum` do contrato no lugar da coluna.
- Fábrica é `PlantId` e grupo é `GroupId` ([ADR 0005](adr/0005-identificadores-tipados.md)). Reais são `Money`, com duas casas; dinheiro digitado passa por `moneyText` ([ADR 0008](adr/0008-dinheiro-com-duas-casas.md)). Quantidade decimal é `Quantity`. Valor de lista fechada é um enum com chave (`Keyed`).
- **Cadastro que se edita tem `revision`** ([ADR 0043](adr/0043-edicao-pela-revisao-da-tela.md)). Implemente `Revised`, do kernel, como `Machine`. O `over(before, read)` dela faz três coisas, nesta ordem: devolve nulo se nada mudou (é uma repetição), recusa com `requireUnchanged` se a revisão lida pela tela não é a gravada, e avança a revisão.

**Excluir ou desativar?** Não há um padrão único. Pergunte a quem pediu: o cadastro volta a ser usado?

| Resposta | Faça | Exemplo |
|---|---|---|
| Não volta | `DELETE` que marca `removed_at`. Sai das listas, o histórico fica, o nome fica livre e o id não volta (404) | Máquinas |
| Volta | Campo `active` no corpo do mesmo `PUT`, sem rota própria. O inativo continua na lista, com a situação, e o domínio recusa o uso novo. O código continua ocupado | Itens da Engenharia: `Item.usable()`, em `Catalog.kt`, e `CatalogList.tsx` |

Ainda não há exemplo de cadastro por fábrica que se desativa por `PUT` (os canais de venda usam `PATCH`, campo a campo). Para um novo, copie das máquinas a estrutura e dos itens só o `active`. A `revision` vale nos dois casos.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `layersPointInward` | Spring, JDBC, Jackson ou imagem no `domain` ([ADR 0048](adr/0048-dominio-sem-biblioteca-de-fora.md)) | Leve a conversão para o adaptador. O campo do JSON que some quando vazio é um mix-in, como em `SheetJson` |
| `refusalsAreBornInTheDomain` | `ensure` ou `throw DomainError` fora do `domain` | Mova a recusa para um método do domínio e chame-o do serviço |
| `balancesAreCountedInTheDomain` | Conta de saldo no serviço | Dê nome à conta no domínio ou no tipo da `api` |
| `screenTextStaysOutOfTheBack` | `R$`, `%`, rótulo ou caminho de tela (` › `) ou lista juntada com `", "` em `domain` ou `application` | Mande o valor tipado e monte o texto no front. Se o back precisa mandar o rótulo, use `Shown` |
| `moneyIsRoundedInTheKernel`, `moneyTextLivesInTheKernel` | Arredondar a centavos ou ler dinheiro digitado à mão | Use `Money.of`, `roundedToCents`, `dividedToCents`, `dividedToNearest` ou `moneyText` |
| `moneyTravelsTypedInContracts` | Valor em reais com outro tipo, no domínio, na resposta ou no contrato | Troque por `Money`. Só o corpo do pedido leva texto |
| `kernelHelpersAreReused` | `throw DomainError.NotFound` ou `stripTrailingZeros().toPlainString()` escritos à mão | Use `notFound`, `conflict`, `forbidden` e `plain()` |
| `enumsCarryAStableKey` | Enum sem chave gravada | Implemente `Keyed` |
| `springFreeTestsAreTagged` | Teste sem Spring e sem tag | Ponha `@Tag("unit")` na classe. Sem ela, a regra também fica fora da mutação |
| `DomainJsonContractTest` (unitário) | `data class` nova ou mudada no `domain`, que muda o retrato do JSON | Apague `erp/app/src/test/resources/contract/domain-json.txt` e rode duas vezes `./gradlew :erp:app:test '-PtestSuite=unit' --tests erp.DomainJsonContractTest`: a primeira cria o arquivo e falha, a segunda passa. Revise a diferença |
| `onlyOrderProgressBuildsTheOrderInWork`, `theOrderHasOnlyWhatItsRowKeeps` | OS com andamento montada fora do `OrderProgress`, ou campo na `ProductionOrder` que não fica gravado ([ADR 0041](adr/0041-os-com-andamento-e-outro-tipo.md)) | Peça a OS ao `OrderProgress`. O campo calculado vai em `OrderInWork` |
| Mutação (`mutation.yml`, à noite) | Domínio com menos de 90% das mutações pegas ([ADR 0007](adr/0007-piso-de-mutacao.md)) | Teste os dois lados de cada limite e o texto de cada recusa |

## 2. Serviço e porta

**Exemplo:** `erp/productivity/src/main/kotlin/erp/productivity/application/MachineService.kt`. A porta `MachineRepository` está no mesmo arquivo; com várias portas, use um `Ports.kt`.

Todo comando segue esta ordem ([ADR 0010](adr/0010-toda-acao-e-atomica.md)):

1. **Autoriza:** `authorizer.scope(...)` ou `authorizer.require(...)`. Dispensa se a rota tem `@RequiresAction`.
2. **Trava** o dono do dado, antes da primeira leitura que decide. Num cadastro da fábrica: `plants.lock(plant)`, do `PlantLock`.
3. **Lê** o que está gravado.
4. **Chama a regra** do domínio. Se ela diz que nada mudou, sai sem gravar e sem publicar: `typed.over(before, revision) ?: return`.
5. **Grava** pela porta.
6. **Publica o fato:** `events.publishEvent(MachineChanged(plant, id))`. É ele que atualiza o Painel aberto.

O comando leva `@Transactional(isolation = Isolation.READ_COMMITTED)`. A leitura leva `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)` e pode devolver direto o tipo da resposta ([ADR 0001](adr/0001-leitura-por-sql-direto.md)).

**Qual trava usar:**

| O comando decide sobre | Trava |
|---|---|
| Cadastro da fábrica, compra, preço, criação de OS | `PlantLock.lock` |
| Pessoas, perfis, equipes e setores | `AdministrationGate.lockedGroup`, e o comando termina em `AdministrationGate.done`, que audita e publica |
| Fichas e itens da Engenharia | `SheetRepository.lockCatalog` |
| Uma OS | `ProductionOrders.lock` |
| Saldo de material, de peças ou de acabados | O `lock` da conta. Várias linhas travam numa chamada só (`StockReservations.lock`, `FinishedStock.lock`) |

Mais de uma trava segue sempre a ordem **OS, peças, materiais, acabados**.

**Onde fica o fato.** É uma classe que implementa `PlantEvent`. Se outro contexto o usa, fica no `-api`. Senão, na `application` do contexto ([ADR 0025](adr/0025-fato-sem-consumidor-fica-na-aplicacao.md)). O Painel ouve todo `PlantEvent` e não conta como consumidor. Hoje nenhum tem consumidor de fora: copie `ProductivityFacts.kt`. O fato no `-api` que ninguém de fora importa reprova em `contractsHoldOnlyWhatOthersUse`.

**Auditoria.** A operação que vai para a auditoria do Acesso é um valor de um enum `AuditedOperation` do contexto, como `ProductivityOperation`.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `transactionsBelongToUseCases` | `@Transactional` fora de `application` | Mova-o para o serviço |
| `detektLayers` (segunda passada do detekt) | Fora do domínio, método com complexidade acima de 3 ou condição com mais de 2 termos | Leve a decisão para o domínio. Se for só tamanho, separe um método privado com nome |
| `noQueryInALoop` | Leitura por uma porta ou por outra classe do Spring (`@Service`, `@Component`) dentro de `for`, `forEach` ou `map`. O nome do método diz se é leitura: `save`, `lock` e `remove` gravam ou travam. O `require…` lê para recusar e também conta, salvo o do `AuthorizationService`, que confere as permissões da rota | Crie na porta uma leitura que recebe a lista inteira e devolve um mapa |
| `FactDiscipline` (integração) | Fato publicado antes de gravar, ou sem gravar; gravação depois do fato; gravação sem fato nenhum | Publique na última linha, e saia antes dela quando nada mudou. O que não publica de propósito, como o rascunho, entra em `SILENT`, no `FactDiscipline.kt`, com o motivo |
| `LockOrder` (integração) | Dois comandos que travam as mesmas tabelas em ordens opostas, ou várias linhas travadas sem `order by` | Siga a ordem acima e trave as linhas numa chamada só |
| `nobodyLocksThePlantRow` (`TableOwnershipTest`) | `select ... for update` ou `update` na tabela `plant` ([ADR 0042](adr/0042-trava-da-fabrica-em-linha-propria.md)) | Use `PlantLock` |
| `plantTravelsAsPlantId` | Fábrica como `String`, ou `actor: String` | Receba `PlantId` e `Actor` |
| `auditedKeysBelongToOneContext` | Chave de auditoria repetida, ou que não começa pelo nome do contexto | Renomeie a chave: `<contexto>.<operação>` |
| `administrationCommandsCloseThroughTheGate`, `onlyTheGatePublishesAccessFacts`, `onlyTheAccessWritesTheFactory` | Comando da administração que não termina no portão; setor ou horário gravado fora do Acesso ([ADR 0049](adr/0049-a-fabrica-sai-do-acesso.md)) | Termine em `AdministrationGate.done` e faça a gravação pelo Acesso |

## 3. Migração e repositório

### Migração

**Exemplos,** em `erp/app/src/main/resources/db/erp/`: `V6__stock_create_part_offer.sql` (tabela nova) e `V5__erp_add_revision.sql` (coluna nova).

- **Pasta:** `erp/app/src/main/resources/db/erp/`. As tabelas do Acesso e da Fábrica ficam em `platform/access/src/main/resources/db/platform/`.
- **Nome:** `V<n>__<contexto>_<o_que_muda>.sql`, em inglês. Para achar o `<n>`, olhe a pasta e use o número seguinte ao maior. Cada pasta tem a sua contagem.
- **Tabela da fábrica:** a chave primária é `(plant_id, id)`. Copie do exemplo a última linha (`engine`, `charset` e `collate`) e o nome da chave estrangeira, `fk_<tabela>_<coluna>`. Dinheiro é `decimal(18,2)` e quantidade é `decimal(18,6)`.
- **Cadastro que se edita:** `revision int not null default 1`.
- **Só para frente.** A versão anterior da API ainda roda por instantes com o banco novo. Coluna nova aceita nulo ou tem valor padrão. Tirar ou renomear coluna pede dois releases.
- **Campo novo na edição.** A aba aberta antes da troca relê o cadastro, recebe a `revision` atual e salva sem o campo. O que não vem no corpo mantém o gravado; o vazio enviado (`""` ou `null`) apaga ([ADR 0043](adr/0043-edicao-pela-revisao-da-tela.md)).
- Depois do merge, a migração não muda mais. A correção é outra migração.

As regras inteiras estão no [ADR 0011](adr/0011-migracoes-por-modulo.md), M1 a M10.

**Tabela nova** entra em dois mapas de `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt`:

- `owners`, no contexto dono;
- `grows`, se cresce com o uso (movimento, venda, apontamento), ou `bounded`, se é cadastro.

### Repositório

**Exemplo:** `erp/productivity/src/main/kotlin/erp/productivity/adapters/persistence/JdbcMachines.kt`.

- O parâmetro da fábrica é `plant.value`. Todo `where` começa por `plant_id=?` (ou `group_id=?`).
- Leitura que sempre devolve um valor (`count`, `exists`) usa `db.one(...)`.
- Enum grava a `.key` e volta com `stored<E>(texto)`.
- Chave única que o banco barra volta como `false`, e o domínio recusa. Exemplo: `CatalogRules.requireUniqueCode`.
- Saldo baixa com `update ... set saldo = saldo - ? where saldo >= ?`, e o código confere quantas linhas mudaram.

### Leitura que não cresce com a história

A tela não pode ficar mais lenta porque a fábrica trabalhou mais. Para uma tabela de `grows`, escolha uma destas formas:

- **Página:** `Page`, `pageCursor` e `FilteredQuery`, como em `JdbcPurchases.page`.
- **Pelo que está em mãos:** `ids.chunked(IN_CHUNK)` e `in (...)`. **O `IN_CHUNK` conta valores, não linhas.** Lista de pares usa `IN_CHUNK / 2`, e a de trios, `IN_CHUNK / 3`. Com 1.000 valores ou mais, o MariaDB troca a lista por uma subconsulta e deixa de usar a chave.
- **Total gravado:** some na gravação e leia o total ([ADR 0045](adr/0045-pecas-das-os-encerradas-num-total-gravado.md), [ADR 0046](adr/0046-saldo-de-material-gravado-na-conta.md), [ADR 0051](adr/0051-total-dos-lotes-de-terceiros-ja-liberados.md)).

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `everyModuleNumbersItsMigrationsWithoutGapsOrRepeats` (`MigrationLayoutTest`) | Número repetido ou pulado, ou nome fora da forma | Renumere a sua. Se outra branch entrou antes com o mesmo número, a sua é a seguinte |
| `everyTableHasExactlyOneOwner`, `everyTableDeclaresItsGrowth` (`TableOwnershipTest`) | Tabela fora dos mapas | Ponha-a em `owners` e em `grows` ou `bounded` |
| `eachModuleCreatesOnlyItsOwnTables` (`TableOwnershipTest`) | Migração na pasta do outro módulo | Mova o arquivo e renumere |
| `onlyTheOwnerQueriesItsTables`, `viewsReadOtherContextsOnlyThroughPublishedViews` (`TableOwnershipTest`) | SQL sobre a tabela de outro contexto | Peça o dado pelo `-api` do dono ([Dado de outro contexto](#dado-de-outro-contexto)) |
| `keysAndTriggersCrossOnlyWhereDeclared` (`TableOwnershipTest`) | Chave estrangeira ou gatilho que alcança a tabela de outro contexto | Se ele tem de existir, escreva o motivo na tabela do [ADR 0006](adr/0006-visoes-publicadas.md) |
| `sqlStaysInPersistenceAdapters` | JDBC fora de `adapters/persistence` | Mova a consulta para o repositório |
| `mappersOnlyReadColumns` | `if` ou `when` no `RowMapper` | O mapeador só lê coluna; a decisão vai para o domínio |
| `sqlNumbersHaveNames` | Número de dois dígitos, ou de um `interval`, dentro do SQL | Passe como parâmetro ou dê nome numa constante |
| `MagicNumber` (`detektLayers`) | Número solto no repositório, fora os índices de coluna de 1 a 9 | Dê nome ao número, ou use `Page.SIZE` ou `IN_CHUNK` |
| `batchesUseInChunk` | `.chunked(500)`, ou uma constante `...CHUNK` sua | Use `IN_CHUNK`, do kernel, dividido pelos valores de cada item |
| `noQueryInALoop` | Leitura do banco dentro de laço, também no repositório. O laço sobre os lotes de um `chunked` pode | Leia tudo num `select` com `in (...)` |
| `debitsHaveACeiling` | Baixa sem `where saldo >= ?` (ou `>=` a coluna que sai), sem conferir a contagem, ou soma de um valor com sinal | Separe entrada e baixa, e confira a contagem de linhas |
| `onlyTheLedgerMovesTheBalance`, `partTotalsHaveOneWriter`, `SettledPartsCheck` (integração) | Saldo de material ou total de peças mudado por outro caminho | Grave pelo lançamento que já existe; ele move o total |
| `noQueryPerRow` (`QueryChecks`, integração) | A mesma leitura mais de duas vezes numa requisição, com parâmetros diferentes | Troque por uma leitura em lote |
| `readsUseAKey` (`QueryChecks`, integração) | Tabela de `grows` lida inteira. Vale a chave **usada**: só até a fábrica ou o grupo é a tabela inteira da fábrica | Filtre por data, OS ou id. Se nenhum índice atende o filtro, crie-o na migração |
| "apelido sem tabela" (`QueryChecks`, integração) | Leitura larga que a regra não consegue ligar a uma tabela | Simplifique a consulta ou o apelido |

## 4. Controller

**Exemplo:** `erp/productivity/src/main/kotlin/erp/productivity/adapters/web/MachineController.kt`.

- O controller converte e repassa: `PlantId(plant)`, `currentActor()`, corpo do pedido, chamada do serviço.
- A classe leva `@UnitRoutes(UnitModule.X)` quando as rotas começam por `/api/units/{plant}/`.
- **Cadastro:** `PUT /{id}` cria e altera, com o id criado pela tela. Repetir o mesmo pedido responde igual. O corpo leva `revision: Int? = null`: a edição manda a que a tela mostrava, e o cadastro novo vai sem ela.
- Comando sem resposta devolve 204: `@ResponseStatus(HttpStatus.NO_CONTENT)`.
- Enum na rota ou na consulta chega como texto e passa pelo `parse` dele, como `PurchaseState.parse`.
- Corpo com campo opcional ou número em texto usa os conversores de `platform/web`: `allow`, `optionalText`, `integerAtLeast`, `decimalText`.

**Autorização** ([ADR 0003](adr/0003-modelo-de-autorizacao.md)). Toda rota usa uma destas formas:

| Quem pode chamar | Como declarar |
|---|---|
| Quem tem a permissão na fábrica inteira | `@RequiresAction(Permission.X)` na rota |
| Só quem administra a fábrica | `@RequiresAction(Permission.ADMIN_OPEN)` na rota. O `@UnitRoutes` continua com o módulo da tela, não `ADMINISTRATION`. Exemplo: `StageTimeControllers.kt`, da Produção |
| Quem tem a permissão num setor, ou vê só parte dos campos | `@ScopedProjection` na rota, e o serviço chama o método do `Authorizer` que nega (`require`, `scope`, `unitScope`...) e filtra |
| Qualquer conta, sobre ela mesma | `@SignedInRoute` |
| Qualquer um, sem login | `@PublicRoute`, com o caminho em `PUBLIC_ROUTES` |

Sem `@ScopedProjection`, o `UnitProjectionGuard` exige que a pessoa veja a fábrica inteira e todos os campos do módulo.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `everyRouteDeclaresItsAuthorization` | Rota sem nenhuma dessas formas. O método que só informa, como o `availableScope`, não nega e não conta | Declare uma |
| `unitRoutesDeclareTheirModule` | Controller de unidade sem `@UnitRoutes` | Ponha a marca com o módulo da tela |
| `controllersOnlyConvert` | `if`, `when`, `takeIf`, comparação de ordem (`<`, `>=`), faixa, `in` de uma lista ou conta no controller, além de tratar nulo. `==`, `&&` e `filter` ficam com a revisão | Leve para o domínio, chamado pelo serviço |
| `routesReceiveEnumKeysAsText` | Parâmetro de rota com o tipo do enum | Receba `String` e chame o `parse` |
| `httpStaysInWebAdapters` | HTTP fora de `adapters/web` | Mova para o controller |
| `panelReadsWaitForASlot`, `panelControllersReadThroughServices` | Leitura do Painel sem esperar vaga, ou controller do Painel que lê direto da porta | Leia por um serviço de `erp/dashboard` que passa pelo `ReportGate` |

## 5. Contrato

`docs/openapi.json` é escrito à mão. Copie o bloco de `/api/units/{plant}/productivity/machines` e os esquemas `MachineBoard`, `Machine` e `MachineInput`.

- Cada rota tem `summary`, os parâmetros, o corpo e **todas as respostas que ela dá**: 200 ou 204, 400, 401, 403, 404, 409.
- Campo que sempre vem entra em `required`. Campo que pode vir nulo tem `"type": "string", "nullable": true`, a forma do OpenAPI 3.0.3.
- `revision` fica em `required` na leitura. No corpo do `PUT` que também cadastra, fica fora.
- Depois, em `frontend/`, `npm run api:types`. Os dois arquivos vão no mesmo commit.

**Rota nova também entra na varredura dos retratos,** em `erp/app/src/test/kotlin/erp/portrait/RouteSamples.kt`:

- variável de caminho com nome novo ganha um valor em `values`;
- `GET` com parâmetro obrigatório ganha uma linha em `queries`.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `git diff` do `schema.d.ts` (Fast) | Contrato mudado sem gerar os tipos | `npm run api:types` e commit |
| `openApiMatchesHandlers`, `declaredResponsesAreTheOnesTheRoutesProduce` (`ContractTest`, integração) | Rota do código fora do contrato, ou o contrário; resposta que a rota não dá | Acerte o `openapi.json` |
| `TextLimitsTest` (integração) | Coluna de texto, ou texto ou inteiro de pedido, fora da tabela do teste; limite diferente entre o domínio, a coluna e o `maxLength` ou o `maximum` | Ponha o campo na tabela com a constante do domínio. Se não é texto livre, ponha `tabela.coluna` ou `Esquema.campo` no grupo do motivo |
| `test_the_contract_writes_null_as_nullable` (`scripts/test_code_rules.py`) | `"type": ["string", "null"]` no contrato, a forma do OpenAPI 3.1 | Escreva `"nullable": true` |
| `editsCarryTheRevision` (`scripts/test_inventory.py`) | `PUT` sem `revision` no corpo, se o caminho também tem `DELETE` ou o corpo leva `active`; `PATCH` sem ela, se o corpo tem campo obrigatório (é o formulário inteiro, e não só o que mudou) | Ponha `revision` no corpo e confira-a no domínio. O lançamento que não se edita termina em `/{requestId}` |
| `test_every_command_of_the_repository_races` (`scripts/test_inventory.py`) | Rota `POST`, `PUT`, `PATCH` ou `DELETE` sem corrida | Escreva a corrida ([passo 7](#7-testes-de-integração)) |
| `everyRouteIsSweptOrExplicitlySkipped` (`HttpPortraitTest`) | Variável de caminho sem valor em `RouteSamples` | Acrescente o valor |

## 6. Tela

**Exemplo,** em `frontend/packages/productivity/src/`:

| Arquivo | O que tem |
|---|---|
| `domain/machines.ts` | Tipos tirados do contrato (`components["schemas"]`), campos do formulário e textos. Sem React |
| `api.ts` | Os caminhos, com `urlPath`, e uma função por comando |
| `components/ProductivityPage.tsx`, `Machines.tsx`, `MachineForm.tsx` | A página, a leitura e o formulário |
| `components/Registered.tsx` | O cadastro da lista, com Editar pela revisão e Excluir |
| `index.ts` | Só o que outro pacote usa: a página |

**Testes:** `frontend/tests/productivity.test.tsx` (tela, com `support/renderWithPlant`), `frontend/tests/domain-productivity.test.ts` (regras) e `frontend/e2e/productivity.spec.ts` (jornada no navegador). Nenhuma regra exige jornada para tela nova. Escreva uma quando o fluxo passa por mais de uma tela ou depende do servidor de verdade; senão, o teste da tela basta.

**Página nova** entra em três lugares: a rota em `frontend/packages/shared/src/navigation/routes.ts`, a página em `frontend/packages/app/src/pages.tsx` e o item em `frontend/packages/app/src/menu.ts`. Uma aba ou um bloco numa página que já existe dispensa os três.

**Leitura.** Use `useRead(api, caminho, versão)`. O valor é `null` enquanto carrega, `"error"` na falha e o dado depois. **A falha aparece como falha, nunca como lista vazia ou zero:**

- um bloco: `Loading` enquanto carrega e `ReadError` com `retry` na falha, como em `Machines.tsx`;
- uma lista que alimenta um campo ou uma tabela: `useRows(leitura, "mensagem")` devolve `rows` e `problem`; mostre os dois.

**Formulário.** Use `EntryForm`. **O que a pessoa digitou não some:**

- a recusa do servidor deixa o formulário aberto, com os valores e o motivo;
- o envio que ficou sem resposta fica guardado, e a pessoa o reenvia com o mesmo id;
- na edição, `capture` manda a `revision` de quando ela abriu o cadastro, mesmo que a lista tenha sido relida. `Registered`, em `packages/productivity/src/components/Registered.tsx`, faz isso com o botão Editar, a exclusão e as mensagens; `MachineForm.tsx` o usa em Máquinas e em Preventivas. Use-o, não copie. Se a sua tela é de outro pacote, leve no mesmo PR o arquivo e o `ConfirmedAction` para `packages/shared/src/ui/`; sem exclusão, torne `remove`, `excluded` e `children` opcionais nele;
- `EntryForm` não tem caixa de marcar. Para `active`, use um campo com `options` (Ativo e Inativo) e converta o texto em `api.ts`;
- no conflito (`isConflict`), releia a lista e deixe o formulário aberto;
- trocar de tela com algo digitado pergunta antes. Isso vale sozinho para todo `<form>`. O formulário que só calcula leva `data-calculates`.

**Botão e permissão.** Mostre a ação só para quem pode. O servidor continua conferindo na rota.

- Permissão da fábrica inteira: `usePermission("engineering.edit")`, de `@erp/shared/session/PlantSession`. Se a ação tem também a chave que termina em `.unit`, use `useAllowed`, como em `MaterialStock.tsx`.
- Só administrador: `usePermission("admin.open")`, como em `RemoveItem.tsx`, da Engenharia. O bloco inteiro devolve `null` sem ela, como `EstimateCorrection`, em `IntermediateCost.tsx`. A aba sai da lista `tabs` passada ao `Tabs`.
- Permissão que depende do setor ou do registro: `canEdit`, que vem na leitura.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| ESLint, "A falha de leitura não vira lista vazia nem zero" | `x === "error" ? [] : x`, com o zero ou uma constante (`NONE`) no lugar da lista, e formas parecidas | Use `useRows`; se o aviso da falha já está na tela, `loaded(x) ?? NONE` |
| `read-failures.test.tsx`, `reload-tab.test.tsx`, `entry-form.test.tsx` | Tela que esconde a falha ou perde o digitado, nos casos já cobertos | Acrescente nesses testes, ou no da sua tela, a falha e a recusa |
| ESLint, tamanho | Arquivo acima de 200 linhas, função acima de 120, mais de 4 parâmetros, complexidade acima de 12 | Separe um componente, ou leve a conta para `domain/` |
| ESLint, número solto | Número fora 0, 1, -1 e 100 | Dê nome numa constante |
| ESLint, dinheiro | Formatar ou calcular reais e percentual fora de `@erp/shared` | Use as funções de `@erp/shared` |
| ESLint, acesso direto | `fetch`, `sessionStorage` ou `localStorage` | Use `useApi` e `EntryForm` |
| ESLint, não nulo | `!` depois de um valor | Trate o nulo |
| ESLint, limite escrito na tela; `text-limits.test.ts`, `number-limits.test.ts` | `maxLength` ou `max` escrito na tela, ou constante `..._MAX` dela; limite de `textLimits` ou `numberLimits` diferente do contrato | Use `textLimits` ou `numberLimits`, de `@erp/shared/domain` |
| ESLint, tipo da resposta (`contract/types`) | Tipo escrito à mão no que `useRead`, `usePagedRead` ou `useApi` devolvem, leitura sem o tipo, ou `as` sobre a chamada | Use `components["schemas"]`; o tipo mais estreito deriva dele |
| `package-graph.test.ts` | Import de outro pacote fora do `index.ts`; dependência diferente no `package.json` ou no `tsconfig.json`; arquivo do `shared` usado por um pacote só | Importe de `@erp/<contexto>`, declare nos dois arquivos, ou traga o arquivo para o seu pacote |
| Prettier (`npm run lint`) | Formatação | `npm run format` |

O caso errado de cada regra do ESLint está em `frontend/tests/lint-rules.test.ts`.

## 7. Testes de integração

**Exemplo:** `erp/app/src/test/kotlin/erp/MachineMaintenanceFlowTest.kt`. Copie dele o cabeçalho da classe, o `@BeforeEach` (que cria o grupo, a fábrica, os setores e a conta) e as funções `ask` e `putting`.

Cubra: gravar e ler; repetir o mesmo pedido; editar com revisão velha (409); pessoa sem permissão (403); e o fato publicado uma vez.

**A corrida.** Toda rota de comando tem um teste em que dois pedidos saem juntos. As anotações vêm nesta ordem, e a rota é escrita como no `openapi.json`:

```kotlin
@Test
@Tag("concurrency")
@Races("PUT /api/units/{plant}/productivity/machines/{id}")
fun rivalEditsOfTheSameRevisionHaveOneWinner() {
    val names = listOf("Laser grande", "Laser velho").map { mapOf("name" to it, "sectorId" to "corte", "revision" to 1) }
    assertEquals(listOf(204, 409), mvc.race(admin, *names.map { putting("/machines/$laser", it) }.toTypedArray()))
}
```

- **Rivais:** duas edições da mesma revisão, ou dois nomes iguais, dão `[204, 409]`.
- **Repetição:** o mesmo pedido duas vezes dá `[204, 204]`, com uma linha gravada.
- O teste com corrida não leva `@Transactional`: as outras threads não veriam o que ele preparou.

**Leitura nova** entra em testes que já existem:

- `TenantIsolationTest`, na lista de `aTokenOfOneClientReachesNoPlantOfTheOther`: a conta de um cliente não lê a fábrica do outro;
- `ReadsStayFlatTest`, no mapa `reads`, se a tela mostra algo das OS;
- `HistoryReadsTest`, se ela soma algo que só cresce.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `racesCallTheirRoutes` (`RaceRoutes`, integração) | Rota no `@Races` que o teste não chama | Chame-a na corrida ou tire-a da anotação |
| `racesCountOnlyOtherThreads` (`RaceRoutes`, integração) | Rota chamada só no preparo, pela thread do teste, ou numa corrida de um comando só | Ponha a chamada dentro de `mvc.race(...)`, com outro comando (vale o mesmo, repetido) |
| `ReadsStayFlatTest`, `HistoryReadsTest` | Leitura que lê mais linhas quando há mais OS encerradas ou lotes liberados | Veja [Leitura que não cresce com a história](#leitura-que-não-cresce-com-a-história) |
| `ResponseContract` (toda a integração, ao fim de cada classe) | Resposta que o `openapi.json` não descreve: status que a rota não documenta, campo obrigatório ausente, tipo ou enum diferente, nulo onde não aceita, campo a mais | Acerte o esquema, se o servidor está certo; senão, a resposta |
| `PortContractTest` | Porta do `-api` que muda a resposta para dado ausente | Porta nova ganha um caso aqui: o que devolve sem dado e qual erro dá |
| `scripts/coverage.py` (CI) | Contexto com menos de 90% de linhas ou ramos | Teste o que falta. Ramo que nunca acontece sai do código |
| `scripts/inventory.py --check` (CI) | Teste que sumiu, foi renomeado, ficou pulado ou passou sem estar no inventário | Acrescente ou tire a linha em `docs/qa/modularizacao/testes.txt`. O que só roda com uma variável de ambiente entra em `ON_DEMAND`, no script |

## 8. Documentação e retratos

1. **Glossário:** termo novo em `docs/glossario.md`, com as quatro colunas. Termo com mais de um dono também entra no mapa do [ADR 0050](adr/0050-mapa-de-contextos.md).
2. **Mapa de comportamento:** em `docs/comportamento/<contexto>.md`, uma linha por ação de tela, por rota, por recusa e por fato publicado. A coluna "Prova" cita o teste: `` `MachineMaintenanceFlowTest#eachChangePublishesItsFactOnce()` `` ou `` `productivity.test.tsx › nome do teste` ``. Formato no [README do mapa](comportamento/README.md). Tabela, visão ou gatilho novo entra em "Dados"; porta de outro contexto, operação auditada e permissão usada, em "Integrações e configuração". Essas duas são listas sem "Prova", e nenhum script as confere.
3. **ADR:** só se a feature tomou uma decisão de arquitetura. Use o próximo número livre de `docs/adr/`, a linha no índice e a seção "Justificativa na documentação" ([formato](adr/README.md#formato)).
4. **Dependência nova:** versão no `gradle/libs.versions.toml` ou no `package.json`, linha em `docs/versoes.md` e tópico em `docs/documentacao.md`.
5. **Descrição do PR:** siga o [template](../.github/pull_request_template.md). Em "Documentação consultada" vai uma linha por tópico que `python scripts/documentation.py --base <base>` listar, com o que a página confirmou. A base é de onde a sua branch saiu: `origin/master` ou, se saiu de outra branch, essa branch. Aceita também um commit ou `HEAD~1`.
6. **Retratos:** `./scripts/verify.ps1 -Stage Portraits -Update` grava os três retratos (sistema, HTTP e telas), o inventário, o mapa e o grafo. O inventário sai dos relatórios que estiverem na pasta: rode antes os estágios em que os seus testes estão. No mapa, a rota e o fato novos entram com `**a descrever**` e `**sem prova**`: preencha.
7. **Revise a diferença dos retratos linha a linha.** No retrato HTTP, `q=` é quantos comandos SQL a rota executa. Se subiu numa rota que você não queria mudar, há uma consulta a mais.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `scripts/behavior_map.py` (CI) | Rota, permissão, fato ou página fora do mapa, ou em dois arquivos; linha sem prova; prova que não passou | Acrescente a linha no arquivo do dono e cite um teste que passa |
| `scripts/documentation.py` | API sem tópico no sumário, tópico sem anotação no PR, ADR sem justificativa, termo de dois donos fora do mapa, classe do glossário que não existe | Faça o que a mensagem pede |
| `SystemPortraitTest`, `HttpPortraitTest`, `frontend/e2e/portrait.spec.ts` | Rota, classe, permissão, resposta ou tela diferente do retrato gravado | Se a mudança é sua, atualize o retrato. Se não é, há um defeito |

### Sem Docker

O Fast roda sem Docker. O resto roda no CI do PR ([verify.yml](../.github/workflows/verify.yml)):

- **Integração:** compile com `./gradlew :erp:app:testClasses` e abra o PR como rascunho.
- **Mapa:** escreva as linhas à mão. `scripts/behavior_map.py` precisa dos relatórios de todos os estágios; sem eles, acusa prova ausente em tudo.
- **Inventário:** acrescente à mão, em ordem alfabética, uma linha por teste em `docs/qa/modularizacao/testes.txt`: `integration|erp.MachineMaintenanceFlowTest#theHistoryIsPaged`. O começo da linha é `unit`, `architecture`, `portrait`, `integration`, `ui` ou `e2e`.
- **Retratos do sistema e HTTP:** o CI reprova e publica o retrato atual no artefato `portrait-evidence`. Baixe os dois `.txt`, revise a diferença e grave em `erp/app/src/test/resources/contract/`.
- **Retrato das telas:** `frontend/e2e/portrait/ui-portrait.json` muda à mão. A falha do job `E2E` mostra a diferença.
- **Grafo:** não precisa de Docker. Rode `python -m graphify update .` e faça commit de `graphify-out/`. Nenhum job do CI o confere.

### Sem Gradle

O CI do PR em rascunho roda os mesmos passos: `Back-end unit tests` (passos 1 e 2) e `Back-end quality gate` (compilação, formatação, detekt e arquitetura, passos 3 a 5). A integração vem depois deles. Aqui, rode o que não usa Gradle: os scripts Python e os comandos de `frontend/`. Espere os jobs passarem antes de pedir revisão. O gancho do push roda o Fast, que usa Gradle. Não há regra escrita para pular o gancho: pergunte antes a quem cuida do repositório.

No PR, diga o que não rodou.

## Regras que valem em qualquer arquivo

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `noNotNullAssertion` | `!!` no Kotlin | `checkNotNull(x) { "mensagem" }`, ou `one(...)` na consulta que sempre devolve valor |
| `lintIsNeverSilenced`, `test_sonar_is_never_silenced` (`test_code_rules.py`), `noInlineConfig` (ESLint) | `@Suppress` de lint, comentário que cala o Sonar, `eslint-disable` | Corrija o código. Se a regra está errada, mude-a por ADR |
| `test_comments_explain_the_rule_and_not_the_finding` (`test_code_rules.py`) | Comentário de produção com código de achado, como uma letra e um número, ou "decisão 3" | Escreva a regra. ADR e OS podem ser citados |
| `test_comments_leave_the_date_of_the_decision_to_the_adr` (`test_code_rules.py`) | Comentário de produção com a data de uma decisão, de um pedido ou de uma validação | Escreva a regra. A data fica no ADR |
| Revisão | Comentário com quem pediu ou com o que o código fazia antes | Diga o que a regra é hoje. A história fica no git e no ADR |
| `docsSitOnTheirDeclaration`; no front, `test_front_docs_sit_on_their_declaration` (`test_code_rules.py`) | KDoc separado da declaração, ou colado na declaração errada | Ponha o KDoc logo acima do que ele descreve. Função nova entra depois do par KDoc e função, nunca no meio |
| `test_constants_have_one_home_and_reuse_the_kernel`, `test_caps_in_messages_come_from_the_kernel` (`test_code_rules.py`) | Constante repetida em dois módulos, ou que copia um teto do kernel; teto escrito à mão na mensagem | Use a do kernel (`Limits`, `Caps`), ou leve a sua para lá |
| `test_gradle_dependency_versions_live_in_the_catalog` (`test_code_rules.py`) | Versão escrita no `build.gradle.kts` | Ponha em `gradle/libs.versions.toml` |
| detekt | Complexidade cognitiva acima de 15, mais de 7 parâmetros, mais de 15 funções por arquivo ou classe | Separe por assunto |
| `contractsAndFilesStaySmall` (`ModuleGraphTest`) | Arquivo Kotlin ou módulo `-api` com mais de 250 linhas de código | Separe por assunto |
| ktlint | Formatação | `./gradlew ktlintFormat` |
| `ruff` | Erro nos scripts Python | Corrija o que ele aponta |

As regras de `test_code_rules.py` leem só arquivo rastreado pelo git: faça `git add` antes de rodar.

Escreva comentário só onde a regra não é óbvia. Comentário que repete o código sai.

## Permissão nova

Antes, veja se uma permissão que já existe serve. Se não:

1. **Chave:** valor novo em `platform/access-api/src/main/kotlin/erp/access/api/Permission.kt`, na forma `<módulo>.<ação>` ou `<módulo>.data.<campo>`.
2. **Catálogo:** em `platform/access/src/main/kotlin/erp/access/domain/PermissionCatalog.kt`, no módulo dela, com o nome que a tela de Permissões mostra. Se vale por setor, também em `SECTOR_KEYS`.
3. **Contrato:** a chave nos enums do `docs/openapi.json` que a falha do `PermissionKeysTest` apontar (`PermissionKey`, `WorkAction` ou `Capability`), e `npm run api:types`.
4. **Mapa:** a chave na linha do módulo, na tabela de permissões de `docs/comportamento/acesso.md`.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `everyPermissionLiteralIsInTheCatalog` (`PermissionKeysTest`) | Chave escrita no back ou no front que o catálogo não tem | Corrija a digitação ou acrescente ao catálogo. O nome de comando da tela tem a mesma forma: termine-o com `:` e o id (`"sales.cancel:" + id`) |
| `theFrontTypesListEveryKeyTheBackSends` (`PermissionKeysTest`) | Enum do contrato diferente do catálogo | Acerte o `openapi.json` e gere os tipos |

## Dado de outro contexto

Um contexto só fala com outro pelo módulo `-api` dele.

- **O dado é do outro e ele já o publica:** use a porta do `-api` dele e declare a dependência no seu `build.gradle.kts`.
- **O dado é do outro e ninguém o publica:** declare a interface no **seu** `-api`, e o outro contexto a implementa ([ADR 0002](adr/0002-spi-na-api-do-consumidor.md)).
- **O tipo é só seu:** fica no seu módulo. Vai para o `-api` no dia em que outro contexto o usar ([ADR 0047](adr/0047-contrato-por-consumidor.md)).
- No `-api`, dinheiro é `Money`, quantidade e minutos são `Quantity`, e custo unitário é `UnitCost`.
- Porta nova ganha um caso no `PortContractTest`.

| Regra | O que reprova | Se reprovar, faça isto |
|---|---|---|
| `contextsSeeEachOtherOnlyThroughTheirApi` (`BoundariesTest`), `contextsMeetOnlyThroughTheirApi` (`ModuleGraphTest`) | Uso do módulo do outro contexto | Dependa do `-api` |
| `contextsHaveNoCycles` | Dois contextos que dependem um do outro | Inverta um dos lados com uma interface no `-api` de quem consome |
| `declaredDependenciesAreTheImportedOnes` (`ModuleGraphTest`) | `build.gradle.kts` diferente dos `import` | Acrescente ou tire a dependência |
| `apiModulesStayPlain`, `platformNeverDependsOnErp`, `onlyTheAppDependsOnImplementations` (`ModuleGraphTest`) | Spring no `-api`; plataforma que usa o ERP; módulo que depende da implementação de outro | Leve o código para o módulo certo |
| `contractsHoldOnlyWhatOthersUse` (`ModuleGraphTest`) | Tipo no `-api` que nenhum outro contexto usa | Traga-o para o módulo dono |
| `contractMethodsServeOtherContexts` (`BoundariesTest`) | Método do `-api` que só o próprio contexto chama | Tire-o da interface e deixe-o na classe ou na porta do dono |
| `wideContractsSplitByConsumer` (`ModuleGraphTest`) | `-api` com mais de 200 linhas e mais de um consumidor | Leve os tipos que a falha lista para `erp/<contexto>-<consumidor>-api`, no pacote `erp.<contexto>.api.<consumidor>`. Acrescente o `include`, a dependência de quem importa e a linha em `CONTEXTS`, de `scripts/coverage.py`. Exemplo: `erp/stock-production-api` |
| `decimalsTravelTypedInContracts` | `BigDecimal`, ou quantidade em `String`, no `-api` | Use `Quantity`, `UnitCost` ou `Money` |

## Contexto novo

1. **Módulos:** `erp/<contexto>-api` (plugin `erp.kotlin`, pacote `erp.<contexto>.api`, só kernel e outros `-api`) e `erp/<contexto>` (plugin `erp.spring`, `api(project(":erp:<contexto>-api"))` e só o que os `import` usam). Copie os dois `build.gradle.kts` da Produtividade.
2. **`settings.gradle.kts`:** os dois `include`. **`erp/app/build.gradle.kts`:** `implementation(project(...))` dos dois módulos.
3. **Front:** o pacote `frontend/packages/<contexto>`, com `package.json` (`"name": "@erp/<contexto>"` e `exports` só do `src/index.ts`) e `tsconfig.json`. Declare-o no `package.json` e no `tsconfig.json` do `@erp/app` e ponha a página no menu.
4. **Harness:** as tabelas em `owners`, no `TableOwnershipTest`; o arquivo `docs/comportamento/<contexto>.md` e a linha dele em `CONTEXTS`, de `scripts/behavior_map.py`; o contexto, back e front, em `CONTEXTS`, de `scripts/coverage.py`. O Stryker (`npm run mutation`) acha sozinho o pacote que tem `src/domain`.
5. **Conferência:** `./scripts/verify.ps1 -Stage Fast`. O `ModuleGraphTest` e o `package-graph.test.ts` conferem as regras D1 a D6 do [ADR 0012](adr/0012-modulos-por-contexto.md).

## Exportação para planilha

Nenhuma tela exporta CSV ou planilha hoje. A primeira que exportar neutraliza fórmulas: todo campo de texto que começa com `=`, `+`, `-`, `@`, tabulação ou retorno de carro sai com um apóstrofo na frente (`'=SOMA(...)`). Sem isso, um nome digitado vira fórmula no Excel ou no LibreOffice. O número exportado como número não passa por essa regra.
