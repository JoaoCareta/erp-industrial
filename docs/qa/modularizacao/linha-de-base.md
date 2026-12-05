# Linha de base da modularização

A "base" da Fase 3 é o commit que adicionou este arquivo: `git log --diff-filter=A --format=%h -- docs/qa/modularizacao/linha-de-base.md`. Um arquivo não pode trazer o próprio SHA, por isso ele fica no comando acima. A medição foi feita em 05/12/2026, no código de `733ddd8`. Esse código é a ponta da Fase C (`dc85cf1`) mais os retratos e o mapa da Fase 0, sem mudança no código de produção.

Os arquivos brutos estão em [base/](base/).

## Mutação

| Ferramenta | Nota geral | Abaixo de 90% |
|---|---|---|
| Pitest | 96% (1549/1613) | `erp.shared.kernel` 87,04% |
| Stryker | 96,65% | `access` 84,02% |

A nota por pacote está em [pitest-por-pacote.csv](base/pitest-por-pacote.csv), e a nota por contexto do front, em [stryker-por-contexto.csv](base/stryker-por-contexto.csv). A Tarefa 1.5 leva os dois itens abaixo de 90% a pelo menos 90%.

## Mutação por módulo futuro

Tarefa 1.5: cada módulo com `domain` medido sozinho, só com os testes unitários que vão morar nele (Fase 2), com `./gradlew pitest -PmutationThreshold=0 -PpitTargets=<alvos> -PpitTests=<testes>`. "Antes" é a medição em `d0414bd`; "depois", com os testes acrescentados. O piso de cada módulo é 90% e nunca abaixo da nota do pacote em [pitest-por-pacote.csv](base/pitest-por-pacote.csv).

| Módulo | Alvos | Testes | Antes | Depois |
|---|---|---|---|---|
| kernel | `erp.shared.kernel.*` | `KernelInputsTest`, `KernelValuesTest` | 75,00% (81/108) | 94,44% (102/108) |
| access | `erp.access.domain.*` | `AdministrationRulesTest`, `AuthorityTest`, `DirectoryIdentityTest`, `PermissionRulesTest`, `TenantLoginsTest`, `UnitProjectionGuardTest` | 74,79% (264/353) | 99,43% (351/353) |
| engineering | `erp.engineering.domain.*` | `EngineeringRulesTest`, `SheetTest`, `PhotoContentTest`, `PublishedBodyTest` | 88,26% (203/230) | 95,65% (220/230) |
| stock | `erp.stock.domain.*` | `StockDomainTest` | 92,96% (66/71) | 94,37% (67/71) |
| production | `erp.production.domain.*` | `ProductionRulesTest`, `RoutingRulesTest`, `StageProjectionTest` | 91,91% (216/235) | 97,87% (230/235) |
| purchasing | `erp.purchasing.domain.*` | `PurchasingRulesTest` | 93,10% (27/29) | 100% (29/29) |
| planning | `erp.planning.domain.*` | `PlanningRulesTest` | 80,43% (74/92) | 96,74% (89/92) |
| outsourcing | `erp.outsourcing.domain.*` | `OutsourcingRulesTest` | 87,68% (121/138) | 98,55% (136/138) |
| costs | `erp.costs.domain.*` | `CostRulesTest`, `StageRatesTest` | 90,16% (229/254) | 95,28% (242/254) |
| sales | `erp.sales.domain.*` | `SalesRulesTest` | 85,90% (67/78) | 100% (78/78) |
| dashboard | `erp.dashboard.domain.*` | `DashboardRulesTest`, `FactoryChangesLimitTest`, `QueryLimitsTest` | 100% (25/25) | 100% (25/25) |

A maior parte da lacuna eram propriedades de classes de dados que só o `DomainJsonContractTest` lia, e ele fica no `erp:app`. Cada módulo passou a conferir no próprio teste o JSON dos registros que entrega à tela. O Pitest agregado foi de 1549/1613 para 1571/1613.

Os mutantes que sobram são equivalentes ou inalcançáveis a partir de Kotlin:
- corpos fora de linha de funções `inline` (`ensure`, `ensureNotNull`, `ensureNoConflict`): Kotlin sempre copia o corpo em quem chama;
- `getValue`/`getText` de `PlantId`, `GroupId` e `Reason` (classes `value`): Kotlin lê o valor sem o getter;
- desvios gerados por `all`, `any`, `none`, `firstOrNull` e `minOf`/`maxOfOrNull` em linha (a checagem `is Collection` e `>` contra `>=` entre valores iguais), `throwIndexOverflow` de `forEachIndexed`/`mapIndexed` e `Intrinsics.checkNotNull` sobre valores que nunca são nulos;
- `dispose` e `closeFinally` na leitura de foto, sem efeito observável no resultado;
- e mais estes, que não foram analisados um a um porque o módulo já passa do piso: um limite de `CatalogRules.validate` (linha 62), `PartLedger.effect`, `allocateAssembly` (`delta < 0` com `delta` zero), `MaterialLedger.reversal`, `RoutingProgress.accepts`, `SalesChannels.change`, `StageRate.minutes` e `StockAccount.unitCode`.

### Stryker do acesso

Medido com `npx stryker run --mutate "src/access/domain/**/*.ts"`, o mesmo alcance do `stryker.config.json`.

| | Mortos/total | Nota |
|---|---|---|
| Antes | 206/244 (base: 205/244) | 84,43% (base: 84,02%) |
| Depois | 243/244 | 99,59% |

Os sobreviventes eram os rótulos do histórico (`history.ts`), o resultado "Negado (n vezes)" e a mensagem de setor em uso. Os testes novos estão em `frontend/tests/domain-access-history.test.ts` e no teste das mensagens de `frontend/tests/domain-access.test.ts`. O teste dos rótulos lê as ações auditadas nas enums do back (`AuditAction`, `Correction`, `AuditedOperation`). O sobrevivente que resta é equivalente: em `setAllowed`, trocar `""` por outro texto não muda nada, porque `applyRule` trata qualquer valor diferente de `allow`/`deny` como herdar.

## Cobertura (linhas e ramos cobertos/total)

| Módulo | Linhas | Ramos |
|---|---|---|
| backend/acesso | 1420/1437 | 763/797 |
| backend/compras | 191/195 | 66/68 |
| backend/custos | 536/537 | 318/326 |
| backend/engenharia | 533/534 | 249/254 |
| backend/estoque | 764/764 | 186/190 |
| backend/fundacao | 191/193 | 134/136 |
| backend/painel | 218/218 | 93/96 |
| backend/planejamento | 275/275 | 157/161 |
| backend/producao | 994/996 | 384/400 |
| backend/terceiros | 396/398 | 193/198 |
| backend/vendas | 309/309 | 113/116 |
| frontend/acesso | 866/879 | 777/828 |
| frontend/compras | 58/58 | 47/47 |
| frontend/custos | 366/370 | 396/409 |
| frontend/engenharia | 504/508 | 359/371 |
| frontend/estoque | 179/180 | 185/186 |
| frontend/painel | 146/146 | 125/127 |
| frontend/planejamento | 152/152 | 125/127 |
| frontend/producao | 424/426 | 391/405 |
| frontend/terceiros | 84/84 | 74/76 |
| frontend/vendas | 120/120 | 102/104 |

As lacunas linha a linha estão em [coverage.json](base/coverage.json).

## Jar

- [jar-entries.txt](base/jar-entries.txt): as 713 entradas do jar da aplicação.
- [lib-jars.txt](base/lib-jars.txt): as 70 bibliotecas em `BOOT-INF/lib`.

## Esquema

[schema.json](base/schema.json) é o retrato de `scripts/database_compare.py snapshot schema` num banco criado do zero.

## Partida

Medida no Compose de verificação, com 3 partidas da API:

| Medida | Valores | Mediana |
|---|---|---|
| Partida (s) | 6,546, 6,123, 6,201 | 6,201 |
| Memória da API (MiB) | 283,6, 291,8, 289,7 | 289,7 |

## Sonar

A análise da branch, sem PR, rodou no CI (run 47480282251). O SonarCloud recebeu o relatório. Depois disso, a etapa do gate falhou por uma regra do plano gratuito: a organização só pode ler dados do master. Por isso o `ncloc` vem de [scripts/ncloc.py](../../../scripts/ncloc.py), que conta as linhas de código sem brancos e sem comentários. A contagem dos arquivos vem do log da análise.

| Linguagem | `ncloc` (scripts/ncloc.py) | Arquivos de produção contados | Analisados pelo Sonar na branch |
|---|---|---|---|
| Kotlin | 33651 | 407 | 135 |
| TypeScript/CSS | 19129 (só `.ts`/`.tsx`) | 166 | 244 |

O log da análise também traz:

- 611 arquivos indexados;
- 21 arquivos de Python;
- 512 arquivos na análise de texto e segredos.

A análise de uma branch fora do master só reanalisa os arquivos que mudaram desde o ponto em que a branch saiu do master (`59da086`). Por isso os números das duas últimas colunas não batem. O E11 vai comparar o `scripts/ncloc.py` da base com o da ponta e o log das duas análises, e conferir o gate do Sonar no master depois do merge.
