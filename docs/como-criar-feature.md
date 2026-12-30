# Como criar uma feature

Receita em sete passos, na ordem em que as dependências apontam: do domínio para fora. O exemplo é a feature de **perfis de acesso** (V57, commit `558dbd3`), no contexto Access. Troque `access` pelo contexto da sua feature.

Antes do primeiro passo, leia a página oficial de cada tópico que a feature vai usar, pelo [sumário](documentacao.md) ([ADR 0030](adr/0030-documentacao-oficial-em-cada-mudanca.md)). Depois, comece pelo teste que demonstra o comportamento (regra do [AGENTS.md](../AGENTS.md)). Cada contexto tem dois módulos do Gradle, `erp/<contexto>-api` e `erp/<contexto>` (o Acesso e a Fábrica ficam em `platform/access` e `platform/plant`, cada um com o seu `-api`), e um pacote do npm, `frontend/packages/<contexto>` ([ADR 0012](adr/0012-modulos-por-contexto.md)). Rode só o módulo com `./gradlew :erp:<contexto>:test`.

Em qualquer passo, nada cala o lint: nenhum `@Suppress` do detekt ou do ktlint (`BoundariesTest.lintIsNeverSilenced`), nenhum comentário do SonarCloud (`sonarIsNeverSilenced` no `scripts/test_code_rules.py`) e nenhum `eslint-disable` (`noInlineConfig`). Uma regra que atrapalha é revista por um ADR, nunca calada no arquivo.

## 1. Regra e tipos em `domain`, com teste unitário

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/domain/` (no acesso, `platform/access/...`).
- A regra fica em método do agregado ou do tipo, com `ensure`/`ensureNoConflict` do kernel (`platform/kernel`). Sem Spring, sem JDBC, sem Jackson.
- Fábrica e grupo são `PlantId` e `GroupId` ([ADR 0005](adr/0005-identificadores-tipados.md)). Valores em reais são `Money`, sempre com duas casas, e quantidades decimais são `Quantity`; no JSON eles saem como texto. Dinheiro digitado passa por `moneyText` do kernel ([ADR 0008](adr/0008-dinheiro-com-duas-casas.md)). Arredondar a centavos ou dividir ao inteiro é só com o kernel (`Money.of`, `roundedToCents`, `dividedToCents`, `dividedToNearest`). Limites ganham nome (`NAME_MAX`), e o teto que o kernel já tem vem do kernel, nunca de uma cópia com outro nome; valores fechados viram enum (`ProfileScope`). A recusa usa os atalhos do kernel (`notFound`, `conflict`, `forbidden`), e o número em texto, o `plain()`.
- Exemplo: `ProfileInput.validate()` e `AdminProfile.replays()` em `access/domain/Administration.kt`; `Authority.unitWide` em `access/domain/Authority.kt`.
- Teste: classe com `@Tag("unit")` em `erp/<contexto>/src/test/kotlin/erp/`, no mesmo módulo, sem banco (`AuthorityTest`, `CostRulesTest`). Sem a tag, `BoundariesTest` falha e a regra fica fora da mutação noturna (`mutation.yml`).
- Regras que cobram este passo ([ADR 0013](adr/0013-harness-confere-o-comportamento.md)): `refusalsAreBornInTheDomain` (recusa só aqui), `balancesAreCountedInTheDomain` (conta de saldo só aqui), `screenTextStaysOutOfTheBack` (`R$`, `%`, rótulo de tela e lista juntada com `", "` não nascem no back: o rótulo vai como `Shown.Label`, o resumo de acesso como `Shown.Reach` e `Shown.Granted`), `moneyTravelsTypedInContracts` (dinheiro do contrato é `Money`), `moneyIsRoundedInTheKernel` (arredondamento a centavos fora do kernel), `kernelHelpersAreReused` (`throw DomainError.NotFound` e `stripTrailingZeros().toPlainString()` à mão) e, no `scripts/test_code_rules.py`, `constantsHaveOneHome` e `capsComeFromTheKernel` (constante copiada entre módulos ou teto escrito à mão numa mensagem).

## 2. Serviço e porta em `application`

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/application/`.
- O serviço abre a transação (`@Transactional` só existe aqui), carrega o agregado, chama a regra e grava pela porta.
- **Toda ação é atômica** ([ADR 0010](adr/0010-toda-acao-e-atomica.md)): a primeira coisa do comando é a trava do dono do dado (`PlantLock.lock`, `AdministrationGate.lockedGroup`, `aggregate(..., lock = true)`, o `lock` da conta). Mais de uma trava segue a ordem OS, peças, materiais e acabados, e o comando que mexe em várias linhas de uma tabela trava todas de uma vez (`StockReservations.lock`, `FinishedStock.lock`); o `LockOrder` reprova a ordem invertida. Ninguém trava a linha de `plant`: a trava da fábrica é só `PlantLock` ([ADR 0042](adr/0042-trava-da-fabrica-em-linha-propria.md), `nobodyLocksThePlantRow`). Ler, decidir e só depois travar deixa duas chamadas simultâneas passarem pela mesma conferência. Saldo que não pode ficar negativo baixa com `update ... where saldo >= ?` e confere a contagem.
- Comando que muda a fábrica publica o seu fato (um `PlantEvent` na `api` quando outro contexto consome o fato; senão na `application`, [ADR 0025](adr/0025-fato-sem-consumidor-fica-na-aplicacao.md)) **depois** de gravar; uma repetição idempotente não grava e não publica. O `FactDiscipline` (`erp/app/src/test/kotlin/erp/`) cerca todo método `@Transactional` nos testes de integração e falha se o fato sair antes da gravação ou sem gravação. Na administração de acesso, o comando termina em `AdministrationGate.done`, que audita e publica juntos.
- A porta é uma interface em `Ports.kt`. Leituras de lista devolvem direto o tipo de resposta ([ADR 0001](adr/0001-leitura-por-sql-direto.md)).
- O tipo nasce no módulo dono e só vai para a `api` quando outro contexto o usa: `ModuleGraphTest.contractsHoldOnlyWhatOthersUse` reprova o que ninguém de fora alcança ([ADR 0047](adr/0047-contrato-por-consumidor.md)).
- Se outro contexto precisa do dado, publique na `api`, que mora no módulo `erp/<contexto>-api`, com os valores tipados: dinheiro é `Money`, quantidade (minutos inclusive) é `Quantity` e custo unitário é `UnitCost`. `decimalsTravelTypedInContracts` reprova `BigDecimal` em qualquer posição do contrato, mesmo dentro de um `Map`, e quantidade em `String`; se você precisa do dado de outro, declare a SPI na sua `api` ([ADR 0002](adr/0002-spi-na-api-do-consumidor.md)). O módulo que usa o `-api` de outro contexto declara a dependência no próprio `build.gradle.kts`, igual aos `import` (`ModuleGraphTest`). Porta nova entra em `PortContractTest` (`erp/app/src/test/kotlin/erp/`) com a resposta para dado ausente e o erro que o consumidor espera.
- Exemplo: `ProfileAdministrationService.createProfile`/`updateProfile` e a porta `ProfileRepository` em `access/application/Ports.kt`.
- Regras que cobram este passo: a passada `detektLayers` (método com complexidade até 3 e condição com até 2 termos: o serviço que decide reprova), `noQueryInALoop` (porta de leitura dentro de laço), `batchesUseInChunk` (lote só com `IN_CHUNK`), `debitsHaveACeiling` (baixa com teto e contagem conferida, nunca soma de delta com sinal) e `commandsRace` do `scripts/inventory.py`: toda rota `POST`, `PUT`, `PATCH` ou `DELETE` tem um teste `@Tag("concurrency")` com `@Races("PUT /api/...")` logo abaixo da tag, a rota escrita como no `openapi.json`. Na integração, o `RaceRoutes` confere que o teste chama cada rota declarada (`racesCallTheirRoutes`) e que a chamada sai de outra thread que a do teste (`racesCountOnlyOtherThreads`): a chamada feita antes da corrida, para preparar o dado, não conta. A edição de um cadastro manda a `revision` que a tela mostrava, e o domínio a confere com `requireUnchanged` depois da trava ([ADR 0043](adr/0043-edicao-pela-revisao-da-tela.md)); `editsCarryTheRevision`, do mesmo script, reprova o `PUT` de edição sem ela no `openapi.json`.

## 3. Repositório JDBC e migração Flyway

- Repositório: `erp/<contexto>/src/main/kotlin/erp/<contexto>/adapters/persistence/`. O argumento SQL da fábrica é `plant.value`. Enum grava a `.key` e é lido com `stored<E>(texto)`, que falha numa chave desconhecida (dado corrompido, não entrada inválida). Leitura que sempre devolve um valor (`count`, `coalesce`) usa `one(...)` do `platform/persistence`, sem `!!` e sem ramo de nulo para cobrir. O repositório não recusa: a chave única que o banco barra volta como `false` e a regra do domínio recusa (`CatalogRules.requireUniqueCode`).
- Migração: `platform/access/src/main/resources/db/platform/` ou `erp/app/src/main/resources/db/erp/`, `V<n>__<contexto>_<o_que_muda>.sql`, na sintaxe do MariaDB, no módulo dono da tabela (`access` e `plant` em `db/platform`, o resto em `db/erp`) e com o próximo número desse módulo. Ela não é editada depois do merge e precisa funcionar com a versão anterior da API ainda no ar. As baselines `V1`–`V3` são as do [ADR 0036](adr/0036-reset-das-migracoes.md). [ADR 0011](adr/0011-migracoes-por-modulo.md)
- **Tabela nova entra em `owners` no `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt`**, no contexto dono, e em `grows` (cresce com o uso: movimentos, eventos, OS, vendas, compras, auditoria) ou em `bounded` (cadastro). Sem isso, `everyTableHasExactlyOneOwner`, `onlyTheOwnerQueriesItsTables` e `everyTableDeclaresItsGrowth` falham.
- Regras que cobram este passo: `mappersOnlyReadColumns` (o `RowMapper` só lê coluna), `MagicNumber` da passada `detektLayers` (só índices de coluna de 1 a 9), `sqlNumbersHaveNames` (número de dois dígitos ou de um `interval` dentro do SQL vai como parâmetro ou constante com nome), `noQueryInALoop` também aqui (leitura do `JdbcTemplate` ou `one` dentro de laço, com qualquer número de linhas; o laço sobre os lotes de um `chunked` fica de fora) e, na integração, o `QueryChecks`: `noQueryPerRow` reprova a requisição que repete a mesma leitura mais de duas vezes, e `readsUseAKey` passa cada `select` pelo `EXPLAIN` e reprova a leitura de uma tabela `grows` inteira: a varredura, o índice inteiro sem `limit` ou a chave usada só até a fábrica ou o grupo (`plant_id`, `group_id`), quando nenhum índice atende mais que isso. Índice possível não basta. Índice novo só onde essa regra pedir, no módulo dono (ADR 0011). Arquivo com mais de 250 linhas de código reprova em `contractsAndFilesStaySmall`.
- Exemplo: o próximo arquivo de `db/platform` seria `V8__access_<o_que_muda>.sql`; repositórios `JdbcProfiles`, `JdbcPolicies`.

## 4. Controller

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/adapters/web/`.
- Toda rota declara a ação com `@RequiresAction(Permission.X)` ou chama o `Authorizer` (no controller ou no serviço). Rota sem ação é `@SignedInRoute` (só a própria conta) ou `@PublicRoute` (sem token, e o caminho entra em `PUBLIC_ROUTES`). `BoundariesTest.everyRouteDeclaresItsAuthorization` falha na rota que não fizer nenhum dos quatro. Rota que filtra linhas ou campos por setor leva `@ScopedProjection`; sem a marca, o `UnitProjectionGuard` exige a fábrica inteira ([ADR 0003](adr/0003-modelo-de-autorizacao.md)).
- Enum na rota ou na query chega como texto e passa pelo `parse` do enum (`Kind.parse(kind)`): a conversão do Spring aceitaria também o nome da constante. `BoundariesTest.routesReceiveEnumKeysAsText` barra o parâmetro tipado.
- Controller com rotas `/api/units/{plant}/...` declara o módulo com `@UnitRoutes(UnitModule.X)`; é por ele que o `UnitProjectionGuard` exige o módulo inteiro da conta gerenciada. `BoundariesTest.unitRoutesDeclareTheirModule` falha sem a marca.
- O controller só converte e repassa: `controllersOnlyConvert` reprova comparação, aritmética e `if` além da conversão de nulo, e `refusalsAreBornInTheDomain` reprova a recusa no adaptador. O tipo e os campos do JSON são conferidos pelos conversores de `platform/web` (`allow`, `optionalText`, `integerAtLeast`).
- Exemplo: `UserAdministrationController.createProfile`.
- Teste de fluxo HTTP com MariaDB: `UserAdministrationTest`.

## 5. Contrato

- Rota e esquemas em `docs/openapi.json`. Um módulo `-api` com mais de 250 linhas de código reprova em `ModuleGraphTest.contractsAndFilesStaySmall`. Antes disso, com mais de 200 linhas e mais de um consumidor, `wideContractsSplitByConsumer` reprova e diz os tipos que só um contexto usa: leve-os para `erp/<contexto>-<consumidor>-api`, no pacote `erp.<contexto>.api.<consumidor>`, com o `include`, a dependência de quem importa e a linha do `CONTEXTS` em `scripts/coverage.py` ([ADR 0047](adr/0047-contrato-por-consumidor.md)). Exemplo: `erp/stock-production-api`.
- Regenerar os tipos do front: em `frontend/`, `npm run api:types` (grava `packages/shared/src/api/schema.d.ts`). Os dois arquivos vão no mesmo commit.

## 6. Front

- `frontend/packages/<contexto>/src/domain/` (regras e tipos de tela), `api.ts` (chamadas), `components/` (telas), e o que outros contextos usam sai pelo `index.ts`. Outro contexto só pelo pacote dele (`@erp/<contexto>`), declarado no `package.json` e no `tsconfig.json` do pacote. O `frontend/tests/package-graph.test.ts` reprova o import fora do `index.ts` e a dependência declarada diferente da importada. Arquivo até 200 linhas (ESLint).
- O ESLint reprova número solto (salvo 0, 1, -1 e 100: limite ganha nome), `Intl.NumberFormat` de moeda ou porcentagem e conta de dinheiro (`BigInt` sobre valor, `Math.round`) fora de `@erp/shared`; nenhum `eslint-disable` funciona (`noInlineConfig`). O caso errado de cada regra está em `frontend/tests/lint-rules.test.ts`.
- Exemplo: `packages/access/src/domain/administration.ts`, `packages/access/src/api.ts`, `packages/access/src/components/Profiles.tsx`.
- Testes: `frontend/tests/user-administration.test.tsx` e a jornada `frontend/e2e/user-administration.spec.ts`.

## 7. Documentação

- **Termo novo em `docs/glossario.md`**, com o nome da tela, o nome do código e o contexto dono.
- Dependência nova em `docs/versoes.md`, e cada API nova com o seu tópico em `docs/documentacao.md`.
- `python scripts/documentation.py --base origin/master` lista os tópicos que a mudança usa; cada um vai para "Documentação consultada", na descrição do PR, com o que a página confirmou.
- KDoc/TSDoc nas regras não óbvias, colado na declaração que descreve: seguido de linha em branco ou de outro KDoc, `BoundariesTest.docsSitOnTheirDeclaration` reprova, e também o que ficou na declaração posta no meio. O comentário explica a regra em português e não cita o código de um achado (`commentsExplainTheRule` no `scripts/test_code_rules.py`); ADR, documento e teste podem citar. O teste novo entra depois do KDoc do vizinho, nunca entre o KDoc e o teste dele.
- ADR em `docs/adr/` se a feature tomou uma decisão de arquitetura, com a seção "Justificativa na documentação" ([formato](adr/README.md#formato)); `scripts/documentation.py` reprova o ADR sem ela.
- **Mapa de comportamento e retratos no mesmo PR.** Tela, botão, rota ou permissão nova ganha a linha em `docs/comportamento/<contexto>.md`, com o teste que a prova; `python scripts/behavior_map.py` reprova lacuna. Depois dos estágios que rodou, `./scripts/verify.ps1 -Stage Portraits -Update` regenera de uma vez os três retratos (sistema, HTTP e telas), o inventário de testes, o grafo e o mapa: rota e fato novos ganham a linha no arquivo do contexto dono, com `**a descrever**` e `**sem prova**` para você preencher, e permissão e página novas saem listadas. Quem implementa só revisa a diferença no PR. O retrato HTTP traz quantos comandos SQL cada rota executa (`q=`): uma consulta a mais aparece ali.

## Contexto novo

1. **Módulos:** `erp/<contexto>-api` (plugin `erp.kotlin`, pacote `erp.<contexto>.api`, só kernel e outros `-api`) e `erp/<contexto>` (plugin `erp.spring`, `api(project(":erp:<contexto>-api"))` e só o que os `import` usam). Copie o `build.gradle.kts` de um contexto parecido.
2. **`settings.gradle.kts`:** os dois `include`. **`erp/app/build.gradle.kts`:** `implementation(project(":erp:<contexto>"))`, e o `testImplementation` do `-api` se os testes de integração o importarem.
3. **Front:** o pacote `frontend/packages/<contexto>` (`package.json` com `"name": "@erp/<contexto>"` e `exports` só do `src/index.ts`, mais o `tsconfig.json`), declarado no `package.json` e no `tsconfig.json` do `@erp/app`, com a página no menu do shell.
4. **Harness:** as tabelas do contexto em `owners` no `TableOwnershipTest`; o arquivo `docs/comportamento/<contexto>.md` no mapa; o contexto em `CONTEXTS` do `scripts/coverage.py` (back e front). O Stryker (`npm run mutation`) acha sozinho o pacote que tiver `src/domain`.
5. `./scripts/verify.ps1 -Stage Fast`: o `ModuleGraphTest` e o `package-graph.test.ts` conferem as regras D1 a D6 do [ADR 0012](adr/0012-modulos-por-contexto.md).

## O que os perfis de acesso esqueceram

A feature foi entregue com dois itens desta receita faltando, e os dois só apareceram depois:

1. **Glossário (passo 7):** "Perfil de acesso" e a troca de nome para "Tipo de acesso" não entraram no glossário, que ainda chamava a conta com política de "Perfil gerenciado".
2. **`TableOwnershipTest` (passo 3):** `access_profile` e `access_profile_right` não foram registradas, e as duas regras de arquitetura ficaram vermelhas na branch.

Dos dois esquecimentos, o segundo hoje reprova por teste (`TableOwnershipTest`); o glossário segue no checklist do [template de PR](../.github/pull_request_template.md). Antes de abrir o PR, rode `./scripts/verify.ps1 -Stage Fast` (sem Docker) e depois `./scripts/verify.ps1`.

## Exportação para planilha

Nenhuma tela exporta CSV ou planilha hoje. A primeira que exportar deve neutralizar fórmulas: todo campo de texto que começa com `=`, `+`, `-`, `@`, tabulação ou retorno de carro sai com um apóstrofo na frente (`'=SOMA(...)`). Sem isso, um nome de cadastro ou um motivo digitado vira fórmula quando o arquivo é aberto no Excel ou no LibreOffice (auditoria 2.11). Valores numéricos exportados como número não passam por essa regra.
