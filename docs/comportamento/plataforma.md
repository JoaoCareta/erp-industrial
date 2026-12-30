# Plataforma

Núcleo compartilhado por todos os contextos: `erp/app/src/main/kotlin/erp/Application.kt` e `platform/kernel`, `platform/web` e `platform/persistence` (pacote `erp.shared`), mais a configuração em `erp/app/src/main/resources/application.properties` e as migrações em `db/platform`, `db/erp`, `db/callback` e `seed/demo`. A plataforma não tem permissões próprias: suas rotas são públicas (`@PublicRoute`) ou de qualquer conta autenticada (`@SignedInRoute`). A rota pública `GET /api/tenant` e `GET /api/me/context` pertencem ao Acesso ([acesso](acesso.md)).

## Telas e ações

A plataforma não tem tela. A interface não consulta `GET /api/ready` nem `GET /api/ready/detail`; elas servem ao deploy.

## Movimento na interface

Vale para todas as telas; o código mora em `frontend/packages/shared/src/ui` (`motion.ts`, `motion.css`, `LiveValue`, `Loading`, `useRowMotion`), sem biblioteca. Quatro regras: o movimento mostra algo que mudou (nunca enfeita a tela parada); o estado novo já vale antes de a animação começar, e clique, teclado e foco não esperam por ela; no uso diário dura até 300 ms (o encerramento da OS e a junção do kit, uma vez só, até 850 ms); com "reduzir movimento" ligado no aparelho nada se desloca, e fica só o acender da cor. O leitor de tela lê só o valor novo.

| O que se vê | Onde | Prova |
|---|---|---|
| O valor que mudou rola do antigo para o novo e acende em amarelo (`LiveValue`) | Kanban, situação do turno, montagem, movimentos e gestão do Painel | `motion.test.tsx › o valor que muda guarda o anterior só para o desenho; o primeiro não anima` |
| O cartão viaja da etapa apontada até a seguinte (ou **Concluído**) na volta ao quadro; no celular, que mostra uma etapa por vez, só a contagem muda | Kanban | `kanban.test.tsx › de volta ao quadro, as peças apontadas viajam para a etapa seguinte uma vez só, e a contagem mostra a mudança`; `domain-production.test.ts › as peças apontadas vão para a próxima etapa da mesma peça ou, na última, para o Concluído`; `motion.test.tsx › o cartão viaja por uma cópia fora da leitura, que some ao chegar` |
| O número da OS sai de onde foi clicado e chega ao lugar dele na OS ou na etapa; se a tela demora, aparece no lugar | Ordens de produção, Kanban | `motion.test.tsx › o número sai de onde foi clicado e chega ao lugar dele na tela seguinte, uma vez só`; `motion.test.tsx › a tela que demora a abrir e o movimento reduzido mostram o número no lugar, sem viagem` |
| O encerramento carimba a situação, uma vez, para quem encerrou | OS | `production.test.tsx › encerramento preserva recebimentos e permite consultar o motivo` |
| Os produtos se juntam na separação recém-confirmada do kit de produtos | Planejamento | `planning.test.tsx › na separação confirmada do kit de produtos, só a nova junta os produtos` |
| A linha que entrou acende e as outras abrem espaço; a estornada acende em vermelho. Página, filtro ou busca nova não anima | Tabelas (`DataTable`) | `motion.test.tsx › a linha nova acende e as outras deslizam para abrir espaço`; `motion.test.tsx › só o registro que entrou numa tabela que continua a mesma conta como linha nova`; `motion.test.tsx › com movimento reduzido a linha nova só acende, e a estornada também` |
| O botão mostra que está gravando e, confirmado, desenha um ✓ sem mudar de largura | Formulários (`EntryForm`) | `entry-form.test.tsx › a nova tentativa apaga a mensagem da anterior enquanto grava: só fica a da última ação` |
| A espera de uma tabela mostra o contorno dela, e o leitor de tela ouve "Carregando…" (`Loading`) | Listas e tabelas | `motion.test.tsx › a espera da tabela anuncia o texto e esconde o contorno do leitor de tela` |
| A janela de confirmação cresce a partir do botão que a abriu; o foco inicial não muda | Janelas | `motion.test.tsx › a janela cresce a partir do botão que a abriu e abre parada com movimento reduzido` |
| A barra amarela do item aberto desliza no menu e nas abas; o navegador sem âncora de CSS a mostra parada em cada item | Menu e abas | `dashboard-layout.spec.ts › a barra do item aberto fica embaixo dele no menu, com e sem movimento` |

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/ready` | pública (`@PublicRoute`, em `PUBLIC_ROUTES`, `permitAll`) | Responde `{"ready": true}` com 200 quando todo módulo do Flyway carregado (plataforma, ERP e, com `ERP_DEMO=true`, demonstração) tem ao menos uma migração aplicada e nenhuma falhada, o diretório de identidades está configurado (`ERP_DIRECTORY_BASE`, `ERP_DIRECTORY_CLIENT` e `ERP_DIRECTORY_SECRET` não vazios, sem contatar o Keycloak) **e** o banco responde a um `select 1` pelo pool da API em até 2 s; senão `{"ready": false}` com 503. As migrações são lidas uma vez, ao fim da partida, e o pedido não abre conexão nova; a migração de uma versão mais nova que falhou não conta, para a volta à versão anterior ficar pronta. Não detalha o estado interno. | `ContractTest#declaredResponsesAreTheOnesTheRoutesProduce()`, `ReadinessTest#readyOnlyWithMigrationsAndDirectory()`, `ReadinessTest#notReadyWithoutAppliedMigrationsOrDirectory()`, `ReadinessTest#notReadyWithAFailedMigration()`, `ReadinessTest#notReadyWhileAnyModuleLacksMigrations()`, `ReadinessTest#aFailedMigrationOfANewerVersionDoesNotCount()`, `ReadinessTest#notReadyWhileTheDatabaseDoesNotAnswer()`, `ReadinessFlowTest#askingForReadinessOpensNoConnection()`, `ReadinessFlowTest#withTheDatabaseDownTheAnswerIsNotReadyAndQuick()`, `ReadinessFlowTest#aNewerMigrationThatFailedDoesNotHoldTheRollback()`, `DatabaseProbeTest#aPoolWithoutConnectionsAnswersNoWithoutWaitingForIt()`, `EngineeringTest#httpErrorsAndReadiness()` |
| `GET /api/ready/detail` | conta autenticada (`@SignedInRoute`); sem token 401 | Devolve `{"migrations": <total de migrações aplicadas sem falha em todos os módulos>, "directoryConfigured": <bool>}`. | `ContractTest#declaredResponsesAreTheOnesTheRoutesProduce()`, `ReadinessTest#readyOnlyWithMigrationsAndDirectory()`, `EngineeringTest#httpErrorsAndReadiness()` |
| `* /error` | conta autenticada (fora de `PUBLIC_ROUTES`); sem token 401 | Rota do Spring (`BasicErrorController`) para onde o servidor desvia um erro não tratado: responde com o status do erro e sem a mensagem da exceção (`spring.web.error.include-message=never`). Nenhuma tela a chama. | `PlatformCharacterizationTest#unhandledErrorsAnswerWithTheirStatusAndWithoutTheExceptionMessage()` |

## Regras de negócio

### Segurança HTTP (`shared/web/Security.kt`, `Routes.kt`, `Web.kt`)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| API sem sessão, sem CSRF; só `PUBLIC_ROUTES` (`/api/ready`, `/api/tenant`) abrem sem token; o resto exige JWT. | 401 sem corpo | `EngineeringTest#httpErrorsAndReadiness()`, `DashboardChangesTest#changesWakeOnlyTheFactoryAfterCommittedWrites()` |
| O 401 responde só `WWW-Authenticate: Bearer`, sem o endereço de metadados do host interno (auditoria P2.5). O próprio endereço (`/.well-known/oauth-protected-resource`), que o Spring Security 7 publicaria sem token, responde o mesmo 401. | 401, cabeçalho `Bearer` | `DashboardChangesTest#changesWakeOnlyTheFactoryAfterCommittedWrites()`, `PlatformCharacterizationTest#theProtectedResourceMetadataStaysClosed()` |
| Toda rota declara a autorização (`@RequiresAction`, chamada ao `Authorizer` que nega, `@SignedInRoute` ou `@PublicRoute`); as rotas `@PublicRoute` são exatamente `PUBLIC_ROUTES`. | falha de arquitetura | `BoundariesTest#everyRouteDeclaresItsAuthorization()` |
| O emissor do token escolhe o validador a cada requisição (`TenantAuthentication`): emissor desconhecido ou de cliente suspenso é recusado antes da assinatura. | 401 (`InvalidBearerTokenException` "Emissor não aceito") | `TenantIsolationTest#onlyIssuersOfActiveClientsAreAccepted()` |
| O validador exige o emissor exato, a assinatura do JWKS daquele realm e a audiência `erp-api`; token sem audiência é recusado. | 401 | `TenantIsolationTest#onlyTokensIssuedForTheErpApiAreAccepted()` |
| Os validadores ficam em cache por par (emissor, JWKS); trocar o JWKS cria outro validador. | — | `TenantIsolationTest#onlyIssuersOfActiveClientsAreAccepted()` |
| `currentActor()` exige principal JWT; sem ele, `DomainError.Forbidden`. O ator é (emissor, assunto). | 403 | `FoundationRulesTest#requestsWithoutTokenAreForbidden()` |

### Erros do domínio → HTTP (`ErrorHandler`)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Toda recusa vai à tela como frase: a mensagem do domínio (e as fixas abaixo) ganha ponto final quando não termina com ".", "!" ou "?" (`Text.sentence`; Dia na fábrica, R1-11). O domínio e os testes de domínio seguem com a mensagem sem o ponto; quem confere o `error` da resposta HTTP confere a frase com ponto. A tela também termina com ponto as recusas que ela mesma dá (casas decimais, "Entre novamente.", "Acesso negado.") | "Login em uso" → 409 "Login em uso." | `WebErrorsTest#everyRefusalEndsWithAFullStop()`; `KernelInputsTest#aRefusalEndsWithAFullStop()`; `ui.test.tsx › entrada indisponível e conta suspensa`; `shared.test.tsx › o número bem formado com mais de 2 casas recebe a mesma recusa do servidor` |
| `DomainError.Invalid` (também `ensure`, `ensureNotNull`) vira 400 com `{"error": mensagem}`. | 400 + mensagem do domínio | `UserAdministrationTest#anOperatorCannotGiveAdministrativePrivilegesOrClaimForeignTeams()` |
| `DomainError.NotFound` (`notFound`) vira 404 com a mensagem. | 404 | `TenantIsolationTest#theLoginPageFindsTheClientByItsAddressAndRevealsNoOther()` |
| `DomainError.Conflict` (`conflict`, `ensureNoConflict`) vira 409 com a mensagem. | 409 | `UserAdministrationTest#anAdministratorCannotResetAnotherAdministratorsPassword()` |
| `DomainError.Unavailable` vira 503 com a mensagem. | 503 | `FoundationRulesTest#unavailableDependencyAnswers503WithMessage()` |
| A trava que o banco não deu (`PessimisticLockingFailureException`), por impasse, pela espera de 20 s que se esgotou (erro 1205) ou porque outra transação mudou a linha depois do retrato desta (erro 1020), os dois reconhecidos pelo código do banco (`NestedPool.sqlExceptionTranslator`), com a transação inteira desfeita, vira 503 e pede para tentar de novo, em qualquer rota: nada foi gravado, e repetir é seguro. A exceção vai ao log como aviso. A tela de Permissões mostra a frase e mantém o que foi marcado (`heldByAnother`); as outras tratam todo 503 como resultado pendente, com a orientação delas de reenviar a mesma operação (`unansweredText`). | 503 "Outra pessoa está gravando os mesmos dados; tente de novo." | `WebErrorsTest#aLockFailureAsksToTryAgain()`; `WebErrorsTest#aLockWaitThatRunsOutAsksToTryAgain()`; `WebErrorsTest#aRowChangedByAnotherTransactionAsksToTryAgain()`; `QueryLimitsTest#aWaitThatRunsOutIsALockFailureAndKeepsNothing()` |
| `DomainError.Forbidden` vira 403 **sem corpo**: a negativa não revela se a unidade, o recurso ou a ação existem. | 403 vazio | `JourneyTest#sectorAndSuspension()` |
| `IllegalArgumentException`, `HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException`, `BindException` (o filtro malformado de uma rota que os recebe num objeto) e `ServletRequestBindingException` (o parâmetro de consulta que falta) viram 400 com a mensagem fixa, sem o texto da biblioteca (auditoria 2.16 e 3.7). | 400 "Dados inválidos." | `WebErrorsTest#malformedInputGetsAFixedMessage()`, `WebErrorsTest#aMissingParameterGetsTheSameMessage()`, `EntryIntegrityTest#malformedFiltersGetTheSameFixedMessage()` |
| `spring.web.error.include-message=never`: erros não tratados não expõem a mensagem. | 500 sem mensagem | `PlatformCharacterizationTest#unhandledErrorsAnswerWithTheirStatusAndWithoutTheExceptionMessage()` |
| Data na URL só no formato do contrato (`2026-02-01`), qualquer que seja o idioma do navegador (`spring.mvc.format.date=iso`). | 400 "Dados inválidos." | `PlatformCharacterizationTest#datesInTheUrlAreIsoWhateverTheBrowserLanguage()` |
| Na tela, a leitura (`GET`) espera a resposta por até 30 s, mais do que os 25 s da espera longa do painel: passou disso, ela falha e a tela oferece "Tentar novamente" (achado 6 do manual). A gravação não tem limite depois de enviada, porque sem a resposta não se saberia se ela valeu; a espera do login, antes do envio, tem 30 s. | "O servidor demorou a responder. Tente novamente."; "Sem conexão com o servidor: nada foi enviado agora. Tente de novo." | `shared.test.tsx › a leitura sem resposta falha no limite; a gravação e a leitura que a tela largou, não`, `shared.test.tsx › a espera pelo login tem limite: a leitura falha e a gravação, antes do envio, diz que nada foi enviado` |

### Entradas e valores do kernel (`shared/kernel`)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| `Text.clean`: NFKC, menos o "ª" e o "º", que ficam como digitados ("2ª conferência", A2-27), remove controle e invisíveis (`\p{Cc}\p{Cf}`), apara as pontas; `Text.of` exige 1..max; `Text.key` compara sem caixa e sem acento ("2ª" e "2a" dão a mesma chave). | 400 com a mensagem do chamador | `KernelInputsTest#textDropsControlAndInvisibleCharactersAndLimitsLength()` |
| `Login`: `[a-z0-9._-]{3,64}`. | — (mensagem do chamador) | `KernelInputsTest#loginsAreLowercaseAsciiOnly()` |
| `BusinessDate.of`: data entre 01/01/2000 e hoje no fuso da fábrica. | 400 "Informe uma data entre 01/01/2000 e hoje" | `KernelInputsTest#businessDatesStayBetween2000AndToday()` |
| `BusinessDate.period`: período entre 2000 e 2100 e de no máximo 1 ano. | 400 "Informe um período entre 2000 e 2100" / "O período máximo é de 1 ano" | `KernelInputsTest#businessDatesStayBetween2000AndToday()` |
| Dinheiro digitado (`isMoneyText`/`moneyText`): `\d{1,13}(\.\d{1,2})?`, de zero até o teto; `Money` sempre com 2 casas, arredondado meio para cima; `cents` exato. | 400 com a mensagem do chamador | `KernelInputsTest#moneyHasTwoPlacesAndACeiling()`, `KernelInputsTest#centsAreExactAndShareTheUnitPriceCeiling()`, `KernelValuesTest#moneyKeepsCentsAndComparesByValue()` |
| Tetos (`Caps`): unidades de produto acabado 1.000.000; peças ou unidades do chão de fábrica 100.000.000; preço unitário R$ 1.000.000.000; documento R$ 100.000.000.000. | 400 | `ValueJsonTest#integersHaveACeiling()`, `KernelInputsTest#moneyHasTwoPlacesAndACeiling()` |
| `integerAtLeast`: inteiro JSON estrito (sem texto nem fração) entre mínimo e `Caps.UNITS`. | 400 "Informe um número inteiro a partir de N" | `ValueJsonTest#integersHaveACeiling()` |
| Campo inteiro do corpo com número quebrado (4.5) é recusado em toda rota; o padrão do Jackson o cortaria para 4 sem avisar (`ValueJson.wholeNumbers`, ADR 0022). | 400 | `PartSheetFlowTest#theTimePerCycleAndTheYieldTravelAndRefuseWhatIsNotAWholeNumber()` |
| `DecimalText`: até 12 inteiros e 2 casas (ADR 0016), sem arredondamento; `parsePositive` recusa zero. `Limits.TYPED_SCALE = 2`: `fitsTyped` aceita positivo (ou zero) < 10¹² com até duas casas, `requireTyped` recusa a terceira casa e `roundedTyped` arredonda meio para cima. A quantidade de matéria-prima digitada nas fichas tem `Limits.SHEET_QUANTITY_SCALE = 4`: `requireSheetQuantity` recusa a quinta casa e `roundedTyped(scale)` arredonda a quatro ([ADR 0018](../adr/0018-quantidade-da-ficha-com-quatro-casas.md)). | 400 com a mensagem do chamador; 400 "Informe no máximo 2 casas decimais" (três casas ou mais) / "Informe no máximo 4 casas decimais" (cinco casas ou mais na quantidade de matéria-prima da ficha) | `FoundationRulesTest#positiveDecimalsRejectZero()`, `KernelValuesTest#decimalHelpersAndReason()`, `KernelValuesTest#typedDecimalsTakeAtMostTwoPlaces()`; `KernelValuesTest#sheetQuantitiesTakeAtMostFourPlaces()` |
| `Quantity` exata, igual pelo valor, texto sem zeros à direita; `fitsMaterialLedger` aceita só positivos < 10¹² com até 6 casas. | — | `KernelValuesTest#quantityIsExactAndPlain()`, `KernelValuesTest#decimalHelpersAndReason()` |
| `Reason.of`: motivo limpo por `Text.clean` (NFKC, sem caracteres invisíveis, aparado) de 1 a 500 caracteres; motivo só de invisíveis é recusado. | 400 "Informe um motivo de até 500 caracteres" | `KernelValuesTest#decimalHelpersAndReason()`, `KernelValuesTest#reasonDropsInvisibleCharacters()` |
| `stored`: chave desconhecida lida do banco é dado corrompido (`error`), não erro de validação. | 500 "Chave desconhecida: …" | `AuthorityTest#storedKeysResolveAndAnUnknownOneIsCorruptData()` |

### Paginação e busca (`Paging.kt`)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Página de no máximo 100 itens; `next` é o cursor da última linha mostrada (chaves separadas por `~`) e é nulo na última página. | — | `KernelInputsTest#pageCarriesTheCursorOfTheLastShownRowOnlyWhenAnotherPageExists()` |
| `pageCursor`: cursor com outro número de partes ou que não converte. | 400 "Página inválida" | `KernelInputsTest#pageCarriesTheCursorOfTheLastShownRowOnlyWhenAnotherPageExists()`, `UserAdministrationTest#peopleListIsPagedSearchedAndEachPersonIsReadAlone()` |
| A página seguinte (`FilteredQuery.before`) limita também a primeira coluna da ordem, além da comparação da tupla: o MariaDB não usa a tupla para achar a faixa no índice. | — | `FilteredQueryTest#thePositionAfterThePreviousPageAlsoLimitsTheFirstColumn()`, `PagedReadsTest#salesWithTheSameDateAndTimeAreReadOnceAndByTheIndex()` |
| `Search.of`: texto limpo, vazio vira nulo, até 100 caracteres; `Search.contains` escapa `%`, `_` e `\`; `Search.like` compara no banco sem caixa nem acento (`collate utf8mb4_unicode_ci`), nas buscas de Compras, Vendas, Terceiros e Pessoas (Terceiro dia, T1-08). | 400 "Busque com até 100 caracteres" | `KernelInputsTest#searchIsCleanBoundedAndMatchesLikeWildcardsLiterally()` |
| `IN_CHUNK`: listas `in (...)` em lotes de 500 valores (250 pares ou 166 trios); com 1000 o banco trocaria a lista por uma subconsulta. | — | `KernelInputsTest#searchIsCleanBoundedAndMatchesLikeWildcardsLiterally()`; `BoundariesTest#batchesUseInChunk()`; `HistoryReadsTest#aFullChunkOfStageNamesReadsOnlyItsReports()` |

### JSON (`ValueJson.kt`, `Shown.kt`)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| `Money` e `Quantity` trafegam como texto decimal (`"10.00"`, `"0.5"`). | — | `ValueJsonTest#valuesTravelAsDecimalText()` |
| Enums trafegam pelo `toString` (chave `Keyed`), na leitura e na escrita. | — | `DomainJsonContractTest#domainJsonMatchesTheRecordedContract()` |
| `Shown` é escrito em português: `Reais` → `R$ 1.234,50` (pt-BR, `#,##0.00`), `Percent` → `12,5%`, `Plain` → o texto, `Label` → o rótulo do campo (`Comissão · Loja`). | — | `ValueJsonTest#shownMoneyIsWrittenInBrazilianPortugueseWithThousands()`; `ValueJsonTest#fieldLabelsAreWrittenHere()`; `IntermediateLotFlowTest#checksPartialInternalProductionAndReconcilesTheConsumedPlatesAtClosure()` |
| Na tela, `money()` e `currency()` escrevem o real como `R$ 1.234,50` com espaço que não quebra (U+00A0) entre o símbolo e o valor: numa tela estreita o `R$` não fica no fim de uma linha e o valor no começo da outra (validação de 11/12). | — | `shared.test.tsx › dinheiro preserva centavos além do inteiro seguro`; `domain-costs.test.ts › valores em reais e percentuais` |
| Limites de leitura (auditoria 2.13): documento 4 MiB, texto 1 MiB, número 40 dígitos, aninhamento 64, nome 256. | 400 "Dados inválidos." | `ValueJsonTest#jsonReadingHasLimits()` |
| Corpo recusado não é lido além de 1 MB (`server.tomcat.max-swallow-size`, auditoria 4.5). O teste fixa a configuração: o MockMvc não passa pelo Tomcat. | — | `PlatformCharacterizationTest#theServerSwallowsAtMostOneMegabyteAndTrustsTheLocalProxyHeaders()` |

### Migrações (`Migrations.kt`, ADR 0011)

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Um Flyway por módulo, em ordem: `platform` (`db/platform`, histórico `flyway_history_platform`), `erp` (`db/erp`, `flyway_history_erp`) e, só com `ERP_DEMO=true`, `demo` (`seed/demo`, `flyway_history_demo`). Todos incluem `db/callback`. | — | `MigrationsTest#platformFirstAndOnlyItRefusesAnUnknownDatabase()`, `ErpSchemaTest#demoOnlyWhenEnabled()`, `MigrationsTest#twoModulesWithTheSameKeyAreRefused()` |
| Só a plataforma sobe sem `baselineOnMigrate`: diante de um banco com tabelas e sem o histórico dela, a API recusa subir. `erp` e `demo` começam numa linha de base V0. | falha na partida | `MigrationsTest#platformFirstAndOnlyItRefusesAnUnknownDatabase()` |
| A estratégia de migração do Spring roda os módulos em ordem antes de liberar o banco; ao subir, nenhum módulo fica com migração pendente. | — | `RecentUpgradeTest#migratesTheRecentInstallationToTheCurrentSchema()`, `ServerCollationTest#migratesADatabaseCreatedWithTheServerDefaultCollation()` |
| `ERP_MIGRATIONS_ROOT` troca a raiz (`filesystem:` de outra revisão) só para o ensaio de upgrade. | — | `RecentUpgradeTest#migratesTheRecentInstallationToTheCurrentSchema()` |
| Cada módulo numera `V1..Vn` sem lacunas nem repetições, no padrão `V<n>__nome.sql`. | falha de arquitetura | `MigrationLayoutTest#everyModuleNumbersItsMigrationsWithoutGapsOrRepeats()` |
| A plataforma cria só tabelas do Acesso e nunca aponta FK para tabela do ERP; o ERP não cria tabela do Acesso. | falha de arquitetura | `TableOwnershipTest#eachModuleCreatesOnlyItsOwnTables()` |
| As migrações usam `DB_MIGRATE_USER`/`DB_MIGRATE_PASSWORD` quando definidos (auditoria P4.1); a conta da API não altera o esquema nem derruba os gatilhos. | erro do banco | `AuditTrailTest#theApiAccountCannotChangeTheSchemaOrDropTheGuards()` |

O corte dos ADRs 0011 e 0036 (baselines da plataforma e do ERP num banco novo, até as visões, depois os dados e por fim os gatilhos) não roda na API. O `CutoverTest` só roda pelo `scripts/cutover.ps1` e, quando a revisão refaz as baselines, pelo `scripts/upgrade.ps1`; por isso fica fora da conferência deste mapa.

### Collation

| Regra | Erro e mensagem | Prova |
|---|---|---|
| O callback `db/callback/beforeEachMigrate.sql` roda antes de cada migração, em todo módulo: `alter database character set utf8mb4 collate utf8mb4_nopad_bin` (o servidor de produção cria bancos em `utf8mb4_uca1400_ai_ci`). | — | `ServerCollationTest#migratesADatabaseCreatedWithTheServerDefaultCollation()`, `MigrationLayoutTest#theCollationCallbackIsTheOnlyFileOutsideTheModules()` |
| Toda tabela base termina em `utf8mb4_nopad_bin`. | — | `ServerCollationTest#migratesADatabaseCreatedWithTheServerDefaultCollation()` |

### Banco e transações

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Nenhuma consulta passa de 30 s (`connection-init-sql`, `max_statement_time=30`, auditoria P5.3). | erro do banco | `QueryLimitsTest#everyConnectionStopsAQueryAfterThirtySeconds()` |
| A espera por uma trava de linha acaba em 20 s (`connection-init-sql`, `innodb_lock_wait_timeout=20`), antes do teto da consulta: a falha é a de trava, e não a de consulta demorada (ADR 0010). | 503 "Outra pessoa está gravando os mesmos dados; tente de novo." | `QueryLimitsTest#theWaitForALockEndsBeforeTheQueryLimit()` |
| Pool de 10 conexões (`hikari.maximum-pool-size`); o Painel usa no máximo 3, e quem espera a vaga não segura conexão. | 503 "Painel ocupado; tente de novo em instantes" | `ReportGateTest#reportsBeyondTheSlotsWaitAndThenGiveUp()`; `ReportGateTest#whoWaitsForASlotHoldsNoConnection()` |
| A transação de dentro (`REQUIRES_NEW`: auditoria da negativa, reserva automática de peças) usa um pool só dela, de 2 conexões, com a mesma configuração: o pool principal ocupado não a segura. Ela não abre outra transação ([ADR 0031](../adr/0031-transacao-de-dentro-com-pool-proprio.md)). | 500 "A transação de dentro não abre outra transação (ADR 0031)" (`IllegalStateException`) | `NestedPoolTest#simultaneousDenialsAnswerAndAreAudited()`, `NestedPoolTest#theAutomaticReservationRunsWithTheMainPoolTaken()`, `NestedPoolTest#theInnerTransactionNeverOpensAnother()`, `NestedPoolSettingsTest#bothPoolsShareTheSettingsAndCloseTogether()` |
| Isolamento padrão `READ_COMMITTED`: quem esperou uma trava vê o commit anterior. | — | `PlatformCharacterizationTest#everyPooledConnectionReadsCommittedData()` |
| `one(...)` exige exatamente um valor/linha; nulo é invariante quebrada (o projeto não usa `!!`). | 500 "Consulta sem valor: …" (`IllegalStateException`); com o `RowMapper`, nenhuma ou mais de uma linha também falha | `PlatformCharacterizationTest#oneDemandsExactlyOneValueOrRow()` |
| `Clock` da aplicação em UTC (`Application.clock()`), substituível nos testes. | — | `FoundationRulesTest#applicationClockIsUtc()` |
| `ClientAddress.current()`: IP do pedido em curso para a auditoria, até 45 caracteres; atrás do proxy vale o `X-Forwarded-For` (`server.forward-headers-strategy=native`); fora de um pedido, nulo. | — | `FoundationRulesTest#clientAddressIsTheCurrentRequestAddressUpTo45Characters()`, `PlatformCharacterizationTest#theServerSwallowsAtMostOneMegabyteAndTrustsTheLocalProxyHeaders()` |

## Fatos publicados

O kernel define o contrato dos fatos; quem publica cada fato concreto é o contexto dono (ver os demais arquivos).

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `PlantEvent` (interface: todo fato de fábrica) | Publicado na transação do comando de cada contexto; só depois de gravar e por último. | `PlantChangeRelay.on(PlantEvent)` do Painel, `@TransactionalEventListener(AFTER_COMMIT)`: avisa o Painel da fábrica. | `DashboardChangesTest#changesWakeOnlyTheFactoryAfterCommittedWrites()` |
| `CatalogChanged(group)` | Engenharia muda o catálogo do grupo (`EngineeringServices`). | `PlantChangeRelay.on(CatalogChanged)`, `AFTER_COMMIT`: avisa todas as fábricas do grupo. | `DashboardChangesTest#catalogChangesWakeEveryFactoryOfTheGroupAndAdministrationChangesOnlyItsPlant()` |

## Dados

A plataforma não é dona de tabela no `TableOwnershipTest`. Ela define os históricos do Flyway, fora do mapa de donos: `flyway_history_platform`, `flyway_history_erp` e `flyway_history_demo`. Os arquivos de migração são:

- `db/platform`: `V1__platform_baseline_tables.sql`, `V2__platform_baseline_views.sql`, `V3__platform_baseline_triggers.sql`, `V4__access_add_finance_url.sql`, `V5__access_create_plant_lock.sql`, `V6__access_add_sector_revision.sql` (a revisão do setor, ADR 0043), `V7__access_index_audit_target.sql` (o índice do histórico pelo alvo, de onde sai o nome do setor excluído) (tabelas do Acesso, ver [acesso](acesso.md)).
- `db/erp`: `V1__erp_baseline_tables.sql`, `V2__erp_baseline_views.sql`, `V3__erp_baseline_triggers.sql`, `V4__erp_number_under_plant_lock.sql` (os dois gatilhos de numeração travam `plant_lock`), `V5__erp_add_revision.sql` (a revisão dos cadastros, ADR 0043), `V6__stock_create_part_offer.sql` (as ofertas de peças por fazer, ADR 0044), `V7__production_settle_closed_order_parts.sql` (o total das peças das OS encerradas e o dos movimentos de peças, ADR 0045), `V8__stock_store_material_balance.sql` (o físico na conta de material e o que resta de cada reserva, ADR 0046), `V9__erp_bound_history_reads.sql` (o total dos lotes de terceiros já liberados, ADR 0051, e os índices dos lotes, pela liberação e pelo terceiro, dos apontamentos por data, para a Produtividade, e das conferências por data, para a quinzena), `V10__stock_store_lot_remainder.sql` (o que as baixas usaram de cada entrada do intermediário, ADR 0052, e a oferta pendente ligada à conta da peça, ADR 0044), `V11__erp_bound_period_reads.sql` (os índices por data da criação da OS, do estorno do apontamento e da correção de unidades, com a data dela em `applied_at`, e o estorno da compra lido pelo lançamento, ADR 0053).
- `db/callback/beforeEachMigrate.sql` (collation).
- `seed/demo/V1__demo.sql` (só com `ERP_DEMO=true`).

## Integrações e configuração

Chaves de `application.properties` e variáveis lidas pela plataforma:

| Chave | Valor / origem | Efeito |
|---|---|---|
| `spring.datasource.url`, `.username`, `.password` | `DB_URL`, `DB_USER`, `DB_PASSWORD` | Conexão da API. |
| `spring.datasource.hikari.transaction-isolation` | `TRANSACTION_READ_COMMITTED` | Isolamento padrão. |
| `spring.datasource.hikari.maximum-pool-size` | `10` | Tamanho do pool principal; o da transação de dentro tem 2. |
| `spring.datasource.hikari.connection-init-sql` | `set session max_statement_time=30, innodb_lock_wait_timeout=20` | Teto de 30 s por consulta e de 20 s por espera de trava. |
| `spring.flyway.locations` | `classpath:db/platform` | Base da configuração; `Migrations` deriva um Flyway por módulo. |
| `spring.flyway.placeholders.issuer`, `.jwks` | `OIDC_ISSUER`, `OIDC_JWKS` | Linhas de `tenant` gravadas pela demonstração. |
| `spring.flyway.url`, `.user`, `.password` | `DB_URL`, `DB_MIGRATE_USER:${DB_USER}`, `DB_MIGRATE_PASSWORD:${DB_PASSWORD}` | Conta separada das migrações (P4.1). |
| `spring.web.error.include-message` | `never` | Sem mensagem em erros não tratados. |
| `spring.mvc.format.date` | `iso` | Data da URL só em `aaaa-mm-dd`. |
| `server.tomcat.max-swallow-size` | `1MB` | Corpo recusado não é lido além disto. |
| `server.forward-headers-strategy` | `native` | IP do cliente pelo `X-Forwarded-For` do proxy local. |
| `ERP_DEMO` | `false` por padrão | Liga o módulo `demo` das migrações. |
| `ERP_MIGRATIONS_ROOT` | `classpath:` por padrão | Raiz das migrações no ensaio de upgrade. |
| `ERP_DIRECTORY_BASE`, `ERP_DIRECTORY_CLIENT`, `ERP_DIRECTORY_SECRET` | lidas pelo Acesso (`DirectorySettings`) | Compõem `directoryConfigured` da prontidão (`DirectoryStatus`). |

Integrações: Spring Security como resource server OAuth2 (JWT do Keycloak, um realm por cliente; os emissores aceitos vêm de `TrustedIssuers`, implementado pelo Acesso em `JdbcTenants`); Flyway; MariaDB.

## Lacunas

Nenhuma. As do rascunho ganharam teste de caracterização na Tarefa 0.6.
