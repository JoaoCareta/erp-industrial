# Como criar uma feature

Receita em sete passos, na ordem em que as dependências apontam: do domínio para fora. O exemplo é a feature de **perfis de acesso** (V57, commit `558dbd3`), no contexto Access. Troque `access` pelo contexto da sua feature.

Comece pelo teste que demonstra o comportamento (regra do [AGENTS.md](../AGENTS.md)). Cada contexto tem dois módulos do Gradle, `erp/<contexto>-api` e `erp/<contexto>` (o acesso fica em `platform/access-api` e `platform/access`), e um pacote do npm, `frontend/packages/<contexto>` ([ADR 0012](adr/0012-modulos-por-contexto.md)). Rode só o módulo com `./gradlew :erp:<contexto>:test`.

## 1. Regra e tipos em `domain`, com teste unitário

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/domain/` (no acesso, `platform/access/...`).
- A regra fica em método do agregado ou do tipo, com `ensure`/`ensureNoConflict` do kernel (`platform/kernel`). Sem Spring, sem JDBC, sem Jackson.
- Fábrica e grupo são `PlantId` e `GroupId` ([ADR 0005](adr/0005-identificadores-tipados.md)). Valores em reais são `Money`, sempre com duas casas, e quantidades decimais são `Quantity`; no JSON eles saem como texto. Dinheiro digitado passa por `moneyText` do kernel ([ADR 0008](adr/0008-dinheiro-com-duas-casas.md)). Limites ganham nome (`NAME_MAX`), valores fechados viram enum (`ProfileScope`).
- Exemplo: `ProfileInput.validate()` e `AdminProfile.replays()` em `access/domain/Administration.kt`; `Authority.unitWide` em `access/domain/Permissions.kt`.
- Teste: classe com `@Tag("unit")` em `erp/<contexto>/src/test/kotlin/erp/`, no mesmo módulo, sem banco (`AuthorityTest`, `CostRulesTest`). Sem a tag, `BoundariesTest` falha e a regra fica fora da mutação noturna (`mutation.yml`).

## 2. Serviço e porta em `application`

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/application/`.
- O serviço abre a transação (`@Transactional` só existe aqui), carrega o agregado, chama a regra e grava pela porta.
- **Toda ação é atômica** ([ADR 0010](adr/0010-toda-acao-e-atomica.md)): a primeira coisa do comando é a trava do dono do dado (`PlantLock.lock`, `AdministrationGate.lockedGroup`, `aggregate(..., lock = true)`, o `lock` da conta). Ler, decidir e só depois travar deixa duas chamadas simultâneas passarem pela mesma conferência. Saldo que não pode ficar negativo baixa com `update ... where saldo >= ?` e confere a contagem.
- Comando que muda a fábrica publica o seu fato (um `PlantEvent` na `api` do contexto) **depois** de gravar; uma repetição idempotente não grava e não publica. O `FactDiscipline` (`erp/app/src/test/kotlin/erp/`) cerca todo método `@Transactional` nos testes de integração e falha se o fato sair antes da gravação ou sem gravação. Na administração de acesso, o comando termina em `AdministrationGate.done`, que audita e publica juntos.
- A porta é uma interface em `Ports.kt`. Leituras de lista devolvem direto o tipo de resposta ([ADR 0001](adr/0001-leitura-por-sql-direto.md)).
- Se outro contexto precisa do dado, publique na `api`, que mora no módulo `erp/<contexto>-api`; se você precisa do dado de outro, declare a SPI na sua `api` ([ADR 0002](adr/0002-spi-na-api-do-consumidor.md)). O módulo que usa o `-api` de outro contexto declara a dependência no próprio `build.gradle.kts`, igual aos `import` (`ModuleGraphTest`). Porta nova entra em `PortContractTest` (`erp/app/src/test/kotlin/erp/`) com a resposta para dado ausente e o erro que o consumidor espera.
- Exemplo: `ProfileAdministrationService.createProfile`/`updateProfile` e a porta `ProfileRepository` em `access/application/Ports.kt`.

## 3. Repositório JDBC e migração Flyway

- Repositório: `erp/<contexto>/src/main/kotlin/erp/<contexto>/adapters/persistence/`. O argumento SQL da fábrica é `plant.value`. Enum grava a `.key` e é lido com `stored<E>(texto)`, que falha numa chave desconhecida (dado corrompido, não entrada inválida). Leitura que sempre devolve um valor (`count`, `coalesce`) usa `one(...)` do `platform/persistence`, sem `!!` e sem ramo de nulo para cobrir.
- Migração: `platform/access/src/main/resources/db/platform/` ou `erp/app/src/main/resources/db/erp/`, `V<n>__<contexto>_<o_que_muda>.sql`, na sintaxe do MariaDB, no módulo dono da tabela (`access` em `db/platform`, o resto em `db/erp`) e com o próximo número desse módulo. Ela não é editada depois do merge e precisa funcionar com a versão anterior da API ainda no ar. [ADR 0011](adr/0011-migracoes-por-modulo.md)
- **Tabela nova entra em `owners` no `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt`**, no contexto dono. Sem isso, `everyTableHasExactlyOneOwner` e `onlyTheOwnerQueriesItsTables` falham.
- Exemplo: o próximo arquivo de `db/platform` seria `V4__access_<o_que_muda>.sql`; repositórios `JdbcProfiles`, `JdbcPolicies`.

## 4. Controller

- Onde: `erp/<contexto>/src/main/kotlin/erp/<contexto>/adapters/web/`.
- Toda rota declara a ação com `@RequiresAction(Permission.X)` ou chama o `Authorizer` (no controller ou no serviço). Rota sem ação é `@SignedInRoute` (só a própria conta) ou `@PublicRoute` (sem token, e o caminho entra em `PUBLIC_ROUTES`). `BoundariesTest.everyRouteDeclaresItsAuthorization` falha na rota que não fizer nenhum dos quatro. Rota que filtra linhas ou campos por setor leva `@ScopedProjection`; sem a marca, o `UnitProjectionGuard` exige a fábrica inteira ([ADR 0003](adr/0003-modelo-de-autorizacao.md)).
- Enum na rota ou na query chega como texto e passa pelo `parse` do enum (`Kind.parse(kind)`): a conversão do Spring aceitaria também o nome da constante. `BoundariesTest.routesReceiveEnumKeysAsText` barra o parâmetro tipado.
- Controller com rotas `/api/units/{plant}/...` declara o módulo com `@UnitRoutes(UnitModule.X)`; é por ele que o `UnitProjectionGuard` exige o módulo inteiro da conta gerenciada. `BoundariesTest.unitRoutesDeclareTheirModule` falha sem a marca.
- Exemplo: `UserAdministrationController.createProfile`.
- Teste de fluxo HTTP com MariaDB: `UserAdministrationTest`.

## 5. Contrato

- Rota e esquemas em `docs/openapi.json`.
- Regenerar os tipos do front: em `frontend/`, `npm run api:types` (grava `packages/shared/src/api/schema.d.ts`). Os dois arquivos vão no mesmo commit.

## 6. Front

- `frontend/packages/<contexto>/src/domain/` (regras e tipos de tela), `api.ts` (chamadas), `components/` (telas), e o que outros contextos usam sai pelo `index.ts`. Outro contexto só pelo pacote dele (`@erp/<contexto>`), declarado no `package.json` e no `tsconfig.json` do pacote. O `frontend/tests/package-graph.test.ts` reprova o import fora do `index.ts` e a dependência declarada diferente da importada. Arquivo até 200 linhas (ESLint).
- Exemplo: `packages/access/src/domain/administration.ts`, `packages/access/src/api.ts`, `packages/access/src/components/Profiles.tsx`.
- Testes: `frontend/tests/user-administration.test.tsx` e a jornada `frontend/e2e/user-administration.spec.ts`.

## 7. Documentação

- **Termo novo em `docs/glossario.md`**, com o nome da tela, o nome do código e o contexto dono.
- Dependência nova em `docs/versoes.md`.
- KDoc/TSDoc nas regras não óbvias.
- ADR em `docs/adr/` se a feature tomou uma decisão de arquitetura.
- **Mapa de comportamento e retratos no mesmo PR.** Tela, botão, rota ou permissão nova ganha a linha em `docs/comportamento/<contexto>.md`, com o teste que a prova; `python scripts/behavior_map.py` reprova lacuna. Se a mudança altera o retrato do sistema, o HTTP ou o das telas, regenere-o e revise a diferença no PR.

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

Antes de abrir o PR, rode `./scripts/verify.ps1 -Stage Fast` (sem Docker) e depois `./scripts/verify.ps1`, e confira o checklist do [template de PR](../.github/pull_request_template.md).

## Exportação para planilha

Nenhuma tela exporta CSV ou planilha hoje. A primeira que exportar deve neutralizar fórmulas: todo campo de texto que começa com `=`, `+`, `-`, `@`, tabulação ou retorno de carro sai com um apóstrofo na frente (`'=SOMA(...)`). Sem isso, um nome de cadastro ou um motivo digitado vira fórmula quando o arquivo é aberto no Excel ou no LibreOffice (auditoria 2.11). Valores numéricos exportados como número não passam por essa regra.
